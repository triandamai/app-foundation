use foundation_auth::{WorkspacePermission, require_workspace_permission};
use foundation_core::changes::{self, Change};
use foundation_core::{AppError, RequestContext, once, parse_id};
use foundation_proto::notes::*;
use sqlx::{PgConnection, PgPool};
use uuid::Uuid;

use crate::repo::{self, NoteRow};

pub const FEATURE: &str = "notes";

const LONGEST_TITLE: usize = 200;
const LONGEST_BODY: usize = 100_000;
const PAGE: usize = 200;

pub struct Notes {
    db: PgPool,
}

fn note(row: NoteRow) -> Note {
    Note {
        id: row.id.to_string(),
        title: row.title,
        body: row.body,
        pinned: row.pinned,
        version: row.version,
        updated_at_ms: row.updated_at_ms,
        workspace_id: row.workspace_id.to_string(),
    }
}

fn clean_title(input: &str) -> Result<&str, AppError> {
    let title = input.trim();
    match title.chars().count() {
        0 => Err(AppError::invalid("title_required", "title")),
        1..=LONGEST_TITLE => Ok(title),
        _ => Err(AppError::invalid("title_too_long", "title")),
    }
}

fn check_body(body: Option<&str>) -> Result<(), AppError> {
    if body.is_some_and(|body| body.chars().count() > LONGEST_BODY) {
        return Err(AppError::invalid("body_too_long", "body"));
    }
    Ok(())
}

async fn record(tx: &mut PgConnection, row: &NoteRow) -> Result<(), AppError> {
    let change = Change {
        workspace_id: row.workspace_id,
        feature: FEATURE,
        entity_id: row.id,
        version: row.version,
        deleted: row.deleted,
    };
    changes::record(tx, change).await
}

/// A note this person may change. To anyone else it doesn't exist.
async fn find_mine(tx: &mut PgConnection, me: Uuid, id: &str) -> Result<NoteRow, AppError> {
    let row = repo::lock(&mut *tx, parse_id(id)?).await?;
    require_workspace_permission(tx, me, row.workspace_id, WorkspacePermission::WriteData).await?;
    Ok(row)
}

impl Notes {
    pub fn new(db: PgPool) -> Self {
        Self { db }
    }

    pub(crate) async fn erase_deleted(&self) -> Result<(), AppError> {
        repo::erase_deleted(&self.db).await
    }
}

impl NotesHandler for Notes {
    type Context = RequestContext;
    type Error = AppError;

    async fn create(&self, ctx: &RequestContext, request: CreateNote) -> Result<Note, AppError> {
        let me = ctx.user()?.user_id;
        let id: Uuid = request.id.parse().map_err(|_| AppError::invalid("invalid_id", "id"))?;
        let title = clean_title(&request.title)?;
        check_body(request.body.as_deref())?;
        let workspace_id = parse_id(&request.workspace_id)?;
        once(&self.db, ctx, async |tx| {
            require_workspace_permission(&mut *tx, me, workspace_id, WorkspacePermission::WriteData).await?;
            if let Some(row) = repo::insert(
                &mut *tx,
                id,
                workspace_id,
                title,
                request.body.as_deref(),
                request.pinned,
            )
            .await?
            {
                record(tx, &row).await?;
                return Ok(note(row));
            }
            // A very late repeat, unless the id belongs to something else.
            match find_mine(tx, me, &request.id).await {
                Ok(row) if row.workspace_id != workspace_id => Err(AppError::Conflict("id_taken")),
                Ok(row) if row.deleted => Err(AppError::Conflict("deleted")),
                Ok(row) => Ok(note(row)),
                Err(AppError::NotFound) => Err(AppError::Conflict("id_taken")),
                Err(error) => Err(error),
            }
        })
        .await
    }

    async fn update(&self, ctx: &RequestContext, request: UpdateNote) -> Result<Note, AppError> {
        let me = ctx.user()?.user_id;
        let title = request.title.as_deref().map(clean_title).transpose()?;
        check_body(request.body.as_deref())?;
        once(&self.db, ctx, async |tx| {
            let current = find_mine(tx, me, &request.id).await?;
            if current.deleted {
                return Err(AppError::Conflict("deleted"));
            }
            if current.version != request.base_version {
                return Err(AppError::Conflict("version_conflict"));
            }
            let row = repo::update(&mut *tx, current.id, title, request.body.as_deref(), request.pinned).await?;
            record(tx, &row).await?;
            Ok(note(row))
        })
        .await
    }

    async fn delete(&self, ctx: &RequestContext, request: DeleteNote) -> Result<Deleted, AppError> {
        let me = ctx.user()?.user_id;
        once(&self.db, ctx, async |tx| {
            let mut row = find_mine(tx, me, &request.id).await?;
            if !row.deleted {
                row = repo::set_deleted(&mut *tx, row.id, true).await?;
                record(tx, &row).await?;
            }
            Ok(Deleted {
                id: row.id.to_string(),
                version: row.version,
            })
        })
        .await
    }

    async fn restore(&self, ctx: &RequestContext, request: RestoreNote) -> Result<Note, AppError> {
        let me = ctx.user()?.user_id;
        once(&self.db, ctx, async |tx| {
            let mut row = find_mine(tx, me, &request.id).await?;
            if row.erased {
                return Err(AppError::Conflict("deleted"));
            }
            if row.deleted {
                row = repo::set_deleted(&mut *tx, row.id, false).await?;
                record(tx, &row).await?;
            }
            Ok(note(row))
        })
        .await
    }

    async fn get(&self, ctx: &RequestContext, request: GetNotes) -> Result<NoteList, AppError> {
        let (me, workspace_id) = (ctx.user()?.user_id, parse_id(&request.workspace_id)?);
        require_workspace_permission(&self.db, me, workspace_id, WorkspacePermission::ReadData).await?;
        if request.ids.len() > PAGE {
            return Err(AppError::invalid("too_many", "ids"));
        }
        let ids: Vec<Uuid> = request.ids.iter().filter_map(|id| id.parse().ok()).collect();
        let rows = repo::get(&self.db, workspace_id, &ids).await?;
        Ok(NoteList {
            items: rows.into_iter().map(note).collect(),
            more: false,
        })
    }

    async fn list(&self, ctx: &RequestContext, request: ListNotes) -> Result<NoteList, AppError> {
        let (me, workspace_id) = (ctx.user()?.user_id, parse_id(&request.workspace_id)?);
        require_workspace_permission(&self.db, me, workspace_id, WorkspacePermission::ReadData).await?;
        let after = request.after_id.as_deref().map(parse_id).transpose()?;
        let search = request
            .search
            .as_deref()
            .map(str::trim)
            .filter(|search| !search.is_empty());
        // One more than a page, to know whether another follows.
        let mut rows = repo::list(&self.db, workspace_id, search, after, PAGE as i64 + 1).await?;
        let more = rows.len() > PAGE;
        rows.truncate(PAGE);
        Ok(NoteList {
            items: rows.into_iter().map(note).collect(),
            more,
        })
    }
}
