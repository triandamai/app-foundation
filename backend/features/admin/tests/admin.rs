use foundation_auth::{Role, WorkspacePermission, require_workspace_permission};
use foundation_proto::accounts::{
    MeRequest, OptionsRequest, SignInOptions, SignInWithPasswordRequest, StartGoogleRequest, User,
};
use foundation_test_support::{Person, app, new_device};
use serde_json::json;

#[tokio::test]
async fn admin_rbac_enforces_roles_and_protects_last_super_admin() {
    let app = app().await;
    let super_admin = Person::sign_up(&app, "super@example.com").await;
    let admin = Person::sign_up(&app, "admin@example.com").await;
    let support = Person::sign_up(&app, "support@example.com").await;
    let viewer = Person::sign_up(&app, "viewer@example.com").await;
    let regular = Person::sign_up(&app, "regular@example.com").await;

    app.make_admin(&super_admin.user_id, "super_admin").await;
    app.make_admin(&admin.user_id, "admin").await;
    app.make_admin(&support.user_id, "support").await;
    app.make_admin(&viewer.user_id, "viewer").await;

    // Regular user cannot access any admin endpoint.
    let res = app
        .json_request("GET", "/admin/me", Some(&regular.access_token), None)
        .await;
    assert_eq!(res.status, 403);

    // Viewer can read dashboard & roles, cannot mutate.
    let res = app
        .json_request("GET", "/admin/me", Some(&viewer.access_token), None)
        .await;
    assert_eq!(res.status, 200);
    assert_eq!(res.json()["role"], "viewer");
    let res = app
        .json_request(
            "PUT",
            "/admin/maintenance",
            Some(&viewer.access_token),
            Some(json!({"enabled": true, "message": "hi", "allow_admins": true})),
        )
        .await;
    assert_eq!(res.status, 403);

    // Support can manage users, cannot change auth or staff.
    let res = app
        .json_request(
            "PUT",
            "/admin/auth/providers/google",
            Some(&support.access_token),
            Some(json!({"enabled": false})),
        )
        .await;
    assert_eq!(res.status, 403);

    // Admin can toggle maintenance, cannot assign staff.
    let res = app
        .json_request(
            "PUT",
            &format!("/admin/staff/{}", regular.user_id),
            Some(&admin.access_token),
            Some(json!({"role": "viewer"})),
        )
        .await;
    assert_eq!(res.status, 403);

    // Super admin can assign and remove staff.
    let res = app
        .json_request(
            "PUT",
            &format!("/admin/staff/{}", regular.user_id),
            Some(&super_admin.access_token),
            Some(json!({"role": "support"})),
        )
        .await;
    assert_eq!(res.status, 200);
    assert_eq!(res.json()["role"], "support");

    let res = app
        .json_request(
            "DELETE",
            &format!("/admin/staff/{}", regular.user_id),
            Some(&super_admin.access_token),
            None,
        )
        .await;
    assert_eq!(res.status, 204);

    // Cannot demote or remove the last super_admin.
    let res = app
        .json_request(
            "PUT",
            &format!("/admin/staff/{}", super_admin.user_id),
            Some(&super_admin.access_token),
            Some(json!({"role": "admin"})),
        )
        .await;
    assert_eq!(res.status, 409);
    assert_eq!(res.json()["key"], "last_super_admin");

    let res = app
        .json_request(
            "DELETE",
            &format!("/admin/staff/{}", super_admin.user_id),
            Some(&super_admin.access_token),
            None,
        )
        .await;
    assert_eq!(res.status, 409);
    assert_eq!(res.json()["key"], "last_super_admin");
}

