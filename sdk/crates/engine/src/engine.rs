use std::collections::{BTreeSet, HashMap};
use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex, MutexGuard, PoisonError};

use foundation_proto::accounts::Session;
use foundation_proto::sync::{self as proto, *};
use prost::Message;
use tokio::sync::{Notify, watch};
use tokio::task::JoinHandle;
use uuid::Uuid;

use crate::feature::{Context, Feature};
use crate::server::Server;
use crate::store::{self, Store};
use crate::{Result, SdkError, link, sync};

/// The platform's safe place for secrets, such as the Keychain.
pub trait SecretStore: Send + Sync {
    fn read(&self, key: &str) -> Option<String>;
    fn write(&self, key: &str, value: &str);
    fn delete(&self, key: &str);
}

/// Hears about changes. Called from the SDK's own threads, so return quickly.
pub trait Listener: Send + Sync {
    fn on_event(&self, event: Event);
}

pub struct Options {
    /// Such as `https://api.example.com`.
    pub server_url: String,
    /// A folder only this app can read.
    pub data_folder: PathBuf,
}

/// What still has to be asked of the server.
#[derive(Default)]
pub(crate) struct Needs {
    pub workspaces: bool,
    pub every_workspace: bool,
    pub some: BTreeSet<String>,
}

struct Account {
    user_id: String,
    store: Arc<Store>,
    tasks: Vec<JoinHandle<()>>,
}

pub(crate) struct Inner {
    pub server: Server,
    pub features: HashMap<&'static str, Box<dyn Feature>>,
    pub needs: Mutex<Needs>,
    pub wake: Notify,
    pub active: watch::Sender<bool>,
    pub online: AtomicBool,
    account: Mutex<Option<Account>>,
    listener: Box<dyn Listener>,
    folder: PathBuf,
    last_status: Mutex<Option<SyncStatus>>,
}

/// The SDK. Dropping it stops all background work.
pub struct Engine {
    inner: Arc<Inner>,
}

pub(crate) fn lock<T>(mutex: &Mutex<T>) -> MutexGuard<'_, T> {
    mutex.lock().unwrap_or_else(PoisonError::into_inner)
}

/// Answers worth having offline.
const KEPT: &[&str] = &["accounts/Me", "workspaces/List"];
const SIGN_IN: &[&str] = &[
    "SignUp",
    "SignInWithCode",
    "SignInWithPassword",
    "SignInWithGoogle",
    "ResetPassword",
];

impl Engine {
    /// Call it inside a Tokio runtime. If someone was signed in, they still are.
    pub fn start(
        options: Options,
        features: Vec<Box<dyn Feature>>,
        secrets: Box<dyn SecretStore>,
        listener: Box<dyn Listener>,
    ) -> Result<Self> {
        std::fs::create_dir_all(&options.data_folder).map_err(|error| {
            tracing::error!(%error, "the data folder can't be made");
            SdkError::new("storage")
        })?;
        let inner = Arc::new(Inner {
            server: Server::new(&options.server_url, secrets)?,
            features: features.into_iter().map(|feature| (feature.name(), feature)).collect(),
            needs: Mutex::default(),
            wake: Notify::new(),
            active: watch::Sender::new(true),
            online: AtomicBool::new(false),
            account: Mutex::default(),
            listener,
            folder: options.data_folder,
            last_status: Mutex::default(),
        });
        if let Some(session) = inner.server.session() {
            inner.open(&session)?;
        }
        Ok(Self { inner })
    }

    /// Runs `feature/method` with an encoded request, and gives the encoded answer.
    pub async fn call(&self, feature: &str, method: &str, payload: Vec<u8>) -> Result<Vec<u8>> {
        let inner = &self.inner;
        match feature {
            "sync" => {
                let answer = inner.dispatch(&(), method, &payload).await?;
                return answer.ok_or_else(|| SdkError::new("not_found"));
            }
            "accounts" if SIGN_IN.contains(&method) => return inner.sign_in(method, payload).await,
            "accounts" if method == "SignOut" => return inner.sign_out(payload).await,
            _ => {}
        }
        if let Some(handler) = inner.features.get(feature) {
            let store = inner.store().ok_or_else(|| SdkError::new("signed_out"))?;
            let ctx = Context {
                inner: inner.clone(),
                store,
            };
            let answer = handler.call(&ctx, method, &payload).await?;
            return answer.ok_or_else(|| SdkError::new("not_found"));
        }
        inner.remote(feature, method, payload).await
    }

    /// Tell it when the app goes to the background and comes back.
    pub fn set_active(&self, active: bool) {
        self.inner
            .active
            .send_if_modified(|was| std::mem::replace(was, active) != active);
        if active {
            self.inner.wake.notify_one();
        }
    }
}

impl Drop for Engine {
    fn drop(&mut self) {
        self.inner.stop_tasks();
    }
}

impl Inner {
    pub fn store(&self) -> Option<Arc<Store>> {
        lock(&self.account).as_ref().map(|account| account.store.clone())
    }

    fn open(self: &Arc<Self>, session: &Session) -> Result<()> {
        let user_id = session.user.as_ref().map(|user| user.id.clone()).unwrap_or_default();
        // It becomes a file name.
        Uuid::parse_str(&user_id).map_err(|_| SdkError::new("internal"))?;
        let store = Arc::new(Store::open(&store::path_for(&self.folder, &user_id))?);
        *lock(&self.needs) = Needs {
            workspaces: true,
            every_workspace: true,
            some: BTreeSet::new(),
        };
        let tasks = vec![
            tokio::spawn(sync::run(self.clone(), store.clone())),
            tokio::spawn(link::run(self.clone())),
        ];
        *lock(&self.account) = Some(Account { user_id, store, tasks });
        self.tell_status();
        Ok(())
    }

