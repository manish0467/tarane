//! User-configured AI providers. Provider responses and credentials stay out of logs.
use std::{sync::Arc, time::Duration};

use reqwest::{RequestBuilder, Response};
use serde_json::{Value, json};

use crate::platform::SecretStore;
pub mod about;
pub mod dj;
pub mod help;
pub mod jam;
pub mod lyrics;
pub mod mix;
pub mod playlist;
pub mod replay;
pub mod search;
pub mod sing;
pub mod steer;
pub mod whisper;

/// Whether a proposed title and artist name the same song as a YouTube Music result. Words
/// are compared the way lyric search compares them, so punctuation and case don't matter.
pub(crate) fn same_song(title: &str, artist: &str, track: &crate::model::Track) -> bool {
    let artist = crate::lyric_search::words(artist);
    !artist.is_empty()
        && crate::lyric_search::words(title) == crate::lyric_search::words(&track.title)
        && track
            .artists
            .iter()
            .any(|candidate| crate::lyric_search::words(&candidate.name) == artist)
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Provider {
    Gemini,
    Groq,
    OpenRouter,
}

impl Provider {
    const ORDER: [Self; 3] = [Self::Gemini, Self::Groq, Self::OpenRouter];

    fn secret(self) -> &'static str {
        match self {
            Self::Gemini => "ai.gemini",
            Self::Groq => "ai.groq",
            Self::OpenRouter => "ai.openrouter",
        }
    }

    fn base(self) -> &'static str {
        match self {
            Self::Gemini => "https://generativelanguage.googleapis.com/v1beta",
            Self::Groq => "https://api.groq.com/openai/v1",
            Self::OpenRouter => "https://openrouter.ai/api/v1",
        }
    }

    fn authorize(self, request: RequestBuilder, key: &str) -> RequestBuilder {
        match self {
            Self::Gemini => request.header("x-goog-api-key", key),
            _ => request.bearer_auth(key),
        }
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Error {
    NoKey,
    InvalidKey,
    Storage,
    Offline,
    Busy,
    Limited { retry_after_seconds: Option<u64> },
    Refused,
    InvalidResponse,
    NoModel,
    Http { status: u16 },
}

pub struct Client {
    http: reqwest::Client,
    secrets: Arc<dyn SecretStore>,
    models: tokio::sync::Mutex<Vec<(Provider, String)>>,
}

impl Client {
    pub fn new(
        builder: reqwest::ClientBuilder,
        secrets: Arc<dyn SecretStore>,
    ) -> Result<Self, reqwest::Error> {
        let http = builder
            .redirect(reqwest::redirect::Policy::none())
            .timeout(Duration::from_secs(9))
            .build()?;
        Ok(Self {
            http,
            secrets,
            models: Default::default(),
        })
    }

    pub fn configured(&self, provider: Provider) -> bool {
        self.secrets.get(provider.secret()).is_some()
    }

    pub async fn save_key(&self, provider: Provider, key: &str) -> Result<(), Error> {
        let key = key.trim();
        if key.is_empty() || key.len() > 512 || !key.bytes().all(|byte| byte.is_ascii_graphic()) {
            return Err(Error::InvalidKey);
        }
        let mut models = self.models.lock().await;
        self.secrets
            .set(provider.secret(), key.as_bytes())
            .map_err(|_| Error::Storage)?;
        models.retain(|(stored, _)| *stored != provider);
        Ok(())
    }

    pub async fn remove_key(&self, provider: Provider) {
        let mut models = self.models.lock().await;
        self.secrets.delete(provider.secret());
        models.retain(|(stored, _)| *stored != provider);
    }

    fn key(&self, provider: Provider) -> Result<String, Error> {
        String::from_utf8(self.secrets.get(provider.secret()).ok_or(Error::NoKey)?)
            .map_err(|_| Error::InvalidKey)
    }

    pub async fn test(&self, provider: Provider) -> Result<(), Error> {
        self.generate_with(
            provider,
            "Reply with an object with an ok field set to true.",
            json!({"type":"object","properties":{"ok":{"type":"boolean"}},"required":["ok"]}),
        )
        .await
        .map(|_| ())
    }

    pub async fn generate_json(
        &self,
        prompt: &str,
        schema: Value,
    ) -> Result<(Value, Provider), Error> {
        tokio::time::timeout(Duration::from_secs(30), async {
            let mut last = Error::NoKey;
            for provider in Provider::ORDER {
                let result = self.generate_with(provider, prompt, schema.clone()).await;
                match result {
                    Ok(value) => return Ok((value, provider)),
                    Err(Error::NoKey) => (),
                    Err(Error::Refused) => return Err(Error::Refused),
                    Err(error) => last = error,
                }
            }
            Err(last)
        })
        .await
        .unwrap_or(Err(Error::Busy))
    }

    async fn generate_with(
        &self,
        provider: Provider,
        prompt: &str,
        schema: Value,
    ) -> Result<Value, Error> {
        let mut models = self.models.lock().await;
        let key = self.key(provider)?;
        let previous = models
            .iter()
            .find(|(stored, _)| *stored == provider)
            .map(|(_, model)| model.clone());
        let mut last = Error::NoModel;
        if let Some(model) = &previous {
            match self
                .request(provider, &key, model, prompt, schema.clone())
                .await
            {
                Err(error) if try_another_model(error) => last = error,
                result => return result,
            }
            models.retain(|(stored, _)| *stored != provider);
        }
        for model in self
            .discover(provider, &key)
            .await?
            .into_iter()
            .filter(|model| Some(model) != previous.as_ref())
            .take(3)
        {
            match self
                .request(provider, &key, &model, prompt, schema.clone())
                .await
            {
                Ok(value) => {
                    models.push((provider, model));
                    return Ok(value);
                }
                Err(error) if try_another_model(error) => last = error,
                Err(error) => return Err(error),
            }
        }
        Err(last)
    }

    async fn discover(&self, provider: Provider, key: &str) -> Result<Vec<String>, Error> {
        let request = self.http.get(format!("{}/models", provider.base()));
        let request = match provider {
            Provider::Gemini => request.query(&[("pageSize", "1000")]),
            Provider::OpenRouter => request.query(&[("zdr", "true")]),
            Provider::Groq => request,
        };
        let value = response_json(
            provider
                .authorize(request, key)
                .send()
                .await
                .map_err(network_error)?,
        )
        .await?;
        Ok(candidate_models(provider, &value))
    }

    async fn request(
        &self,
        provider: Provider,
        key: &str,
        model: &str,
        prompt: &str,
        schema: Value,
    ) -> Result<Value, Error> {
        let (url, mut body) = match provider {
            Provider::Gemini => (
                format!("{}/{model}:generateContent", provider.base()),
                json!({
                    "contents": [{"parts": [{"text": prompt}]}],
                    "generationConfig": {"responseMimeType": "application/json", "responseJsonSchema": schema, "maxOutputTokens": 8192}
                }),
            ),
            _ => {
                let prompt = format!("{prompt}\nReturn only JSON matching this schema: {schema}");
                let mut body = json!({
                    "model": model, "messages": [{"role":"user","content":prompt}],
                    "response_format": {"type":"json_object"}, "max_completion_tokens": 4096
                });
                if provider == Provider::OpenRouter {
                    body["max_tokens"] = body
                        .as_object_mut()
                        .unwrap()
                        .remove("max_completion_tokens")
                        .unwrap();
                    body["provider"] =
                        json!({"data_collection":"deny","zdr":true,"require_parameters":true});
                }
                (format!("{}/chat/completions", provider.base()), body)
            }
        };
        let send = |body: &Value| {
            provider
                .authorize(self.http.post(&url), key)
                .json(body)
                .send()
        };
        let mut response = send(&body).await.map_err(network_error)?;
        let status = response.status().as_u16();
        if (provider != Provider::Gemini && status == 400)
            || (provider == Provider::OpenRouter && status == 404)
        {
            // The schema is also in the prompt for chat models without JSON mode.
            body.as_object_mut()
                .expect("chat request object")
                .remove("response_format");
            response = send(&body).await.map_err(network_error)?;
        }
        let value = response_json(response).await?;
        if value.pointer("/promptFeedback/blockReason").is_some()
            || value
                .pointer("/candidates/0/finishReason")
                .and_then(Value::as_str)
                == Some("SAFETY")
            || value
                .pointer("/choices/0/finish_reason")
                .and_then(Value::as_str)
                == Some("content_filter")
            || value
                .pointer("/choices/0/message/refusal")
                .is_some_and(|item| !item.is_null())
        {
            return Err(Error::Refused);
        }
        parse_answer(provider, &value)
    }
}

fn parse_answer(provider: Provider, value: &Value) -> Result<Value, Error> {
    let text = match provider {
        Provider::Gemini => value
            .pointer("/candidates/0/content/parts")
            .and_then(Value::as_array)
            .ok_or(Error::InvalidResponse)?
            .iter()
            .filter(|part| part["thought"] != true)
            .filter_map(|part| part["text"].as_str())
            .collect::<String>(),
        _ => value
            .pointer("/choices/0/message/content")
            .and_then(Value::as_str)
            .ok_or(Error::InvalidResponse)?
            .to_owned(),
    };
    let text = text.trim();
    let json = text
        .strip_prefix("```json")
        .and_then(|body| body.strip_suffix("```"))
        .unwrap_or(text);
    serde_json::from_str(json.trim()).map_err(|_| Error::InvalidResponse)
}

fn try_another_model(error: Error) -> bool {
    matches!(
        error,
        Error::InvalidResponse
            | Error::Http {
                status: 400 | 404 | 410
            }
            | Error::Limited {
                retry_after_seconds: None
            }
    )
}

fn candidate_models(provider: Provider, value: &Value) -> Vec<String> {
    let choices: &[&str] = match provider {
        Provider::Gemini => {
            let mut models = value["models"]
                .as_array()
                .into_iter()
                .flatten()
                .filter_map(|entry| {
                    let name = entry["name"].as_str()?;
                    let name_version = name.strip_prefix("models/gemini-")?;
                    let (version, flash) =
                        if let Some(version) = name_version.strip_suffix("-flash") {
                            (version, true)
                        } else {
                            (name_version.strip_suffix("-flash-lite")?, false)
                        };
                    let (major, minor) = version.split_once('.').unwrap_or((version, "0"));
                    let major = major.parse::<u16>().ok()?;
                    let minor = minor.parse::<u16>().ok()?;
                    entry["supportedGenerationMethods"]
                        .as_array()?
                        .iter()
                        .any(|method| method == "generateContent")
                        .then_some(((flash, major, minor), name))
                })
                .collect::<Vec<_>>();
            models.sort_unstable_by(|left, right| right.cmp(left));
            return models
                .into_iter()
                .map(|(_, name)| name.to_owned())
                .collect();
        }
        Provider::Groq => &[
            "openai/gpt-oss-20b",
            "openai/gpt-oss-120b",
            "llama-3.3-70b-versatile",
            "llama-3.1-8b-instant",
        ],
        Provider::OpenRouter => &[
            "openai/gpt-oss-20b",
            "openai/gpt-4.1-mini",
            "google/gemini-2.5-flash-lite",
            "openai/gpt-4o-mini",
        ],
    };
    let Some(models) = value["data"].as_array() else {
        return Vec::new();
    };
    choices
        .iter()
        .filter(|id| {
            models
                .iter()
                .any(|model| model["id"].as_str() == Some(**id))
        })
        .map(|id| (*id).to_owned())
        .collect()
}

fn network_error(error: reqwest::Error) -> Error {
    if error.is_timeout() {
        Error::Busy
    } else {
        Error::Offline
    }
}

async fn response_json(response: Response) -> Result<Value, Error> {
    match response.status().as_u16() {
        200..=299 => response.json().await.map_err(|_| Error::InvalidResponse),
        401 | 403 => Err(Error::InvalidKey),
        429 => Err(Error::Limited {
            retry_after_seconds: response
                .headers()
                .get("retry-after")
                .and_then(|header| header.to_str().ok())
                .and_then(|value| value.parse().ok()),
        }),
        500..=599 => Err(Error::Busy),
        status => Err(Error::Http { status }),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn reads_multipart_answer_after_thought() {
        let response = json!({"candidates":[{"content":{"parts":[{"thought":true,"text":"summary"},
            {"text":"{\"ok\":"},{"text":"true}"}]}}]});
        assert_eq!(
            parse_answer(Provider::Gemini, &response),
            Ok(json!({"ok":true}))
        );
    }

    #[test]
    fn groq_catalog_works_without_legacy_llama_models() {
        let catalog = json!({"data":[{"id":"whisper-large-v3"},{"id":"openai/gpt-oss-120b"},{"id":"openai/gpt-oss-20b"}]});
        assert_eq!(
            candidate_models(Provider::Groq, &catalog),
            ["openai/gpt-oss-20b", "openai/gpt-oss-120b"]
        );
    }

    #[test]
    fn picks_stable_flash_versions_numerically() {
        let model = |name| json!({"name":name,"supportedGenerationMethods":["generateContent"]});
        let catalog = json!({"models":[model("models/gemini-2.9-flash"),model("models/gemini-2.10-flash"),
            model("models/gemini-9.0-flash-preview")]});
        assert_eq!(
            candidate_models(Provider::Gemini, &catalog)
                .first()
                .map(String::as_str),
            Some("models/gemini-2.10-flash")
        );
    }
}
