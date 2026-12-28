use std::sync::Arc;

use axum::extract::{Path, Query, State};
use axum::http::{HeaderMap, StatusCode, header};
use axum::response::{IntoResponse, Response};
use axum::routing::{get, post, put};
use axum::{Json, Router};
use foundation_auth::{AdminRole, WorkspacePermission};
use foundation_core::{AppError, Authenticate};
use serde::{Deserialize, Serialize};
use serde_json::{Value, json};
use uuid::Uuid;

use crate::service::{Admin, MaintenanceState, StorageConfigInput};

#[derive(Clone)]
struct AdminState {
    admin: Admin,
    auth: Arc<dyn Authenticate>,
}

struct JsonError(AppError);

impl From<AppError> for JsonError {
    fn from(error: AppError) -> Self {
        Self(error)
    }
}

impl IntoResponse for JsonError {
    fn into_response(self) -> Response {
        let status = self.0.status();
        let body = self.0.body();
        (status, Json(json!({ "key": body.key, "details": body.details }))).into_response()
    }
}

type ApiResult<T> = Result<Json<T>, JsonError>;

#[derive(Deserialize)]
struct UpdateProviderBody {
    enabled: bool,
    #[serde(default)]
    config: Option<Value>,
}

#[derive(Deserialize)]
struct UsersQuery {
    q: Option<String>,
    #[serde(default = "default_limit")]
    limit: i64,
    #[serde(default)]
    offset: i64,
}

fn default_limit() -> i64 {
    50
}

#[derive(Deserialize)]
struct AssignStaffBody {
    role: AdminRole,
}

#[derive(Deserialize)]
struct UpdateWorkspaceRoleBody {
    permissions: Vec<WorkspacePermission>,
}

#[derive(Serialize)]
struct PublicMaintenance {
    enabled: bool,
    message: String,
}

pub fn router(admin: Admin, auth: Arc<dyn Authenticate>) -> Router {
    let state = AdminState { admin, auth };
    Router::new()
        // Public status & dynamic auth provider discovery
        .route("/admin/status", get(public_status))
        .route("/auth/providers", get(public_providers))
        // Authenticated admin endpoints (role-based permissions)
        .route("/admin/me", get(me))
        .route("/admin/auth/providers", get(list_providers))
        .route("/admin/auth/providers/{id}", put(update_provider))
        .route("/admin/maintenance", get(get_maintenance).put(set_maintenance))
        .route("/admin/storage", get(get_storage).put(set_storage))
        .route("/admin/users", get(list_users))
        .route("/admin/users/{id}/suspend", post(suspend_user))
        .route("/admin/users/{id}/unsuspend", post(unsuspend_user))
        .route("/admin/users/{id}/sign-out", post(sign_out_user))
        .route("/admin/roles", get(list_admin_roles))
        .route("/admin/staff", get(list_staff))
        .route("/admin/staff/{user_id}", put(assign_staff).delete(remove_staff))
        .route("/admin/workspaces/roles", get(list_workspace_roles))
        .route("/admin/workspaces/roles/{role}", put(update_workspace_role))
        .with_state(state)
}

async fn actor(state: &AdminState, headers: &HeaderMap) -> Result<Uuid, JsonError> {
    let token = headers
        .get(header::AUTHORIZATION)
        .and_then(|v| v.to_str().ok())
        .and_then(|v| v.strip_prefix("Bearer "))
        .ok_or(AppError::SignedOut)?;
    let person = state.auth.authenticate(token).await?.ok_or(AppError::SignedOut)?;
    Ok(person.user_id)
}

async fn public_status(State(state): State<AdminState>) -> ApiResult<PublicMaintenance> {
    let m = state.admin.maintenance_public().await?;
    Ok(Json(PublicMaintenance {
        enabled: m.enabled,
        message: m.message,
    }))
}

async fn public_providers(State(state): State<AdminState>) -> ApiResult<Value> {
    let all = state.admin.registry().list(state.admin.db()).await?;
    let active: Vec<Value> = all
        .into_iter()
        .filter(|p| p.enabled && p.configured)
        .map(|p| {
            json!({
                "id": p.id,
                "display_name": p.display_name,
                "kind": p.kind,
                "page": p.page,
            })
        })
        .collect();
    Ok(Json(json!({ "providers": active })))
}

async fn me(State(state): State<AdminState>, headers: HeaderMap) -> ApiResult<Value> {
    let user_id = actor(&state, &headers).await?;
    let info = state.admin.me(user_id).await?;
    Ok(Json(
        serde_json::to_value(info).map_err(|e| AppError::Internal(e.into()))?,
    ))
}

async fn list_providers(State(state): State<AdminState>, headers: HeaderMap) -> ApiResult<Value> {
    let user_id = actor(&state, &headers).await?;
    let providers = state.admin.list_providers(user_id).await?;
    Ok(Json(json!({ "providers": providers })))
}

async fn update_provider(
    State(state): State<AdminState>,
    headers: HeaderMap,
    Path(id): Path<String>,
    Json(body): Json<UpdateProviderBody>,
) -> ApiResult<Value> {
    let user_id = actor(&state, &headers).await?;
    let updated = state
        .admin
        .update_provider(user_id, &id, body.enabled, body.config)
        .await?;
    Ok(Json(
        serde_json::to_value(updated).map_err(|e| AppError::Internal(e.into()))?,
    ))
}

