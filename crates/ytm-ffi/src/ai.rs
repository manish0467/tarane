use std::sync::Arc;

use ytm_core::ai;

use crate::{YtmClient, YtmError, run};

#[derive(Clone, Copy, uniffi::Enum)]
pub enum AiProvider {
    Gemini,
    Groq,
    OpenRouter,
}

impl From<AiProvider> for ai::Provider {
    fn from(provider: AiProvider) -> Self {
        match provider {
            AiProvider::Gemini => Self::Gemini,
            AiProvider::Groq => Self::Groq,
            AiProvider::OpenRouter => Self::OpenRouter,
        }
    }
}

#[derive(uniffi::Enum)]
pub enum AiStatus {
    Ready,
    NoKey,
    InvalidKey,
    Storage,
    Offline,
    Busy,
    Limited { retry_after_seconds: Option<u64> },
    Refused,
    InvalidResponse,
}

impl From<ai::Error> for AiStatus {
    fn from(error: ai::Error) -> Self {
        match error {
            ai::Error::NoKey => Self::NoKey,
            ai::Error::InvalidKey => Self::InvalidKey,
            ai::Error::Storage => Self::Storage,
            ai::Error::Offline => Self::Offline,
            ai::Error::Busy => Self::Busy,
            ai::Error::Limited {
                retry_after_seconds,
            } => Self::Limited {
                retry_after_seconds,
            },
            ai::Error::Refused => Self::Refused,
            ai::Error::InvalidResponse => Self::InvalidResponse,
        }
    }
}

#[uniffi::export]
impl YtmClient {
    pub async fn ai_configured(self: Arc<Self>, provider: AiProvider) -> Result<bool, YtmError> {
        run(async move { Ok(self.ai.configured(provider.into())) }).await
    }

    pub async fn ai_save_key(
        self: Arc<Self>,
        provider: AiProvider,
        key: String,
    ) -> Result<AiStatus, YtmError> {
        run(async move {
            Ok(self
                .ai
                .save_key(provider.into(), &key)
                .await
                .map_or_else(Into::into, |()| AiStatus::Ready))
        })
        .await
    }

    pub async fn ai_remove_key(self: Arc<Self>, provider: AiProvider) -> Result<(), YtmError> {
        run(async move { Ok(self.ai.remove_key(provider.into()).await) }).await
    }

    pub async fn ai_test(self: Arc<Self>, provider: AiProvider) -> Result<AiStatus, YtmError> {
        run(async move {
            Ok(self
                .ai
                .test(provider.into())
                .await
                .map_or_else(Into::into, |()| AiStatus::Ready))
        })
        .await
    }
}
