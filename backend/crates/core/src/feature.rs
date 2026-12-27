//! How a feature plugs into the server.

use async_trait::async_trait;
use uuid::Uuid;

use crate::AppError;

/// Who is asking, for as long as one request runs.
#[derive(Clone, Debug)]
pub struct RequestContext {
    pub request_id: Uuid,
    pub signed_in: Option<SignedIn>,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct SignedIn {
    pub user_id: Uuid,
    pub device_id: Uuid,
}

impl RequestContext {
    /// The person asking, or `signed_out`. Call it first in every method that isn't public.
    pub fn user(&self) -> Result<SignedIn, AppError> {
        self.signed_in.ok_or(AppError::SignedOut)
    }
}

/// One feature, reached at `POST /api/{name}/{method}`. Usually two lines, handing over to the
/// `dispatch` function that `scripts/proto gen` writes.
#[async_trait]
pub trait Feature: Send + Sync {
    fn name(&self) -> &'static str;

    /// `None` means there is no such method.
    async fn call(&self, ctx: &RequestContext, method: &str, payload: &[u8]) -> Result<Option<Vec<u8>>, AppError>;
}

/// Turns an access token into a person.
#[async_trait]
pub trait Authenticate: Send + Sync {
    /// `None` when the token isn't valid any more. An error means that couldn't be checked, which
    /// must not sign anyone out.
    async fn authenticate(&self, access_token: &str) -> Result<Option<SignedIn>, AppError>;
}

/// Reads an id a client sent. One that isn't even an id can't belong to anything.
pub fn parse_id(id: &str) -> Result<Uuid, AppError> {
    id.parse().map_err(|_| AppError::NotFound)
}
