use std::sync::Arc;
use std::time::Duration;

use async_trait::async_trait;
use foundation_core::{AppError, Authenticate, Feature, Limiter, Redis, RequestContext, SignedIn, parse_id};
use foundation_mail::{Mailer, clean_address};
use foundation_proto::accounts::*;
use sha2::{Digest, Sha256};
use sqlx::{PgConnection, PgPool};
use uuid::Uuid;

use crate::access::create_workspace;
use crate::codes::{self, Codes};
use crate::google::{self, Google, Identity};
use crate::tokens::AccessTokens;
use crate::{email, passwords, sessions};

const PLATFORMS: &[&str] = &["android", "ios", "macos", "windows", "linux", "web"];
const LONGEST_NAME: usize = 80;
const WRONG_PASSWORDS: u32 = 10;
const WRONG_PASSWORD_WINDOW: Duration = Duration::from_secs(15 * 60);

#[derive(Clone)]
pub struct Accounts {
    db: PgPool,
    limiter: Limiter,
    codes: Codes,
    tokens: AccessTokens,
    mailer: Arc<dyn Mailer>,
    google: Option<Google>,
}

type UserRow = (Uuid, String, String, bool);
const USER: &str = "id, email, name, password_hash IS NOT NULL";

fn user((id, email, name, has_password): UserRow) -> User {
    User {
        id: id.to_string(),
        email,
        name,
        has_password,
    }
}

fn address(input: &str) -> Result<String, AppError> {
    clean_address(input).ok_or(AppError::invalid("invalid_email", "email"))
}

fn person_name(input: &str) -> Result<String, AppError> {
    let name = input.trim();
    match name.chars().count() {
        0 => Err(AppError::invalid("name_required", "name")),
        1..=LONGEST_NAME => Ok(name.to_owned()),
        _ => Err(AppError::invalid("name_too_long", "name")),
    }
}

fn device(input: Option<NewDevice>) -> Result<NewDevice, AppError> {
    let device = input.ok_or(AppError::invalid("invalid_device", "device"))?;
    if !PLATFORMS.contains(&device.platform.as_str()) {
        return Err(AppError::invalid("invalid_device", "device"));
    }
    let name: String = device.name.trim().chars().take(LONGEST_NAME).collect();
    Ok(NewDevice {
        name: if name.is_empty() { device.platform.clone() } else { name },
        ..device
    })
}

impl Accounts {
    pub fn new(
        db: PgPool,
        redis: Redis,
        mailer: Arc<dyn Mailer>,
        token_secret: &str,
        google: Option<foundation_core::config::Google>,
    ) -> anyhow::Result<Self> {
        let limiter = Limiter::new(redis.clone());
        let google = google
            .map(|settings| Google::new(settings, redis.clone()))
            .transpose()?;
        let codes = Codes::new(redis, limiter.clone(), token_secret.to_owned());
        Ok(Self {
            db,
            limiter,
            codes,
            tokens: AccessTokens::new(token_secret)?,
            mailer,
            google,
        })
    }

    async fn find_user(&self, id: Uuid) -> Result<User, AppError> {
        let sql = sqlx::AssertSqlSafe(format!("SELECT {USER} FROM users WHERE id = $1"));
        let row: UserRow = sqlx::query_as(sql).bind(id).fetch_one(&self.db).await?;
        Ok(user(row))
    }

    /// Adds the device and reads the person back, as part of the caller's transaction.
    async fn start(&self, tx: &mut PgConnection, user_id: Uuid, device: &NewDevice) -> Result<Session, AppError> {
        let (person, refresh_token) = sessions::add_device(&mut *tx, user_id, &device.name, &device.platform).await?;
        let sql = sqlx::AssertSqlSafe(format!("SELECT {USER} FROM users WHERE id = $1"));
        let row: UserRow = sqlx::query_as(sql).bind(user_id).fetch_one(tx).await?;
        self.session(person, refresh_token, user(row))
    }

