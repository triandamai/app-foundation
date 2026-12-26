//! The HTTP side of the server. One route serves every feature.

mod http;

use std::collections::HashMap;
use std::sync::Arc;
use std::time::Duration;

use foundation_core::config::Config;
use foundation_core::{AppError, Authenticate, Feature, Redis, SignedIn};
use sqlx::PgPool;

pub use http::router;

pub const REQUEST_TIMEOUT: Duration = Duration::from_secs(30);

#[derive(Clone)]
pub struct AppState {
    pub db: PgPool,
    pub auth: Arc<dyn Authenticate>,
    pub features: Arc<HashMap<&'static str, Box<dyn Feature>>>,
    pub timeout: Duration,
}

impl AppState {
    /// Panics at start-up when two features share a name, since one would never be reached.
    pub fn new(db: PgPool, auth: Arc<dyn Authenticate>, features: Vec<Box<dyn Feature>>) -> Self {
        let mut by_name = HashMap::new();
        for feature in features {
            let name = feature.name();
            assert!(
                by_name.insert(name, feature).is_none(),
                "two features are called {name}"
            );
        }
        Self {
            db,
            auth,
            features: Arc::new(by_name),
            timeout: REQUEST_TIMEOUT,
        }
    }

    /// The real server.
    pub fn from_config(_config: &Config, db: PgPool, _redis: Redis) -> anyhow::Result<Self> {
        Ok(Self::new(db, Arc::new(Nobody), vec![]))
    }
}

/// Brings the database up to date. Safe when several servers start together: sqlx holds a lock.
pub async fn migrate(db: &PgPool) -> Result<(), sqlx::migrate::MigrateError> {
    sqlx::migrate!("../../migrations").run(db).await
}

/// Until there are accounts, everybody is signed out.
struct Nobody;

#[async_trait::async_trait]
impl Authenticate for Nobody {
    async fn authenticate(&self, _: &str) -> Result<Option<SignedIn>, AppError> {
        Ok(None)
    }
}
