//! The connection to the broker. A message only says that something changed, so all it does is
//! wake the sync.

use std::sync::Arc;
use std::sync::atomic::Ordering;
use std::time::Duration;

use foundation_proto::realtime::{BrokerToken, TokenRequest};
use prost::Message;
use rumqttc::{AsyncClient, Event, EventLoop, MqttOptions, Packet, QoS, SubscribeFilter, TlsConfiguration, Transport};
use url::Url;
use uuid::Uuid;

use crate::engine::{Inner, lock};
use crate::server::tls;
use crate::{Result, SdkError, now_ms};

const LONGEST_PAUSE: Duration = Duration::from_secs(60);
const RENEW_EARLY_MS: i64 = 60_000;

pub(crate) async fn run(inner: Arc<Inner>) {
    let mut active = inner.active.subscribe();
    let mut pause = Duration::from_millis(500);
    loop {
        let _ = active.wait_for(|active| *active).await;
        let result = tokio::select! {
            result = listen(&inner) => result,
            _ = active.wait_for(|active| !*active) => Ok(()),
        };
        let was_online = inner.online.swap(false, Ordering::Relaxed);
        inner.tell_status();
        match result {
            Err(error) if error.key == "signed_out" => return inner.signed_out(),
            Err(_) if !was_online => {
                tokio::time::sleep(pause).await;
                pause = LONGEST_PAUSE.min(pause * 2);
            }
            // Lost after working. Everyone may be coming back at once, so spread out a little.
            Err(_) => {
                pause = Duration::from_millis(500);
                tokio::time::sleep(Duration::from_millis(
                    100 + u64::from(Uuid::new_v7(uuid::Timestamp::now(uuid::NoContext)).as_bytes()[15]) * 4,
                ))
                .await;
            }
            Ok(()) => pause = Duration::from_millis(500),
        }
    }
}

/// Listens until the token is nearly over or its topics may have changed. Both need a new one.
async fn listen(inner: &Inner) -> Result<()> {
    let request = TokenRequest {}.encode_to_vec();
    let token = inner.server.call("realtime/Token", Uuid::now_v7(), request).await?;
    let token = BrokerToken::decode(token.as_slice())?;
    let (client, mut events) = connect(&token)?;
    let topics = token
        .topics
        .iter()
        .map(|topic| SubscribeFilter::new(topic.clone(), QoS::AtLeastOnce));
    client.subscribe_many(topics).await.map_err(|_| SdkError::offline())?;

    let left = u64::try_from(token.expires_at_ms - RENEW_EARLY_MS - now_ms()).unwrap_or(0);
    let renew = tokio::time::sleep(Duration::from_millis(left.max(10_000)));
    tokio::pin!(renew);
    loop {
        let event = tokio::select! {
            event = events.poll() => event,
            () = &mut renew => return Ok(()),
        };
        match event {
            Ok(Event::Incoming(Packet::SubAck(_))) => {
                inner.online.store(true, Ordering::Relaxed);
                // Whatever changed before we were listening.
                let mut needs = lock(&inner.needs);
                needs.workspaces = true;
                needs.every_workspace = true;
                drop(needs);
                inner.tell_status();
                inner.wake.notify_one();
            }
            Ok(Event::Incoming(Packet::Publish(message))) => {
                let mut parts = message.topic.split('/');
                match (parts.next(), parts.next()) {
                    (Some("workspace"), Some(id)) => {
                        lock(&inner.needs).some.insert(id.into());
                        inner.wake.notify_one();
                    }
                    // Workspaces were joined, left or renamed.
                    _ => return Ok(()),
                }
            }
            Ok(_) => {}
            Err(error) => {
                tracing::info!(%error, "live updates stopped");
                return Err(SdkError::offline());
            }
        }
    }
}

fn connect(token: &BrokerToken) -> Result<(AsyncClient, EventLoop)> {
    let wrong = || {
        tracing::error!("the server gave a broker address that can't be used");
        SdkError::new("internal")
    };
    let url = Url::parse(&token.url).map_err(|_| wrong())?;
    let secure = match url.scheme() {
        "mqtts" => true,
        "mqtt" => false,
        _ => return Err(wrong()),
    };
    let port = url.port().unwrap_or(if secure { 8883 } else { 1883 });
    let mut options = MqttOptions::new(&token.client_id, url.host_str().ok_or_else(wrong)?, port);
    options
        .set_credentials("device", &token.token)
        .set_keep_alive(Duration::from_secs(30));
    if secure {
        options.set_transport(Transport::Tls(TlsConfiguration::Rustls(tls())));
    }
    Ok(AsyncClient::new(options, 16))
}
