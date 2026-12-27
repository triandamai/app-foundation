use std::sync::Arc;

use async_trait::async_trait;
use prost::Message;

use crate::Result;
use crate::engine::Inner;
use crate::records::{Records, Stored};
use crate::store::Store;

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

/// What a feature can use while it handles a request.
pub struct Context {
    pub(crate) inner: Arc<Inner>,
    pub(crate) store: Arc<Store>,
}

impl Context {
    /// This feature's records on the device.
    pub fn records<S: Stored>(&self) -> Records<'_, S> {
        Records::new(self)
    }

    /// Asks the server instead. For what can't be done offline.
    pub async fn remote<Answer: Message + Default>(
        &self,
        feature: &str,
        method: &str,
        request: &impl Message,
    ) -> Result<Answer> {
        let answer = self.inner.remote(feature, method, request.encode_to_vec()).await?;
        Ok(Answer::decode(answer.as_slice())?)
    }
}
