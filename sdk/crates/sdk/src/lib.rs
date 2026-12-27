//! The SDK as Kotlin sees it: one function to call, and one listener for changes.

use std::collections::HashMap;
use std::sync::Arc;

use foundation_client_notes::Notes;
use foundation_engine::{Engine, Feature, Listener, Options, SdkError};
use tokio::runtime::{Builder, Runtime};

uniffi::setup_scaffolding!();

/// Every feature the device has. The others go to the server.
pub fn features() -> Vec<Box<dyn Feature>> {
    vec![Box::new(Notes)]
}

/// Where the platform keeps secrets, such as the Keychain. It may take a moment, but not long.
#[uniffi::export(callback_interface)]
pub trait SecretStore: Send + Sync {
    fn read(&self, key: String) -> Option<String>;
    fn write(&self, key: String, value: String);
    fn remove(&self, key: String);
}

/// Gets an encoded `foundation.sync.v1.Event`, on one of the SDK's threads.
#[uniffi::export(callback_interface)]
pub trait EventListener: Send + Sync {
    fn on_event(&self, event: Vec<u8>);
}

#[derive(Debug, thiserror::Error, uniffi::Error)]
pub enum SdkFailure {
    #[error("{key}")]
    Refused {
        key: String,
        details: HashMap<String, String>,
    },
}

impl From<SdkError> for SdkFailure {
    fn from(error: SdkError) -> Self {
        Self::Refused {
            key: error.key,
            details: error.details,
        }
    }
}

struct Secrets(Box<dyn SecretStore>);

impl foundation_engine::SecretStore for Secrets {
    fn read(&self, key: &str) -> Option<String> {
        self.0.read(key.into())
    }

    fn write(&self, key: &str, value: &str) {
        self.0.write(key.into(), value.into());
    }

    fn delete(&self, key: &str) {
        self.0.remove(key.into());
    }
}

struct Events(Box<dyn EventListener>);

impl Listener for Events {
    fn on_event(&self, event: foundation_proto::sync::Event) {
        self.0.on_event(prost::Message::encode_to_vec(&event));
    }
}

#[derive(uniffi::Object)]
pub struct Sdk {
    engine: Arc<Engine>,
    runtime: Option<Runtime>,
}

#[uniffi::export]
impl Sdk {
    #[uniffi::constructor]
    pub fn new(
        server_url: String,
        data_folder: String,
        secrets: Box<dyn SecretStore>,
        listener: Box<dyn EventListener>,
    ) -> Result<Arc<Self>, SdkFailure> {
        let failed = |_| SdkFailure::from(SdkError::new("internal"));
        let runtime = Builder::new_multi_thread()
            .worker_threads(2)
            .enable_all()
            .build()
            .map_err(failed)?;
        let engine = {
            let _inside = runtime.enter();
            let options = Options {
                server_url,
                data_folder: data_folder.into(),
            };
            Engine::start(
                options,
                features(),
                Box::new(Secrets(secrets)),
                Box::new(Events(listener)),
            )?
        };
        Ok(Arc::new(Self {
            engine: Arc::new(engine),
            runtime: Some(runtime),
        }))
    }

    /// Runs `feature/method` with an encoded request, and gives the encoded answer.
    pub async fn call(&self, feature: String, method: String, payload: Vec<u8>) -> Result<Vec<u8>, SdkFailure> {
        let Some(runtime) = &self.runtime else {
            return Err(SdkError::new("internal").into());
        };
        let engine = self.engine.clone();
        let work = runtime.spawn(async move { engine.call(&feature, &method, payload).await });
        Ok(work.await.map_err(|_| SdkError::new("internal"))??)
    }

    /// Tell it when the app goes to the background and comes back.
    pub fn set_active(&self, active: bool) {
        self.engine.set_active(active);
    }
}

impl Drop for Sdk {
    fn drop(&mut self) {
        // Doesn't wait, since this can run on the app's main thread.
        if let Some(runtime) = self.runtime.take() {
            runtime.shutdown_background();
        }
    }
}