#[tokio::test]
async fn auth_providers_can_be_configured_and_enabled_or_disabled_dynamically() {
    let app = app().await;
    let admin = Person::sign_up(&app, "admin@example.com").await;
    app.make_admin(&admin.user_id, "admin").await;

    // All 4 built-in providers are registered.
    let list = app
        .json_request("GET", "/admin/auth/providers", Some(&admin.access_token), None)
        .await;
    assert_eq!(list.status, 200);
    let providers = list.json()["providers"].as_array().unwrap().clone();
    let ids: Vec<&str> = providers.iter().map(|p| p["id"].as_str().unwrap()).collect();
    assert_eq!(ids, vec!["email_password", "email_code", "google", "github"]);

    // Disable email_password -> password sign-in is blocked with provider_disabled.
    let res = app
        .json_request(
            "PUT",
            "/admin/auth/providers/email_password",
            Some(&admin.access_token),
            Some(json!({"enabled": false})),
        )
        .await;
    assert_eq!(res.status, 200);
    assert_eq!(res.json()["enabled"], false);

    let err = app
        .call::<_, foundation_proto::accounts::Session>(
            "accounts/SignInWithPassword",
            None,
            &SignInWithPasswordRequest {
                email: admin.email.clone(),
                password: admin.password.clone(),
                device: new_device(),
            },
        )
        .await
        .unwrap_err();
    assert_eq!(err, "provider_disabled");

    // Re-enable email_password -> works again.
    let res = app
        .json_request(
            "PUT",
            "/admin/auth/providers/email_password",
            Some(&admin.access_token),
            Some(json!({"enabled": true})),
        )
        .await;
    assert_eq!(res.status, 200);
    app.call::<_, foundation_proto::accounts::Session>(
        "accounts/SignInWithPassword",
        None,
        &SignInWithPasswordRequest {
            email: admin.email.clone(),
            password: admin.password.clone(),
            device: new_device(),
        },
    )
    .await
    .unwrap();

    // Disable google -> Options hides google_page and StartGoogle fails with provider_disabled.
    app.json_request(
        "PUT",
        "/admin/auth/providers/google",
        Some(&admin.access_token),
        Some(json!({"enabled": false})),
    )
    .await;
    let opts: SignInOptions = app.call("accounts/Options", None, &OptionsRequest {}).await.unwrap();
    assert!(opts.google_page.is_empty());
    let err = app
        .call::<_, foundation_proto::accounts::GooglePage>(
            "accounts/StartGoogle",
            None,
            &StartGoogleRequest {
                state: "s".into(),
                code_challenge: "a".repeat(43),
            },
        )
        .await
        .unwrap_err();
    assert_eq!(err, "provider_disabled");

    // Configure GitHub dynamically via Admin API; secret is never exposed in responses.
    let res = app
        .json_request(
            "PUT",
            "/admin/auth/providers/github",
            Some(&admin.access_token),
            Some(json!({
                "enabled": true,
                "config": {
                    "client_id": "gh-client-123",
                    "client_secret": "gh-super-secret",
                    "website_url": "https://example.com"
                }
            })),
        )
        .await;
    assert_eq!(res.status, 200);
    let body = res.json();
    assert_eq!(body["configured"], true);
    assert_eq!(body["page"], "https://example.com/github");
    assert_eq!(body["config"]["client_id"], "gh-client-123");
    assert_eq!(body["config"]["has_client_secret"], true);
    assert!(body["config"].get("client_secret").is_none());

    // Public discovery lists enabled + configured providers including GitHub.
    let pub_res = app.get("/auth/providers").await;
    assert_eq!(pub_res.status, 200);
    let pub_json = pub_res.json();
    let pub_ids: Vec<&str> = pub_json["providers"]
        .as_array()
        .unwrap()
        .iter()
        .map(|p| p["id"].as_str().unwrap())
        .collect();
    assert!(pub_ids.contains(&"github"));
    assert!(!pub_ids.contains(&"google"));
}

