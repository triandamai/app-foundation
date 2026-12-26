//! The HTTP side of the server. One route serves every feature.

mod http;

use std::collections::HashMap;
use std::sync::Arc;
use std::time::Duration;

use anyhow::Context;
use foundation_auth::Accounts;
use foundation_core::config::Config;
use foundation_core::{Authenticate, Feature, Redis};
use foundation_mail::{ConsoleMailer, Mailer, SmtpMailer};
use foundation_workspaces::Workspaces;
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

/// What the features are built from.
pub struct Services {
    pub db: PgPool,
    pub redis: Redis,
    pub mailer: Arc<dyn Mailer>,
    pub token_secret: String,
}

impl Services {
    pub fn new(config: &Config, db: PgPool) -> anyhow::Result<Self> {
        let mailer: Arc<dyn Mailer> = match &config.smtp {
            Some(smtp) => Arc::new(SmtpMailer::new(smtp)?),
            None => Arc::new(ConsoleMailer),
        };
        let redis = Redis::new(&config.redis_url, "foundation").context("REDIS_URL isn't valid")?;
        Ok(Self {
            db,
            redis,
            mailer,
            token_secret: config.token_secret.clone(),
        })
    }
}

impl AppState {
    /// Every feature the server has. `extra` is for tests.
    pub fn new(services: Services, extra: Vec<Box<dyn Feature>>) -> anyhow::Result<Self> {
        let Services {
            db,
            redis,
            mailer,
            token_secret,
        } = services;
        let accounts = Accounts::new(db.clone(), redis.clone(), mailer.clone(), &token_secret)?;
        let mut features: Vec<Box<dyn Feature>> = vec![
            Box::new(accounts.clone()),
            Box::new(Workspaces::new(db.clone(), redis, mailer)),
        ];
        features.extend(extra);

        let mut by_name = HashMap::new();
        for feature in features {
            let name = feature.name();
            anyhow::ensure!(
                by_name.insert(name, feature).is_none(),
                "two features are called {name}"
            );
        }
        Ok(Self {
            db,
            auth: Arc::new(accounts),
            features: Arc::new(by_name),
            timeout: REQUEST_TIMEOUT,
        })
    }
}

/// Brings the database up to date. Safe when several servers start together: sqlx holds a lock.
pub async fn migrate(db: &PgPool) -> Result<(), sqlx::migrate::MigrateError> {
    sqlx::migrate!("../../migrations").run(db).await
}
