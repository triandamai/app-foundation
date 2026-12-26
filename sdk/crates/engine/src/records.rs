use std::marker::PhantomData;

use prost::Message;

use crate::feature::Context;
use crate::{Result, SdkError, store};

/// Says which message a feature stores on the device, and where its id and version are.
pub trait Stored {
    type Record: Message + Default;

    /// The feature's name.
    const FEATURE: &'static str;

    fn id(record: &Self::Record) -> &str;
    fn workspace_id(record: &Self::Record) -> &str;
    fn version(record: &Self::Record) -> i64;
    fn set_version(record: &mut Self::Record, version: i64);
}

/// Reads and changes one feature's records. Each change is shown at once and sent when possible.
pub struct Records<'a, S> {
    ctx: &'a Context,
    record: PhantomData<fn() -> S>,
}

impl<'a, S: Stored> Records<'a, S> {
    pub(crate) fn new(ctx: &'a Context) -> Self {
        Self {
            ctx,
            record: PhantomData,
        }
    }

    fn read(version: i64, data: &[u8]) -> Result<S::Record> {
        let mut record = S::Record::decode(data)?;
        S::set_version(&mut record, version);
        Ok(record)
    }

    /// In the order they were made.
    pub fn list(&self, workspace_id: &str) -> Result<Vec<S::Record>> {
        let rows = self.ctx.store.read(|db| store::list(db, S::FEATURE, workspace_id))?;
        rows.iter().map(|(version, data)| Self::read(*version, data)).collect()
    }

    pub fn find(&self, id: &str) -> Result<Option<S::Record>> {
        let row = self.ctx.store.read(|db| store::find(db, S::FEATURE, id))?;
        let Some((version, data)) = row.and_then(|row| Some((row.version, row.local?))) else {
            return Ok(None);
        };
        Self::read(version, &data).map(Some)
    }

    /// `request` is what the server gets.
    pub fn create(&self, record: S::Record, method: &str, request: &impl Message) -> Result<S::Record> {
        self.ctx.store.write(|tx| {
            if store::find(tx, S::FEATURE, S::id(&record))?.is_some() {
                return Err(SdkError::new("id_taken"));
            }
            let (id, workspace) = (S::id(&record), S::workspace_id(&record));
            store::set_local(tx, S::FEATURE, id, workspace, Some(&record.encode_to_vec()))?;
            store::queue(tx, S::FEATURE, method, workspace, id, &request.encode_to_vec())
        })?;
        self.ctx.inner.wrote(S::FEATURE, S::workspace_id(&record));
        Ok(record)
    }

    /// `base_version` is the version the person was looking at. `request` gets the one to send.
    pub fn update<Request: Message>(
        &self,
        id: &str,
        base_version: i64,
        method: &str,
        edit: impl FnOnce(&mut S::Record),
        request: impl FnOnce(i64) -> Request,
    ) -> Result<S::Record> {
        let record = self.ctx.store.write(|tx| {
            let row = store::find(tx, S::FEATURE, id)?.ok_or_else(|| SdkError::new("not_found"))?;
            let local = row.local.ok_or_else(|| SdkError::new("deleted"))?;
            // With unsent edits, this one belongs to them and shares their fate.
            if base_version < row.foreign_version && !store::has_unsent(tx, S::FEATURE, id)? {
                return Err(SdkError::new("version_conflict"));
            }
            let mut record = Self::read(row.version, &local)?;
            edit(&mut record);
            store::set_local(tx, S::FEATURE, id, &row.workspace_id, Some(&record.encode_to_vec()))?;
            let payload = request(row.version).encode_to_vec();
            store::queue(tx, S::FEATURE, method, &row.workspace_id, id, &payload)?;
            Ok(record)
        })?;
        self.ctx.inner.wrote(S::FEATURE, S::workspace_id(&record));
        Ok(record)
    }

    /// Deleting twice is fine. Gives the version the device knew.
    pub fn delete(&self, id: &str, method: &str, request: &impl Message) -> Result<i64> {
        let (workspace_id, version) = self.ctx.store.write(|tx| {
            let row = store::find(tx, S::FEATURE, id)?.ok_or_else(|| SdkError::new("not_found"))?;
            if row.local.is_none() {
                return Ok((row.workspace_id, row.version));
            }
            // Edits that were never sent don't matter any more.
            store::drop_unattempted(tx, S::FEATURE, id)?;
            if row.version == 0 && !store::was_attempted(tx, S::FEATURE, id)? {
                store::forget(tx, S::FEATURE, id)?;
            } else {
                store::set_local(tx, S::FEATURE, id, &row.workspace_id, None)?;
                store::queue(tx, S::FEATURE, method, &row.workspace_id, id, &request.encode_to_vec())?;
            }
            Ok((row.workspace_id, row.version))
        })?;
        self.ctx.inner.wrote(S::FEATURE, &workspace_id);
        Ok(version)
    }
}
