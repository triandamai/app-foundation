//! What every feature builds on: settings, errors, the request, Postgres and Redis.

pub mod config;
mod error;
mod feature;
mod limiter;
mod redis;

pub use error::AppError;
pub use feature::{Authenticate, Feature, RequestContext, SignedIn, parse_id};
pub use limiter::Limiter;
pub use redis::Redis;