    fn session(&self, person: SignedIn, refresh_token: String, user: User) -> Result<Session, AppError> {
        let (access_token, access_expires_at_ms) = self.tokens.create(person)?;
        let device_id = person.device_id.to_string();
        Ok(Session {
            access_token,
            refresh_token,
            user: Some(user),
            device_id,
            access_expires_at_ms,
        })
    }
}

/// Whose Google account it is. Someone new gets an account.
async fn user_of(tx: &mut PgConnection, identity: Identity) -> Result<Uuid, AppError> {
    let Identity { google_id, name, email } = identity;
    let known: Option<Uuid> = sqlx::query_scalar("SELECT user_id FROM google_accounts WHERE google_id = $1")
        .bind(&google_id)
        .fetch_optional(&mut *tx)
        .await?;
    if let Some(user_id) = known {
        return Ok(user_id);
    }
    let email = email.and_then(|email| clean_address(&email));
    let email = email.ok_or(AppError::Conflict("google_unsure"))?;
    let before_at = email.split('@').next().unwrap_or_default();
    let name = name.as_deref().map(str::trim).filter(|name| !name.is_empty());
    let name: String = name.unwrap_or(before_at).chars().take(LONGEST_NAME).collect();
    let added: Option<Uuid> = sqlx::query_scalar(
        "INSERT INTO users (id, email, name) VALUES ($1, $2, $3) ON CONFLICT (email) DO NOTHING RETURNING id",
    )
    .bind(Uuid::now_v7())
    .bind(&email)
    .bind(&name)
    .fetch_optional(&mut *tx)
    .await?;
    let user_id = match added {
        Some(user_id) => {
            create_workspace(&mut *tx, Uuid::now_v7(), user_id, &name, true).await?;
            user_id
        }
        None => user_with(&mut *tx, &email).await?,
    };
    // Pressed twice, both arrive here with the same person.
    sqlx::query("INSERT INTO google_accounts (google_id, user_id) VALUES ($1, $2) ON CONFLICT DO NOTHING")
        .bind(&google_id)
        .bind(user_id)
        .execute(tx)
        .await?;
    Ok(user_id)
}

async fn user_with(tx: &mut PgConnection, email: &str) -> Result<Uuid, AppError> {
    let id = sqlx::query_scalar("SELECT id FROM users WHERE email = $1")
        .bind(email)
        .fetch_optional(tx)
        .await?;
    id.ok_or(AppError::Conflict("no_account"))
}

impl AccountsHandler for Accounts {
    type Context = RequestContext;
    type Error = AppError;

    /// Never looks up whether there is an account, so the answer can't give it away.
    async fn send_code(&self, _: &RequestContext, request: SendCodeRequest) -> Result<CodeSent, AppError> {
        let address = address(&request.email)?;
        let code = self.codes.create(&address).await?;
        if let Err(error) = self
            .mailer
            .send(email::sign_in_code(&address, &code, &request.language))
            .await
        {
            tracing::error!(%error, "a code couldn't be emailed");
            self.codes.not_sent(&address).await;
            return Err(AppError::TryAgain);
        }
        Ok(CodeSent {
            expires_in_seconds: codes::LIFETIME.as_secs() as i32,
            next_code_in_seconds: codes::WAIT.as_secs() as i32,
        })
    }

    async fn sign_up(&self, _: &RequestContext, request: SignUpRequest) -> Result<Session, AppError> {
        let (address, name) = (address(&request.email)?, person_name(&request.name)?);
        let device = device(request.device)?;
        if let Some(password) = &request.password {
            passwords::check(password)?;
        }
        let code = self.codes.check(&address, &request.code).await?;
        let password_hash = match &request.password {
            Some(password) => Some(passwords::hash(password).await?),
            None => None,
        };

        let mut tx = self.db.begin().await?;
        let user_id: Option<Uuid> = sqlx::query_scalar(
            "INSERT INTO users (id, email, name, password_hash) VALUES ($1, $2, $3, $4)
             ON CONFLICT (email) DO NOTHING RETURNING id",
        )
        .bind(Uuid::now_v7())
        .bind(&address)
        .bind(&name)
        .bind(password_hash)
        .fetch_optional(&mut *tx)
        .await?;
        let user_id = user_id.ok_or(AppError::Conflict("account_exists"))?;
        create_workspace(&mut tx, Uuid::now_v7(), user_id, &name, true).await?;
        let session = self.start(&mut tx, user_id, &device).await?;
        self.codes.use_up(code).await?;
        tx.commit().await?;
        Ok(session)
    }

