//! Notes on the device: the example every other feature can be modelled on.

mod drafts;

use async_trait::async_trait;
use foundation_engine::{Answer, Context, Feature, Page, Result, SdkError, ServerRecord, Stored, now_ms};
use foundation_proto::notes::*;
use prost::Message;

pub use drafts::NoteDrafts;

pub struct Notes;

impl Stored for Notes {
    type Record = Note;

    const FEATURE: &'static str = "notes";

    fn id(note: &Note) -> &str {
        &note.id
    }

    fn workspace_id(note: &Note) -> &str {
        &note.workspace_id
    }

    fn version(note: &Note) -> i64 {
        note.version
    }

    fn set_version(note: &mut Note, version: i64) {
        note.version = version;
    }
}

/// The server's rules, checked here first so that a mistake shows at once.
fn check_title(title: &str) -> Result<String> {
    let title = title.trim();
    match title.chars().count() {
        0 => Err(SdkError::invalid("title_required", "title")),
        1..=200 => Ok(title.into()),
        _ => Err(SdkError::invalid("title_too_long", "title")),
    }
}

fn check_body(body: Option<&str>) -> Result<()> {
    match body {
        Some(body) if body.chars().count() > 100_000 => Err(SdkError::invalid("body_too_long", "body")),
        _ => Ok(()),
    }
}

impl Notes {
    fn make(ctx: &Context, request: CreateNote) -> Result<Note> {
        check_body(request.body.as_deref())?;
        let note = Note {
            id: request.id.clone(),
            title: check_title(&request.title)?,
            body: request.body.clone(),
            pinned: request.pinned,
            version: 0,
            updated_at_ms: now_ms(),
            workspace_id: request.workspace_id.clone(),
        };
        ctx.records::<Self>().create(note, "Create", &request)
    }

    fn change(ctx: &Context, request: UpdateNote) -> Result<Note> {
        let title = request.title.as_deref().map(check_title).transpose()?;
        check_body(request.body.as_deref())?;
        let edit = |note: &mut Note| {
            note.title = title.unwrap_or_else(|| std::mem::take(&mut note.title));
            note.body = request.body.clone().or_else(|| note.body.take());
            note.pinned = request.pinned.unwrap_or(note.pinned);
            note.updated_at_ms = now_ms();
        };
        ctx.records::<Self>()
            .update(&request.id, request.base_version, "Update", edit, |base_version| {
                UpdateNote {
                    base_version,
                    ..request.clone()
                }
            })
    }
}

impl NotesHandler for Notes {
    type Context = Context;
    type Error = SdkError;

    async fn create(&self, ctx: &Context, request: CreateNote) -> Result<Note> {
        Self::make(ctx, request)
    }

    async fn update(&self, ctx: &Context, request: UpdateNote) -> Result<Note> {
        Self::change(ctx, request)
    }

    async fn delete(&self, ctx: &Context, request: DeleteNote) -> Result<Deleted> {
        drafts::finish(ctx, &request.id)?;
        let version = ctx.records::<Self>().delete(&request.id, "Delete", &request)?;
        Ok(Deleted {
            id: request.id,
            version,
        })
    }

    /// What another device deleted isn't here any more, so that needs a connection.
    async fn restore(&self, ctx: &Context, request: RestoreNote) -> Result<Note> {
        if let Some(note) = ctx.records::<Self>().restore(&request.id, "Restore", &request)? {
            return Ok(note);
        }
        ctx.remote(Self::FEATURE, "Restore", &request).await
    }

    async fn get(&self, ctx: &Context, request: GetNotes) -> Result<NoteList> {
        let found: Result<Vec<Option<Note>>> = request.ids.iter().map(|id| ctx.records::<Self>().find(id)).collect();
        let items = found?
            .into_iter()
            .flatten()
            .filter(|note| note.workspace_id == request.workspace_id);
        Ok(NoteList {
            items: items.collect(),
            more: false,
        })
    }

    /// Pinned ones first, then the last changed. All in one page.
    async fn list(&self, ctx: &Context, request: ListNotes) -> Result<NoteList> {
        let mut items = ctx.records::<Self>().list(&request.workspace_id)?;
        let search = request.search.unwrap_or_default().trim().to_lowercase();
        items.retain(|note| {
            let body = note.body.as_deref().unwrap_or_default();
            search.is_empty() || note.title.to_lowercase().contains(&search) || body.to_lowercase().contains(&search)
        });
        items.sort_by(|a, b| (b.pinned, b.updated_at_ms, &b.id).cmp(&(a.pinned, a.updated_at_ms, &a.id)));
        Ok(NoteList { items, more: false })
    }
}

#[async_trait]
impl Feature for Notes {
    fn name(&self) -> &'static str {
        Self::FEATURE
    }

    async fn call(&self, ctx: &Context, method: &str, payload: &[u8]) -> Result<Option<Vec<u8>>> {
        self.dispatch(ctx, method, payload).await
    }

    fn get(&self, workspace_id: &str, ids: Vec<String>) -> Vec<u8> {
        GetNotes {
            workspace_id: workspace_id.into(),
            ids,
        }
        .encode_to_vec()
    }

    fn list(&self, workspace_id: &str, after_id: Option<String>) -> Vec<u8> {
        ListNotes {
            workspace_id: workspace_id.into(),
            search: None,
            after_id,
        }
        .encode_to_vec()
    }

    fn read_page(&self, answer: &[u8]) -> Result<Page> {
        let list = NoteList::decode(answer)?;
        Ok(Page {
            records: list.items.iter().map(ServerRecord::new::<Self>).collect(),
            more: list.more,
        })
    }

    fn read_answer(&self, method: &str, answer: &[u8]) -> Result<Answer> {
        Ok(match method {
            "Delete" => Answer::Deleted {
                version: Deleted::decode(answer)?.version,
            },
            _ => Answer::Saved(ServerRecord::new::<Self>(&Note::decode(answer)?)),
        })
    }

    fn rebase(&self, method: &str, payload: &[u8], version: i64) -> Result<Option<Vec<u8>>> {
        if method != "Update" {
            return Ok(None);
        }
        let request = UpdateNote {
            base_version: version,
            ..UpdateNote::decode(payload)?
        };
        Ok(Some(request.encode_to_vec()))
    }
}
