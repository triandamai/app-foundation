//! What every feature on the device builds on: local data, unsent commands, and staying in step
//! with the server.
//!
//! The app calls one function, [`Engine::call`], with the same messages the server understands. A
//! feature answers from the device; anything else goes to the server.

pub mod checks;
mod engine;
mod error;
mod feature;
mod link;
mod records;
mod server;
mod store;
mod sync;

pub use engine::{Engine, Listener, Options, SecretStore};
pub use error::{Result, SdkError};
pub use feature::{Answer, Context, Feature, Page, ServerRecord};
pub use records::{Records, Stored};

/// Milliseconds since 1970, by this device's clock.
pub fn now_ms() -> i64 {
    std::time::UNIX_EPOCH
        .elapsed()
        .map_or(0, |time| time.as_millis() as i64)
}