    async fn sign_in_with_code(&self, _: &RequestContext, request: SignInWithCodeRequest) -> Result<Session, AppError> {
        let (address, device) = (address(&request.email)?, device(request.device)?);
        let code = self.codes.check(&address, &request.code).await?;
        let mut tx = self.db.begin().await?;
        let user_id = user_with(&mut tx, &address).await?;
        let session = self.start(&mut tx, user_id, &device).await?;
        self.codes.use_up(code).await?;
        tx.commit().await?;
        Ok(session)
    }

    async fn sign_in_with_password(
        &self,
        _: &RequestContext,
        request: SignInWithPasswordRequest,
    ) -> Result<Session, AppError> {
        let (address, device) = (address(&request.email)?, device(request.device)?);
        let limit = format!("password:{}", hex::encode(Sha256::digest(&address)));
        match self.limiter.hit(&limit, WRONG_PASSWORDS, WRONG_PASSWORD_WINDOW).await {
            // Without Redis people can still sign in; hashing is slow enough to hold back guessing.
            Ok(()) | Err(AppError::TryAgain) => {}
            Err(error) => return Err(error),
        }
        let found: Option<(Uuid, Option<String>)> =
            sqlx::query_as("SELECT id, password_hash FROM users WHERE email = $1")
                .bind(&address)
                .fetch_optional(&self.db)
                .await?;
        let (user_id, hash) = found.map_or((None, None), |(id, hash)| (Some(id), hash));
        let right = passwords::verify(&request.password, hash).await?;
        let (true, Some(user_id)) = (right, user_id) else {
            return Err(AppError::invalid("wrong_credentials", "password"));
        };
        let _ = self.limiter.forget(&limit).await;
        let mut tx = self.db.begin().await?;
        let session = self.start(&mut tx, user_id, &device).await?;
        tx.commit().await?;
        Ok(session)
    }

    async fn reset_password(&self, _: &RequestContext, request: ResetPasswordRequest) -> Result<Session, AppError> {
        let (address, device) = (address(&request.email)?, device(request.device)?);
        passwords::check(&request.new_password)?;
        let code = self.codes.check(&address, &request.code).await?;
        let hash = passwords::hash(&request.new_password).await?;
        let mut tx = self.db.begin().await?;
        let user_id = user_with(&mut tx, &address).await?;
        sqlx::query("UPDATE users SET password_hash = $2 WHERE id = $1")
            .bind(user_id)
            .bind(hash)
            .execute(&mut *tx)
            .await?;
        sessions::sign_out_everywhere(&mut tx, user_id).await?;
        let session = self.start(&mut tx, user_id, &device).await?;
        self.codes.use_up(code).await?;
        tx.commit().await?;
        Ok(session)
    }

    async fn options(&self, _: &RequestContext, _: OptionsRequest) -> Result<SignInOptions, AppError> {
        Ok(SignInOptions {
            google_page: self.google.as_ref().map(Google::page).unwrap_or_default(),
        })
    }

    async fn start_google(&self, _: &RequestContext, request: StartGoogleRequest) -> Result<GooglePage, AppError> {
        let google = self.google.as_ref().ok_or(AppError::NotFound)?;
        Ok(GooglePage {
            url: google.start(&request.state, &request.code_challenge)?,
        })
    }

    async fn confirm_google(
        &self,
        _: &RequestContext,
        request: ConfirmGoogleRequest,
    ) -> Result<GoogleConfirmed, AppError> {
        let google = self.google.as_ref().ok_or(AppError::NotFound)?;
        google::check_challenge(&request.challenge)?;
        let identity = google.identify(&request.google_code, &request.google_verifier).await?;
        let mut tx = self.db.begin().await?;
        let user_id = user_of(&mut tx, identity).await?;
        tx.commit().await?;
        Ok(GoogleConfirmed {
            code: google.confirm(user_id, &request.challenge).await?,
        })
    }