async fn get_maintenance(State(state): State<AdminState>, headers: HeaderMap) -> ApiResult<MaintenanceState> {
    let user_id = actor(&state, &headers).await?;
    Ok(Json(state.admin.get_maintenance(user_id).await?))
}

async fn set_maintenance(
    State(state): State<AdminState>,
    headers: HeaderMap,
    Json(body): Json<MaintenanceState>,
) -> ApiResult<MaintenanceState> {
    let user_id = actor(&state, &headers).await?;
    Ok(Json(state.admin.set_maintenance(user_id, body).await?))
}

async fn get_storage(State(state): State<AdminState>, headers: HeaderMap) -> ApiResult<Value> {
    let user_id = actor(&state, &headers).await?;
    let view = state.admin.get_storage(user_id).await?;
    Ok(Json(
        serde_json::to_value(view).map_err(|e| AppError::Internal(e.into()))?,
    ))
}

async fn set_storage(
    State(state): State<AdminState>,
    headers: HeaderMap,
    Json(body): Json<StorageConfigInput>,
) -> ApiResult<Value> {
    let user_id = actor(&state, &headers).await?;
    let view = state.admin.set_storage(user_id, body).await?;
    Ok(Json(
        serde_json::to_value(view).map_err(|e| AppError::Internal(e.into()))?,
    ))
}

async fn list_users(
    State(state): State<AdminState>,
    headers: HeaderMap,
    Query(query): Query<UsersQuery>,
) -> ApiResult<Value> {
    let user_id = actor(&state, &headers).await?;
    let users = state
        .admin
        .list_users(user_id, query.q.as_deref(), query.limit, query.offset)
        .await?;
    Ok(Json(json!({ "users": users })))
}

async fn suspend_user(
    State(state): State<AdminState>,
    headers: HeaderMap,
    Path(id): Path<String>,
) -> Result<StatusCode, JsonError> {
    let user_id = actor(&state, &headers).await?;
    state.admin.set_user_suspended(user_id, &id, true).await?;
    Ok(StatusCode::NO_CONTENT)
}

async fn unsuspend_user(
    State(state): State<AdminState>,
    headers: HeaderMap,
    Path(id): Path<String>,
) -> Result<StatusCode, JsonError> {
    let user_id = actor(&state, &headers).await?;
    state.admin.set_user_suspended(user_id, &id, false).await?;
    Ok(StatusCode::NO_CONTENT)
}

async fn sign_out_user(
    State(state): State<AdminState>,
    headers: HeaderMap,
    Path(id): Path<String>,
) -> Result<StatusCode, JsonError> {
    let user_id = actor(&state, &headers).await?;
    state.admin.force_sign_out_user(user_id, &id).await?;
    Ok(StatusCode::NO_CONTENT)
}

async fn list_admin_roles(State(state): State<AdminState>, headers: HeaderMap) -> ApiResult<Value> {
    let user_id = actor(&state, &headers).await?;
    let roles = state.admin.list_admin_roles(user_id).await?;
    Ok(Json(json!({ "roles": roles })))
}

async fn list_staff(State(state): State<AdminState>, headers: HeaderMap) -> ApiResult<Value> {
    let user_id = actor(&state, &headers).await?;
    let staff = state.admin.list_staff(user_id).await?;
    Ok(Json(json!({ "staff": staff })))
}

async fn assign_staff(
    State(state): State<AdminState>,
    headers: HeaderMap,
    Path(target_id): Path<String>,
    Json(body): Json<AssignStaffBody>,
) -> ApiResult<Value> {
    let user_id = actor(&state, &headers).await?;
    let member = state.admin.assign_staff(user_id, &target_id, body.role).await?;
    Ok(Json(
        serde_json::to_value(member).map_err(|e| AppError::Internal(e.into()))?,
    ))
}

async fn remove_staff(
    State(state): State<AdminState>,
    headers: HeaderMap,
    Path(target_id): Path<String>,
) -> Result<StatusCode, JsonError> {
    let user_id = actor(&state, &headers).await?;
    state.admin.remove_staff(user_id, &target_id).await?;
    Ok(StatusCode::NO_CONTENT)
}

async fn list_workspace_roles(State(state): State<AdminState>, headers: HeaderMap) -> ApiResult<Value> {
    let user_id = actor(&state, &headers).await?;
    let roles = state.admin.list_workspace_roles(user_id).await?;
    Ok(Json(json!({ "roles": roles })))
}

async fn update_workspace_role(
    State(state): State<AdminState>,
    headers: HeaderMap,
    Path(role): Path<String>,
    Json(body): Json<UpdateWorkspaceRoleBody>,
) -> ApiResult<Value> {
    let user_id = actor(&state, &headers).await?;
    let updated = state
        .admin
        .update_workspace_role(user_id, &role, body.permissions)
        .await?;
    Ok(Json(
        serde_json::to_value(updated).map_err(|e| AppError::Internal(e.into()))?,
    ))
}