#[tokio::test]
async fn maintenance_mode_blocks_regular_users_while_allowing_admins_and_healthz() {
    let app = app().await;
    let admin = Person::sign_up(&app, "admin@example.com").await;
    let user = Person::sign_up(&app, "user@example.com").await;
    app.make_admin(&admin.user_id, "admin").await;

    let res = app
        .json_request(
            "PUT",
            "/admin/maintenance",
            Some(&admin.access_token),
            Some(json!({
                "enabled": true,
                "message": "Upgrading database",
                "allow_admins": true
            })),
        )
        .await;
    assert_eq!(res.status, 200);

    // Public status reflects maintenance mode.
    let status = app.get("/admin/status").await;
    assert_eq!(status.status, 200);
    assert_eq!(status.json()["enabled"], true);
    assert_eq!(status.json()["message"], "Upgrading database");

    // Health check stays 200 OK.
    assert_eq!(app.get("/healthz").await.status, 200);

    // Regular user gets maintenance_mode.
    let err = app
        .call::<_, User>("accounts/Me", Some(&user.access_token), &MeRequest {})
        .await
        .unwrap_err();
    assert_eq!(err, "maintenance_mode");

    // Admin is allowed through when allow_admins is true.
    let me: User = app
        .call("accounts/Me", Some(&admin.access_token), &MeRequest {})
        .await
        .unwrap();
    assert_eq!(me.email, "admin@example.com");

    // Turn maintenance mode back off -> regular user works again.
    let res = app
        .json_request(
            "PUT",
            "/admin/maintenance",
            Some(&admin.access_token),
            Some(json!({
                "enabled": false,
                "message": "",
                "allow_admins": true
            })),
        )
        .await;
    assert_eq!(res.status, 200);
    let me: User = app
        .call("accounts/Me", Some(&user.access_token), &MeRequest {})
        .await
        .unwrap();
    assert_eq!(me.email, "user@example.com");
}

#[tokio::test]
async fn storage_configuration_validates_persists_and_redacts_secret() {
    let app = app().await;
    let admin = Person::sign_up(&app, "admin@example.com").await;
    app.make_admin(&admin.user_id, "admin").await;

    let bad = app
        .json_request(
            "PUT",
            "/admin/storage",
            Some(&admin.access_token),
            Some(json!({
                "enabled": true,
                "endpoint": "ftp://invalid",
                "bucket": "b",
                "access_key": "k",
                "secret_key": "s"
            })),
        )
        .await;
    assert_eq!(bad.status, 400);

    let ok = app
        .json_request(
            "PUT",
            "/admin/storage",
            Some(&admin.access_token),
            Some(json!({
                "enabled": true,
                "endpoint": "https://s3.example.com",
                "region": "us-east-1",
                "bucket": "prod-files",
                "access_key": "AKIA_TEST",
                "secret_key": "super-secret-key",
                "largest_file": 10485760,
                "largest_workspace": 104857600
            })),
        )
        .await;
    assert_eq!(ok.status, 200);
    let body = ok.json();
    assert_eq!(body["enabled"], true);
    assert_eq!(body["bucket"], "prod-files");
    assert_eq!(body["has_secret_key"], true);
    assert!(body.get("secret_key").is_none());

    let disabled = app
        .json_request(
            "PUT",
            "/admin/storage",
            Some(&admin.access_token),
            Some(json!({"enabled": false})),
        )
        .await;
    assert_eq!(disabled.status, 200);
    assert_eq!(disabled.json()["enabled"], false);
}