    async fn sign_in_with_google(
        &self,
        _: &RequestContext,
        request: SignInWithGoogleRequest,
    ) -> Result<Session, AppError> {
        let google = self.google.as_ref().ok_or(AppError::NotFound)?;
        let device = device(request.device)?;
        let user_id = google.take(&request.code, &request.verifier).await?;
        let mut tx = self.db.begin().await?;
        let session = self.start(&mut tx, user_id, &device).await?;
        tx.commit().await?;
        Ok(session)
    }

    async fn refresh(&self, _: &RequestContext, request: RefreshRequest) -> Result<Session, AppError> {
        let (person, token) = sessions::refresh(&self.db, &request.refresh_token).await?;
        let user = self.find_user(person.user_id).await?;
        self.session(person, token, user)
    }

    async fn sign_out(&self, ctx: &RequestContext, _: SignOutRequest) -> Result<Done, AppError> {
        let me = ctx.user()?;
        let mut tx = self.db.begin().await?;
        sessions::sign_out_device(&mut tx, me.user_id, me.device_id).await?;
        tx.commit().await?;
        Ok(Done {})
    }

    async fn me(&self, ctx: &RequestContext, _: MeRequest) -> Result<User, AppError> {
        self.find_user(ctx.user()?.user_id).await
    }

    async fn update_me(&self, ctx: &RequestContext, request: UpdateMeRequest) -> Result<User, AppError> {
        let me = ctx.user()?;
        if let Some(name) = &request.name {
            sqlx::query("UPDATE users SET name = $2 WHERE id = $1")
                .bind(me.user_id)
                .bind(person_name(name)?)
                .execute(&self.db)
                .await?;
        }
        self.find_user(me.user_id).await
    }

    async fn list_devices(&self, ctx: &RequestContext, _: ListDevicesRequest) -> Result<DeviceList, AppError> {
        let me = ctx.user()?;
        let rows: Vec<(Uuid, String, String, i64)> = sqlx::query_as(
            "SELECT id, name, platform, (extract(epoch FROM last_seen_at) * 1000)::bigint
             FROM devices WHERE user_id = $1 AND signed_out_at IS NULL ORDER BY last_seen_at DESC, id DESC",
        )
        .bind(me.user_id)
        .fetch_all(&self.db)
        .await?;
        let items = rows.into_iter().map(|(id, name, platform, last_seen_at_ms)| Device {
            id: id.to_string(),
            name,
            platform,
            last_seen_at_ms,
            current: id == me.device_id,
        });
        Ok(DeviceList { items: items.collect() })
    }

    async fn sign_out_device(&self, ctx: &RequestContext, request: SignOutDeviceRequest) -> Result<Done, AppError> {
        let me = ctx.user()?;
        let mut tx = self.db.begin().await?;
        sessions::sign_out_device(&mut tx, me.user_id, parse_id(&request.id)?).await?;
        tx.commit().await?;
        Ok(Done {})
    }
}

#[async_trait]
impl Feature for Accounts {
    fn name(&self) -> &'static str {
        "accounts"
    }

    async fn call(&self, ctx: &RequestContext, method: &str, payload: &[u8]) -> Result<Option<Vec<u8>>, AppError> {
        self.dispatch(ctx, method, payload).await
    }
}

#[async_trait]
impl Authenticate for Accounts {
    async fn authenticate(&self, access_token: &str) -> Result<Option<SignedIn>, AppError> {
        let Some(person) = self.tokens.read(access_token) else {
            return Ok(None);
        };
        let signed_in: bool = sqlx::query_scalar(
            "SELECT EXISTS (SELECT 1 FROM devices WHERE id = $1 AND user_id = $2 AND signed_out_at IS NULL)",
        )
        .bind(person.device_id)
        .bind(person.user_id)
        .fetch_one(&self.db)
        .await?;
        Ok(signed_in.then_some(person))
    }
}
