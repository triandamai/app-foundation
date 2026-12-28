//! Base admin platform feature: auth provider configuration, maintenance mode, storage
//! configuration, user management, admin staff RBAC, and workspace RBAC management.

mod routes;
mod service;

pub use routes::router;
pub use service::{Admin, MaintenanceState, StorageConfigInput, StorageConfigView};
