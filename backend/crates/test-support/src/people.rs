use foundation_core::Limiter;
use foundation_proto::accounts::{
    CodeSent, NewDevice, SendCodeRequest, Session, SignInWithPasswordRequest, SignUpRequest,
};
use foundation_proto::workspaces::{ListRequest, WorkspaceList};
use uuid::Uuid;

use crate::TestApp;

pub fn new_device() -> Option<NewDevice> {
    Some(NewDevice {
        name: "Test phone".into(),
        platform: "android".into(),
    })
}

/// Someone with an account, signed in on one device.
pub struct Person {
    pub user_id: String,
    pub email: String,
    pub password: String,
    pub access_token: String,
    pub refresh_token: String,
    pub device_id: String,
    /// Their personal one.
    pub workspace_id: String,
}

impl Person {
    pub async fn sign_up(app: &TestApp, email: &str) -> Self {
        let password = "a password for tests";
        let request = SendCodeRequest {
            email: email.into(),
            language: "en".into(),
        };
        let _: CodeSent = app.call("accounts/SendCode", None, &request).await.expect("a code");
        let request = SignUpRequest {
            email: email.into(),
            code: app.mailbox.code_for(email),
            name: email.split('@').next().unwrap_or_default().into(),
            password: Some(password.into()),
            device: new_device(),
        };
        let session: Session = app.call("accounts/SignUp", None, &request).await.expect("an account");
        Self::with(app, session, email, password).await
    }

    async fn with(app: &TestApp, session: Session, email: &str, password: &str) -> Self {
        let list: WorkspaceList = app
            .call("workspaces/List", Some(&session.access_token), &ListRequest {})
            .await
            .expect("workspaces");
        let own = list
            .items
            .into_iter()
            .find(|workspace| workspace.personal)
            .expect("a personal workspace");
        Self {
            workspace_id: own.id,
            user_id: session.user.expect("a user").id,
            email: email.into(),
            password: password.into(),
            access_token: session.access_token,
            refresh_token: session.refresh_token,
            device_id: session.device_id,
        }
    }

    pub async fn second_device(&self, app: &TestApp) -> Self {
        let request = SignInWithPasswordRequest {
            email: self.email.clone(),
            password: self.password.clone(),
            device: new_device(),
        };
        let session: Session = app
            .call("accounts/SignInWithPassword", None, &request)
            .await
            .expect("a session");
        Self::with(app, session, &self.email, &self.password).await
    }
}

impl TestApp {
    /// As if a minute had passed since the last code.
    pub async fn allow_new_code(&self, email: &str) {
        let limiter = Limiter::new(self.redis.clone());
        limiter
            .forget(&foundation_auth::minute_limit(email))
            .await
            .expect("Redis");
    }

    /// As if every code had run out.
    pub async fn forget_codes(&self) {
        let pattern = self.redis.key("code:*");
        let keys: Vec<String> = self
            .redis
            .run(async |redis| redis::cmd("KEYS").arg(pattern).query_async(redis).await)
            .await
            .expect("Redis");
        assert!(!keys.is_empty(), "there was no code");
        self.redis
            .run(async |redis| redis::cmd("DEL").arg(keys).query_async::<()>(redis).await)
            .await
            .expect("Redis");
    }

    /// Straight into the database, for when codes can't be used.
    pub async fn add_user(&self, email: &str, password: &str) {
        let hash = foundation_auth::hash_password(password).await.expect("a hash");
        sqlx::query("INSERT INTO users (id, email, name, password_hash) VALUES ($1, $2, 'Test', $3)")
            .bind(Uuid::now_v7())
            .bind(email)
            .bind(hash)
            .execute(&self.db)
            .await
            .expect("a user");
    }

    pub async fn signed_in_devices(&self, email: &str) -> i64 {
        sqlx::query_scalar(
            "SELECT count(*) FROM devices JOIN users ON users.id = user_id WHERE email = $1 AND signed_out_at IS NULL",
        )
        .bind(email)
        .fetch_one(&self.db)
        .await
        .expect("a number")
    }
}
