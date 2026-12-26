use foundation_core::config::{Config, Environment};

const COMPLETE: &[(&str, &str)] = &[
    ("ENVIRONMENT", "production"),
    ("DATABASE_URL", "postgres://db/app"),
    ("REDIS_URL", "redis://cache"),
    ("TOKEN_SECRET", "0123456789abcdef0123456789abcdef"),
    ("BROKER_URL", "mqtts://broker.example.com"),
    ("BROKER_WEB_URL", "wss://broker.example.com/mqtt"),
    ("BROKER_API_URL", "http://broker:6060"),
    ("BROKER_API_TOKEN", "fedcba9876543210fedcba9876543210"),
    ("BROKER_TOKEN_SECRET", "abcdef0123456789abcdef0123456789"),
    ("SMTP_HOST", "smtp.example.com"),
    ("MAIL_FROM", "App <hello@example.com>"),
];

fn load(change: &[(&str, &str)]) -> Result<Config, String> {
    let find = |name: &str| {
        let from = |list: &[(&str, &str)]| {
            list.iter()
                .find(|(key, _)| *key == name)
                .map(|(_, value)| value.to_string())
        };
        from(change).or_else(|| from(COMPLETE))
    };
    Config::from_lookup(find).map_err(|error| error.to_string())
}

#[test]
fn a_complete_setup_loads() {
    let config = load(&[]).unwrap();
    assert_eq!(config.environment, Environment::Production);
    assert_eq!(config.port, 8080);
    assert_eq!(config.smtp.unwrap().port, 587);
}

#[test]
fn every_missing_setting_is_named_at_once() {
    let error = load(&[("DATABASE_URL", ""), ("REDIS_URL", " "), ("TOKEN_SECRET", "")]).unwrap_err();
    for name in ["DATABASE_URL", "REDIS_URL", "TOKEN_SECRET"] {
        assert!(error.contains(name), "{name} is not in: {error}");
    }
}

#[test]
fn a_short_secret_is_refused_without_repeating_it() {
    let error = load(&[("TOKEN_SECRET", "hunter2")]).unwrap_err();
    assert!(error.contains("TOKEN_SECRET") && error.contains("32"), "{error}");
    assert!(!error.contains("hunter2"));
}

#[test]
fn production_needs_email_and_development_does_not() {
    assert!(load(&[("SMTP_HOST", "")]).unwrap_err().contains("SMTP_HOST"));
    assert!(
        load(&[("SMTP_HOST", ""), ("ENVIRONMENT", "development")])
            .unwrap()
            .smtp
            .is_none()
    );
}

#[test]
fn values_that_make_no_sense_are_refused() {
    for (name, value) in [("PORT", "http"), ("ENVIRONMENT", "live"), ("SMTP_SECURITY", "maybe")] {
        assert!(load(&[(name, value)]).unwrap_err().contains(name));
    }
}

#[test]
fn secrets_are_left_out_of_debug_output() {
    let shown = format!("{:?}", load(&[("SMTP_PASSWORD", "mail-secret")]).unwrap());
    for secret in ["0123456789abcdef", "fedcba98", "mail-secret", "postgres://"] {
        assert!(!shown.contains(secret), "{shown}");
    }
}

#[test]
fn the_broker_needs_its_own_secret_and_sensible_addresses() {
    let same = load(&[("BROKER_TOKEN_SECRET", "0123456789abcdef0123456789abcdef")]).unwrap_err();
    assert!(same.contains("must differ"), "{same}");
    for name in ["BROKER_URL", "BROKER_WEB_URL", "BROKER_API_URL"] {
        assert!(load(&[(name, "broker.example.com")]).unwrap_err().contains(name));
    }
}
