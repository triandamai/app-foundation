use std::time::Duration;

use anyhow::Context;
use foundation_core::Redis;
use foundation_core::config::{Config, Environment};
use foundation_server::{AppState, migrate, router};
use sqlx::postgres::PgPoolOptions;
use tokio::net::TcpListener;
use tokio::signal::unix::{SignalKind, signal};
use tracing_subscriber::EnvFilter;

#[tokio::main]
async fn main() -> anyhow::Result<()> {
    // Real settings win over the file, which exists on developers' machines only.
    match dotenvy::dotenv() {
        Err(error) if !error.not_found() => return Err(error).context("the .env file can't be read"),
        _ => {}
    }
    let config = Config::from_env()?;
    log_as(config.environment);

    let db = PgPoolOptions::new()
        .max_connections(20)
        .acquire_timeout(Duration::from_secs(5))
        .connect(&config.database_url)
        .await
        .context("Postgres can't be reached")?;
    migrate(&db).await.context("the database couldn't be updated")?;
    let redis = Redis::new(&config.redis_url, "foundation").context("REDIS_URL isn't valid")?;

    let state = AppState::from_config(&config, db.clone(), redis)?;
    let listener = TcpListener::bind(("0.0.0.0", config.port))
        .await
        .context("the port is in use")?;
    tracing::info!(port = config.port, "ready");
    axum::serve(listener, router(state))
        .with_graceful_shutdown(asked_to_stop())
        .await?;
    db.close().await;
    tracing::info!("stopped");
    Ok(())
}

fn log_as(environment: Environment) {
    let filter = EnvFilter::try_from_default_env().unwrap_or_else(|_| EnvFilter::new("info"));
    let log = tracing_subscriber::fmt().with_env_filter(filter);
    match environment {
        Environment::Development => log.init(),
        Environment::Production => log.json().init(),
    }
}

/// Running requests finish first. They can't take longer than the request timeout.
async fn asked_to_stop() {
    let mut terminate = signal(SignalKind::terminate()).expect("a signal handler");
    tokio::select! {
        _ = tokio::signal::ctrl_c() => {}
        _ = terminate.recv() => {}
    }
    tracing::info!("stopping");
}
