use std::sync::Arc;

use async_trait::async_trait;
use prost::Message;
use uuid::Uuid;

use crate::Result;
use crate::engine::{Inner, lock};
use crate::records::{Records, Stored};
use crate::store::Store;
use crate::unsaved::Unsaved;

/// A record as the server sent it.
#[derive(Clone, Debug)]
pub struct ServerRecord {
    pub id: String,
    pub workspace_id: String,
    pub version: i64,
    pub data: Vec<u8>,
}

impl ServerRecord {
    pub fn new<S: Stored>(record: &S::Record) -> Self {
        Self {
            id: S::id(record).into(),
            workspace_id: S::workspace_id(record).into(),
            version: S::version(record),
            data: record.encode_to_vec(),
        }
    }
}

pub struct Page {
    pub records: Vec<ServerRecord>,
    pub more: bool,
}

/// What the server said to a command.
pub enum Answer {
    Saved(ServerRecord),
    Deleted { version: i64 },
}

/// One feature on the device. `call` runs the app's requests against local data; the rest tells
/// the engine how this feature's messages look, so that it can do the syncing.
#[async_trait]
pub trait Feature: Send + Sync {
    /// The same name as on the server.
    fn name(&self) -> &'static str;

    /// `None` means there is no such method.
    async fn call(&self, ctx: &Context, method: &str, payload: &[u8]) -> Result<Option<Vec<u8>>>;

    /// The request for the server's `Get`.
    fn get(&self, workspace_id: &str, ids: Vec<String>) -> Vec<u8>;

    /// The request for the server's `List`, starting after a record.
    fn list(&self, workspace_id: &str, after_id: Option<String>) -> Vec<u8>;

    /// Reads the answer to either of them.
    fn read_page(&self, answer: &[u8]) -> Result<Page>;

    fn read_answer(&self, method: &str, answer: &[u8]) -> Result<Answer>;

    /// Puts another base version into a command that hasn't been sent. `None` if it has none.
    fn rebase(&self, method: &str, payload: &[u8], version: i64) -> Result<Option<Vec<u8>>>;
}

/// Something that is only on the device, such as the text of a note while it's being written.
#[async_trait]
pub trait Service: Send + Sync {
    fn name(&self) -> &'static str;

    /// The features its answers come from. When they change, watched answers are read again.
    fn depends_on(&self) -> &'static [&'static str];

    /// `None` means there is no such method.
    async fn call(&self, ctx: &Context, method: &str, payload: &[u8]) -> Result<Option<Vec<u8>>>;

    /// Started when someone signs in or the app opens, and stopped when they sign out.
    async fn run(&self, ctx: Context);
}

/// What a feature can use while it handles a request.
#[derive(Clone)]
pub struct Context {
    pub(crate) inner: Arc<Inner>,
    pub(crate) store: Arc<Store>,
    /// The app's id for this command. The server gets the same one.
    pub(crate) command_id: Uuid,
}

impl Context {
    /// This feature's records on the device.
    pub fn records<S: Stored>(&self) -> Records<'_, S> {
        Records::new(self)
    }

    /// For a change the SDK makes by itself, which needs an id of its own.
    pub fn another_command(&self) -> Self {
        Self {
            command_id: Uuid::now_v7(),
            ..self.clone()
        }
    }

    pub fn unsaved(&self, service: &'static str) -> Unsaved<'_> {
        Unsaved {
            store: &self.store,
            service,
        }
    }

    /// One at a time, for what reads first and then writes. Don't use it inside itself.
    pub fn in_turn<T>(&self, work: impl FnOnce() -> T) -> T {
        let _turn = lock(&self.store.turn);
        work()
    }

    /// Watched answers of this feature or service are read again.
    pub fn changed(&self, feature: &str) {
        self.inner.changed(feature);
    }

    /// Waits until the app is in the background.
    pub async fn in_background(&self) {
        let _ = self.inner.active.subscribe().wait_for(|active| !*active).await;
    }

    /// Asks the server instead. For what can't be done offline.
    pub async fn remote<Answer: Message + Default>(
        &self,
        feature: &str,
        method: &str,
        request: &impl Message,
    ) -> Result<Answer> {
        let answer = self
            .inner
            .remote(self.command_id, feature, method, request.encode_to_vec())
            .await?;
        Ok(Answer::decode(answer.as_slice())?)
    }
}
