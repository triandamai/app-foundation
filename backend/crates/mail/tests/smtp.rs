//! Against the test mailbox from `infra/compose.yml`.

use foundation_core::config::{Smtp, SmtpSecurity};
use foundation_mail::{Email, Mailer, SmtpMailer};

fn smtp(port: u16) -> Smtp {
    Smtp {
        host: "127.0.0.1".into(),
        port,
        security: SmtpSecurity::None,
        username: None,
        password: None,
        from: "App <hello@example.com>".into(),
    }
}

fn email() -> Email {
    Email {
        to: "ayu@example.com".into(),
        subject: "Kode Anda 123456".into(),
        text: "Halo — é".into(),
    }
}

#[tokio::test]
async fn an_email_is_delivered() {
    SmtpMailer::new(&smtp(1026)).unwrap().send(email()).await.unwrap();
}

#[tokio::test]
async fn a_server_that_is_down_is_an_error() {
    assert!(SmtpMailer::new(&smtp(1)).unwrap().send(email()).await.is_err());
}

#[test]
fn a_sender_that_is_not_an_address_stops_the_start() {
    assert!(
        SmtpMailer::new(&Smtp {
            from: "App".into(),
            ..smtp(1026)
        })
        .is_err()
    );
}
