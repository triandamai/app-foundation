use foundation_core::AppError;
use sqlx::{AssertSqlSafe, FromRow, PgExecutor};
use uuid::Uuid;

#[derive(FromRow)]
pub struct NoteRow {
    pub id: Uuid,
    pub workspace_id: Uuid,
    pub title: String,
    pub body: Option<String>,
    pub pinned: bool,
    pub version: i64,
    pub updated_at_ms: i64,
    pub deleted: bool,
    /// Deleted so long ago that its text is gone, or about to be.
    pub erased: bool,
}

const COLUMNS: &str = "id, workspace_id, title, body, pinned, version,
    (extract(epoch FROM updated_at) * 1000)::bigint AS updated_at_ms,
    deleted_at IS NOT NULL AS deleted,
    coalesce(deleted_at < now() - interval '30 days', false) AS erased";

fn returning(statement: &'static str) -> AssertSqlSafe<String> {
    AssertSqlSafe(format!("{statement} RETURNING {COLUMNS}"))
}

fn select(condition: &'static str) -> AssertSqlSafe<String> {
    AssertSqlSafe(format!("SELECT {COLUMNS} FROM notes WHERE {condition}"))
}

/// `None` when the id is in use already.
pub async fn insert(
    db: impl PgExecutor<'_>,
    id: Uuid,
    workspace_id: Uuid,
    title: &str,
    body: Option<&str>,
    pinned: bool,
) -> Result<Option<NoteRow>, AppError> {
    let statement = returning(
        "INSERT INTO notes (id, workspace_id, title, body, pinned) VALUES ($1, $2, $3, $4, $5) ON CONFLICT DO NOTHING",
    );
    let query = sqlx::query_as(statement)
        .bind(id)
        .bind(workspace_id)
        .bind(title)
        .bind(body)
        .bind(pinned);
    Ok(query.fetch_optional(db).await?)
}

/// Also finds deleted ones. Others can't change it until the transaction ends.
pub async fn lock(db: impl PgExecutor<'_>, id: Uuid) -> Result<NoteRow, AppError> {
    let row = sqlx::query_as(select("id = $1 FOR UPDATE"))
        .bind(id)
        .fetch_optional(db)
        .await?;
    row.ok_or(AppError::NotFound)
}

pub async fn update(
    db: impl PgExecutor<'_>,
    id: Uuid,
    title: Option<&str>,
    body: Option<&str>,
    pinned: Option<bool>,
) -> Result<NoteRow, AppError> {
    let statement = returning(
        "UPDATE notes SET title = coalesce($2, title), body = coalesce($3, body), pinned = coalesce($4, pinned),
            version = version + 1, updated_at = now() WHERE id = $1",
    );
    Ok(sqlx::query_as(statement)
        .bind(id)
        .bind(title)
        .bind(body)
        .bind(pinned)
        .fetch_one(db)
        .await?)
}

pub async fn set_deleted(db: impl PgExecutor<'_>, id: Uuid, deleted: bool) -> Result<NoteRow, AppError> {
    let statement = returning(
        "UPDATE notes SET deleted_at = CASE WHEN $2 THEN now() END, version = version + 1, updated_at = now()
         WHERE id = $1",
    );
    Ok(sqlx::query_as(statement).bind(id).bind(deleted).fetch_one(db).await?)
}

pub async fn get(db: impl PgExecutor<'_>, workspace_id: Uuid, ids: &[Uuid]) -> Result<Vec<NoteRow>, AppError> {
    let query = sqlx::query_as(select("workspace_id = $1 AND id = ANY($2) AND deleted_at IS NULL"));
    Ok(query.bind(workspace_id).bind(ids).fetch_all(db).await?)
}

/// Newest first, since ids start with the time they were made.
pub async fn list(
    db: impl PgExecutor<'_>,
    workspace_id: Uuid,
    search: Option<&str>,
    after: Option<Uuid>,
    limit: i64,
) -> Result<Vec<NoteRow>, AppError> {
    let query = sqlx::query_as(select(
        "workspace_id = $1 AND deleted_at IS NULL AND ($2::uuid IS NULL OR id < $2)
         AND ($3::text IS NULL OR strpos(lower(title), lower($3)) > 0 OR strpos(lower(body), lower($3)) > 0)
         ORDER BY id DESC LIMIT $4",
    ));
    Ok(query
        .bind(workspace_id)
        .bind(after)
        .bind(search)
        .bind(limit)
        .fetch_all(db)
        .await?)
}

pub async fn erase_deleted(db: impl PgExecutor<'_>) -> Result<(), AppError> {
    sqlx::query(
        "UPDATE notes SET title = '', body = NULL
         WHERE deleted_at < now() - interval '30 days' AND (title <> '' OR body IS NOT NULL)",
    )
    .execute(db)
    .await?;
    Ok(())
}