#[tokio::test]
async fn user_management_suspends_signs_out_and_unsuspends() {
    let app = app().await;
    let support = Person::sign_up(&app, "support@example.com").await;
    let user = Person::sign_up(&app, "member@example.com").await;
    app.make_admin(&support.user_id, "support").await;

    let listed = app
        .json_request("GET", "/admin/users?q=member", Some(&support.access_token), None)
        .await;
    assert_eq!(listed.status, 200);
    assert_eq!(listed.json()["users"].as_array().unwrap().len(), 1);

    // Suspend user -> immediately signs out existing token and blocks sign-in.
    let res = app
        .json_request(
            "POST",
            &format!("/admin/users/{}/suspend", user.user_id),
            Some(&support.access_token),
            None,
        )
        .await;
    assert_eq!(res.status, 204);

    let err = app
        .call::<_, User>("accounts/Me", Some(&user.access_token), &MeRequest {})
        .await
        .unwrap_err();
    assert_eq!(err, "signed_out");

    let err = app
        .call::<_, foundation_proto::accounts::Session>(
            "accounts/SignInWithPassword",
            None,
            &SignInWithPasswordRequest {
                email: user.email.clone(),
                password: user.password.clone(),
                device: new_device(),
            },
        )
        .await
        .unwrap_err();
    assert_eq!(err, "account_suspended");

    // Unsuspend -> can sign in again.
    let res = app
        .json_request(
            "POST",
            &format!("/admin/users/{}/unsuspend", user.user_id),
            Some(&support.access_token),
            None,
        )
        .await;
    assert_eq!(res.status, 204);

    app.call::<_, foundation_proto::accounts::Session>(
        "accounts/SignInWithPassword",
        None,
        &SignInWithPasswordRequest {
            email: user.email.clone(),
            password: user.password.clone(),
            device: new_device(),
        },
    )
    .await
    .unwrap();
}

#[tokio::test]
async fn workspace_rbac_checks_and_admin_updates_permissions() {
    let app = app().await;
    let admin = Person::sign_up(&app, "admin@example.com").await;
    let owner = Person::sign_up(&app, "owner@example.com").await;
    let member = Person::sign_up(&app, "member@example.com").await;
    let outsider = Person::sign_up(&app, "out@example.com").await;
    app.make_admin(&admin.user_id, "admin").await;

    let ws_id: uuid::Uuid = owner.workspace_id.parse().unwrap();
    let owner_id: uuid::Uuid = owner.user_id.parse().unwrap();
    let member_id: uuid::Uuid = member.user_id.parse().unwrap();
    let outsider_id: uuid::Uuid = outsider.user_id.parse().unwrap();

    sqlx::query("INSERT INTO memberships (workspace_id, user_id, role) VALUES ($1, $2, 'member')")
        .bind(ws_id)
        .bind(member_id)
        .execute(&app.db)
        .await
        .unwrap();

    // Outsider gets NotFound; owner has DeleteWorkspace; member has WriteData but not DeleteWorkspace.
    assert!(matches!(
        require_workspace_permission(&app.db, outsider_id, ws_id, WorkspacePermission::ReadData).await,
        Err(foundation_core::AppError::NotFound)
    ));
    assert_eq!(
        require_workspace_permission(&app.db, owner_id, ws_id, WorkspacePermission::DeleteWorkspace)
            .await
            .unwrap(),
        Role::Owner
    );
    assert_eq!(
        require_workspace_permission(&app.db, member_id, ws_id, WorkspacePermission::WriteData)
            .await
            .unwrap(),
        Role::Member
    );
    assert!(matches!(
        require_workspace_permission(&app.db, member_id, ws_id, WorkspacePermission::DeleteWorkspace).await,
        Err(foundation_core::AppError::Forbidden)
    ));

    // Admin restricts `member` to read_data only.
    let res = app
        .json_request(
            "PUT",
            "/admin/workspaces/roles/member",
            Some(&admin.access_token),
            Some(json!({"permissions": ["read_data"]})),
        )
        .await;
    assert_eq!(res.status, 200);
    assert_eq!(
        require_workspace_permission(&app.db, member_id, ws_id, WorkspacePermission::ReadData)
            .await
            .unwrap(),
        Role::Member
    );
    assert!(matches!(
        require_workspace_permission(&app.db, member_id, ws_id, WorkspacePermission::WriteData).await,
        Err(foundation_core::AppError::Forbidden)
    ));

    // Owner must keep manage_roles.
    let res = app
        .json_request(
            "PUT",
            "/admin/workspaces/roles/owner",
            Some(&admin.access_token),
            Some(json!({"permissions": ["read_data"]})),
        )
        .await;
    assert_eq!(res.status, 400);
    assert_eq!(res.json()["key"], "owner_requires_manage_roles");
}

