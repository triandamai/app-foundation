//! A whole server for a test, with its own database and its own corner of Redis.
//! Needs the services from `infra/compose.yml`.

mod database;

use std::sync::Arc;
use std::time::Duration;

use async_trait::async_trait;
use axum::Router;
use axum::body::{Body, to_bytes};
use axum::http::{HeaderMap, Request};
use foundation_core::{AppError, Authenticate, Feature, Redis, SignedIn};
use foundation_proto::common::ErrorBody;
use foundation_server::{AppState, REQUEST_TIMEOUT, router};
use prost::Message;
use sqlx::PgPool;
use tower::ServiceExt;
use uuid::Uuid;

use database::TestDatabase;

fn setting(name: &str, default: &str) -> String {
    std::env::var(name).unwrap_or_else(|_| default.to_owned())
}

/// Redis with a prefix nobody else uses.
pub fn redis() -> Redis {
    let url = setting("TEST_REDIS_URL", "redis://127.0.0.1:6389");
    Redis::new(&url, format!("test:{}", Uuid::now_v7())).expect("a valid Redis address")
}

pub fn redis_that_is_down() -> Redis {
    Redis::new("redis://127.0.0.1:1", "down").expect("a valid Redis address")
}

pub struct Setup {
    /// Added to the features the real server has.
    pub features: Vec<Box<dyn Feature>>,
    pub timeout: Duration,
    pub redis_down: bool,
    pub migrated: bool,
}

impl Default for Setup {
    fn default() -> Self {
        Self {
            features: vec![],
            timeout: REQUEST_TIMEOUT,
            redis_down: false,
            migrated: true,
        }
    }
}

pub struct TestApp {
    pub db: PgPool,
    pub redis: Redis,
    router: Router,
    _database: TestDatabase,
}

struct Nobody;

#[async_trait]
impl Authenticate for Nobody {
    async fn authenticate(&self, _: &str) -> Result<Option<SignedIn>, AppError> {
        Ok(None)
    }
}

pub async fn app() -> TestApp {
    app_with(Setup::default()).await
}

pub async fn app_with(setup: Setup) -> TestApp {
    let database = TestDatabase::create(setup.migrated).await;
    let db = database.connect().await;
    let redis = if setup.redis_down {
        redis_that_is_down()
    } else {
        redis()
    };
    let mut state = AppState::new(db.clone(), Arc::new(Nobody), setup.features);
    state.timeout = setup.timeout;
    TestApp {
        db,
        redis,
        router: router(state),
        _database: database,
    }
}

pub struct Answer {
    pub status: u16,
    pub headers: HeaderMap,
    pub body: Vec<u8>,
}

impl Answer {
    pub fn error(&self) -> ErrorBody {
        ErrorBody::decode(self.body.as_slice()).expect("an error body")
    }

    pub fn key(&self) -> String {
        self.error().key
    }
}

impl TestApp {
    pub async fn get(&self, path: &str) -> Answer {
        self.send(Request::get(path).body(Body::empty())).await
    }

    pub async fn post(&self, path: &str, token: Option<&str>, body: Vec<u8>) -> Answer {
        let mut request = Request::post(path);
        if let Some(token) = token {
            request = request.header("authorization", format!("Bearer {token}"));
        }
        self.send(request.body(Body::from(body))).await
    }

    async fn send(&self, request: Result<Request<Body>, axum::http::Error>) -> Answer {
        let response = self
            .router
            .clone()
            .oneshot(request.expect("a valid request"))
            .await
            .expect("an answer");
        let (parts, body) = response.into_parts();
        let body = to_bytes(body, usize::MAX).await.expect("a whole answer").to_vec();
        Answer {
            status: parts.status.as_u16(),
            headers: parts.headers,
            body,
        }
    }
}
