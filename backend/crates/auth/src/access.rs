//! Who may do what in a workspace. Every feature asks here before touching a workspace's data.

use foundation_core::AppError;
use sqlx::{PgConnection, PgExecutor};
use uuid::Uuid;

/// Later ones may do everything the earlier ones may.
#[derive(Clone, Copy, Debug, PartialEq, Eq, PartialOrd, Ord, sqlx::Type)]
#[sqlx(type_name = "workspace_role", rename_all = "lowercase")]
pub enum Role {
    Member,
    Admin,
    Owner,
}

/// The person's role. `not_found` for anyone outside, so ids can't be probed, and `forbidden`
/// for a role that is too low.
pub async fn require_member(
    db: impl PgExecutor<'_>,
    user_id: Uuid,
    workspace_id: Uuid,
    at_least: Role,
) -> Result<Role, AppError> {
    let role: Option<Role> =
        sqlx::query_scalar("SELECT role FROM memberships WHERE workspace_id = $1 AND user_id = $2")
            .bind(workspace_id)
            .bind(user_id)
            .fetch_optional(db)
            .await?;
    match role {
        None => Err(AppError::NotFound),
        Some(role) if role < at_least => Err(AppError::Forbidden),
        Some(role) => Ok(role),
    }
}

pub async fn create_workspace(
    tx: &mut PgConnection,
    owner: Uuid,
    name: &str,
    personal: bool,
) -> Result<Uuid, AppError> {
    let id = Uuid::now_v7();
    sqlx::query("INSERT INTO workspaces (id, name, personal) VALUES ($1, $2, $3)")
        .bind(id)
        .bind(name)
        .bind(personal)
        .execute(&mut *tx)
        .await?;
    sqlx::query("INSERT INTO memberships (workspace_id, user_id, role) VALUES ($1, $2, 'owner')")
        .bind(id)
        .bind(owner)
        .execute(tx)
        .await?;
    Ok(id)
}