    async fn sign_in(self: &Arc<Self>, method: &str, payload: Vec<u8>) -> Result<Vec<u8>> {
        let answer = self
            .server
            .send(&format!("accounts/{method}"), Uuid::now_v7(), payload, None)
            .await?;
        let mut session = Session::decode(answer.as_slice())?;
        self.stop_tasks();
        self.server.set_session(Some(session.clone()));
        self.open(&session)?;
        // The app has no use for them, and can't leak what it doesn't have.
        session.access_token.clear();
        session.refresh_token.clear();
        Ok(session.encode_to_vec())
    }

    /// Works offline too. Then the server ends the session when its token runs out.
    async fn sign_out(&self, payload: Vec<u8>) -> Result<Vec<u8>> {
        let answer = self.server.call("accounts/SignOut", Uuid::now_v7(), payload).await;
        if let Err(error) = &answer {
            tracing::warn!(%error, "the server wasn't told about signing out");
        }
        let account = self.stop_tasks();
        self.server.set_session(None);
        if let Some(Account { user_id, tasks, store }) = account {
            // Windows doesn't delete files that are in use.
            for task in tasks {
                let _ = task.await;
            }
            drop(store);
            store::remove(&store::path_for(&self.folder, &user_id));
        }
        self.tell_status();
        Ok(vec![])
    }

    /// The server ended the session. What wasn't sent stays, for when this person signs in again.
    pub fn signed_out(&self) {
        self.server.set_session(None);
        self.stop_tasks();
        self.tell_status();
    }

    fn stop_tasks(&self) -> Option<Account> {
        self.online.store(false, Ordering::Relaxed);
        let account = lock(&self.account).take()?;
        account.tasks.iter().for_each(JoinHandle::abort);
        Some(account)
    }

    /// Asks the server right away.
    pub async fn remote(&self, feature: &str, method: &str, payload: Vec<u8>) -> Result<Vec<u8>> {
        let path = format!("{feature}/{method}");
        let command_id = Uuid::now_v7();
        let kept = KEPT.contains(&path.as_str());
        let mut answer = self.server.call(&path, command_id, payload.clone()).await;
        // The answer may have been lost on the way. The same id makes asking again safe.
        if !kept && answer.as_ref().is_err_and(|error| error.key == "offline") {
            answer = self.server.call(&path, command_id, payload).await;
        }
        match (&answer, self.store()) {
            (Ok(answer), Some(store)) if kept => store.write(|tx| store::set_answer(tx, &path, answer))?,
            (Ok(_), Some(_)) => {
                let mut needs = lock(&self.needs);
                needs.workspaces |= feature == "workspaces";
                needs.every_workspace |= self.features.contains_key(feature);
                drop(needs);
                self.wake.notify_one();
            }
            (Err(error), Some(store)) if kept && error.is_temporary() => {
                if let Some(answer) = store.read(|db| store::answer(db, &path))? {
                    return Ok(answer);
                }
            }
            (Err(error), Some(_)) if error.key == "signed_out" => self.signed_out(),
            _ => {}
        }
        answer
    }

    /// Something was saved on the device and queued.
    pub fn wrote(&self, feature: &str, workspace_id: &str) {
        self.tell_data(feature, workspace_id);
        self.tell_status();
        self.wake.notify_one();
    }

    pub fn tell_data(&self, feature: &str, workspace_id: &str) {
        let changed = DataChanged {
            feature: feature.into(),
            workspace_id: workspace_id.into(),
        };
        self.listener.on_event(Event {
            kind: Some(event::Kind::Data(changed)),
        });
    }

    fn status_now(&self) -> SyncStatus {
        let store = self.store();
        let (unsent, problems) = store
            .as_ref()
            .and_then(|store| store.read(store::counts).ok())
            .unwrap_or_default();
        SyncStatus {
            signed_in: store.is_some(),
            online: self.online.load(Ordering::Relaxed),
            unsent,
            problems,
        }
    }

    /// Only when it's different from what the app heard last.
    pub fn tell_status(&self) {
        let mut last = lock(&self.last_status);
        let status = self.status_now();
        if last.as_ref() != Some(&status) {
            *last = Some(status);
            self.listener.on_event(Event {
                kind: Some(event::Kind::Status(status)),
            });
        }
    }
}

impl SyncHandler for Inner {
    type Context = ();
    type Error = SdkError;

    async fn status(&self, _: &(), _: StatusRequest) -> Result<SyncStatus> {
        Ok(self.status_now())
    }

    async fn problems(&self, _: &(), _: ProblemsRequest) -> Result<ProblemList> {
        let items = self.store().map(|store| store.read(store::problems)).transpose()?;
        Ok(ProblemList {
            items: items.unwrap_or_default(),
        })
    }

    async fn dismiss(&self, _: &(), request: DismissRequest) -> Result<proto::Done> {
        if let Some(store) = self.store() {
            store.write(|tx| store::dismiss(tx, request.id))?;
            self.tell_status();
        }
        Ok(proto::Done {})
    }
}
