//! Accounts, sign-in and devices. The `accounts` feature, and the check every request goes through.

mod access;
mod codes;
mod email;
mod google;
mod passwords;
mod service;
mod sessions;
mod tokens;

pub use access::{Role, create_workspace, require_member};
pub use codes::minute_limit;
pub use passwords::hash as hash_password;
pub use service::Accounts;
pub use sessions::sign_out_device;