#[tokio::test]
async fn live_storage_hot_reload_audit_logs_and_notes_workspace_rbac() {
    let app = app().await;
    let admin = Person::sign_up(&app, "admin@example.com").await;
    let owner = Person::sign_up(&app, "owner@example.com").await;
    let member = Person::sign_up(&app, "member@example.com").await;
    app.make_admin(&admin.user_id, "admin").await;

    // Live storage hot-reload: disabling storage immediately reflects in files/Limits.
    let limits_before: foundation_proto::files::FileLimits = app
        .call(
            "files/Limits",
            Some(&owner.access_token),
            &foundation_proto::files::GetFileLimits {},
        )
        .await
        .unwrap();
    assert!(limits_before.on);

    app.json_request(
        "PUT",
        "/admin/storage",
        Some(&admin.access_token),
        Some(json!({"enabled": false})),
    )
    .await;
    let limits_after: foundation_proto::files::FileLimits = app
        .call(
            "files/Limits",
            Some(&owner.access_token),
            &foundation_proto::files::GetFileLimits {},
        )
        .await
        .unwrap();
    assert!(!limits_after.on);

    // Live Workspace RBAC in Notes: restricting member to read_data blocks notes/Create immediately.
    let ws_id: uuid::Uuid = owner.workspace_id.parse().unwrap();
    let member_id: uuid::Uuid = member.user_id.parse().unwrap();
    sqlx::query("INSERT INTO memberships (workspace_id, user_id, role) VALUES ($1, $2, 'member')")
        .bind(ws_id)
        .bind(member_id)
        .execute(&app.db)
        .await
        .unwrap();

    app.json_request(
        "PUT",
        "/admin/workspaces/roles/member",
        Some(&admin.access_token),
        Some(json!({"permissions": ["read_data"]})),
    )
    .await;

    let err = app
        .call::<_, foundation_proto::notes::Note>(
            "notes/Create",
            Some(&member.access_token),
            &foundation_proto::notes::CreateNote {
                id: uuid::Uuid::now_v7().to_string(),
                workspace_id: owner.workspace_id.clone(),
                title: "Blocked".into(),
                body: None,
                pinned: false,
            },
        )
        .await
        .unwrap_err();
    assert_eq!(err, "forbidden");

    let list: foundation_proto::notes::NoteList = app
        .call(
            "notes/List",
            Some(&member.access_token),
            &foundation_proto::notes::ListNotes {
                workspace_id: owner.workspace_id.clone(),
                after_id: None,
                search: None,
            },
        )
        .await
        .unwrap();
    assert!(list.items.is_empty());

    // Audit logs recorded both mutations.
    let logs = app
        .json_request("GET", "/admin/audit-logs", Some(&admin.access_token), None)
        .await;
    assert_eq!(logs.status, 200);
    let actions: Vec<String> = logs.json()["logs"]
        .as_array()
        .unwrap()
        .iter()
        .map(|l| l["action"].as_str().unwrap().to_owned())
        .collect();
    assert!(actions.contains(&"storage.update".to_owned()));
    assert!(actions.contains(&"workspace.role.update".to_owned()));

    // Generic OAuth start works dynamically for GitHub once configured.
    app.json_request(
        "PUT",
        "/admin/auth/providers/github",
        Some(&admin.access_token),
        Some(json!({
            "enabled": true,
            "config": {
                "client_id": "gh-1",
                "client_secret": "gh-sec",
                "website_url": "https://example.com"
            }
        })),
    )
    .await;
    let started = app
        .json_request(
            "POST",
            "/auth/oauth/github/start",
            None,
            Some(json!({ "state": "st-1", "code_challenge": "a".repeat(43) })),
        )
        .await;
    assert_eq!(started.status, 200);
    assert!(started.json()["url"].as_str().unwrap().contains("client_id=gh-1"));
}
