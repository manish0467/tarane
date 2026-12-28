use std::collections::HashMap;
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Arc, Mutex};

use tokio::sync::oneshot;
use ytm_core::platform::SecretStore as _;
use ytm_core::{transfer::SPOTIFY_SECRET, ytm};

use crate::{ChallengeKind, YtmClient, YtmError, require_text, run};

#[derive(Clone, Copy, Debug, Hash, PartialEq, Eq, uniffi::Enum)]
pub enum SignInSite {
    Google,
    Spotify,
}

impl From<SignInSite> for ChallengeKind {
    fn from(site: SignInSite) -> Self {
        match site {
            SignInSite::Google => Self::Google,
            SignInSite::Spotify => Self::Spotify,
        }
    }
}

#[derive(uniffi::Enum)]
pub enum ChallengeOutcome {
    /// Google Cookie header or Spotify's sp_dc value.
    Cookie {
        cookie: String,
    },
    Cancelled,
    Failed,
}

#[derive(Debug, PartialEq, Eq, uniffi::Enum)]
pub enum SignInResult {
    SignedIn,
    Cancelled,
}

#[derive(Debug, uniffi::Record)]
pub struct Account {
    pub name: Option<String>,
    pub photo: Option<String>,
}

#[derive(Debug, uniffi::Record)]
pub struct Channel {
    pub name: String,
    pub handle: Option<String>,
    pub has_channel: bool,
    pub page_id: Option<String>,
}

#[derive(Debug, uniffi::Record)]
pub struct Channels {
    pub list: Vec<Channel>,
    pub current: Option<String>,
    pub epoch: u64,
}

impl From<ytm::Channel> for Channel {
    fn from(channel: ytm::Channel) -> Self {
        Self {
            name: channel.name,
            handle: channel.handle,
            has_channel: channel.has_channel,
            page_id: channel.page_id,
        }
    }
}

static NEXT_CHALLENGE: AtomicU64 = AtomicU64::new(1);

#[derive(Default)]
pub(crate) struct Challenges(Mutex<HashMap<SignInSite, Pending>>);

struct Pending {
    id: u64,
    reply: Option<oneshot::Sender<ChallengeOutcome>>,
}

struct Challenge<'a> {
    client: &'a YtmClient,
    site: SignInSite,
    id: u64,
}

impl Challenge<'_> {
    fn active(&self) -> bool {
        self.client
            .challenges
            .0
            .lock()
            .unwrap()
            .get(&self.site)
            .is_some_and(|pending| pending.id == self.id)
    }
}

impl Drop for Challenge<'_> {
    fn drop(&mut self) {
        let pending = {
            let mut challenges = self.client.challenges.0.lock().unwrap();
            if challenges
                .get(&self.site)
                .is_some_and(|pending| pending.id == self.id)
            {
                challenges.remove(&self.site)
            } else {
                None
            }
        };
        if pending.is_some_and(|pending| pending.reply.is_some()) {
            self.client.web.cancel(self.id);
        }
    }
}

#[uniffi::export]
impl YtmClient {
    /// Starts a browser challenge. The host should enqueue UI work and return promptly.
    pub async fn sign_in(self: Arc<Self>, site: SignInSite) -> Result<SignInResult, YtmError> {
        run(async move {
            let (attempt, reply) = {
                let _change = self.account_changes.write().await;
                let (send, receive) = oneshot::channel();
                let id = NEXT_CHALLENGE.fetch_add(1, Ordering::Relaxed);
                {
                    use std::collections::hash_map::Entry;
                    match self.challenges.0.lock().unwrap().entry(site) {
                        Entry::Vacant(slot) => {
                            slot.insert(Pending {
                                id,
                                reply: Some(send),
                            });
                        }
                        Entry::Occupied(_) => return Err(YtmError::ChallengeFailed),
                    }
                }
                let attempt = Challenge {
                    client: &self,
                    site,
                    id,
                };
                self.web.begin(id, site.into());
                (attempt, receive)
            };
            let cookie = match reply.await {
                Ok(ChallengeOutcome::Cookie { cookie }) => cookie,
                Ok(ChallengeOutcome::Failed) => return Err(YtmError::ChallengeFailed),
                Ok(ChallengeOutcome::Cancelled) | Err(_) => return Ok(SignInResult::Cancelled),
            };
            let cookie = cookie.trim();
            if cookie.is_empty() || reqwest::header::HeaderValue::from_str(cookie).is_err() {
                return Err(YtmError::ChallengeFailed);
            }

            let session = match site {
                SignInSite::Google => {
                    Some(self.finish(self.api.session_from_cookie(cookie).await)?)
                }
                SignInSite::Spotify if !cookie.contains([';', '\r', '\n']) => None,
                SignInSite::Spotify => return Err(YtmError::ChallengeFailed),
            };

            let _change = self.account_changes.write().await;
            if !attempt.active() {
                return Ok(SignInResult::Cancelled);
            }
            if let Some(session) = session {
                if !self.api.sign_in_persisted(session) {
                    return Err(YtmError::Storage);
                }
                self.warm_signed_in();
            } else {
                self.secrets
                    .set(SPOTIFY_SECRET, cookie.as_bytes())
                    .map_err(|_| YtmError::Storage)?;
                self.clear_spotify_client().await;
            }
            Ok(SignInResult::SignedIn)
        })
        .await
    }

    /// Accepts at most one browser result and never applies it after sign-out.
    pub async fn complete_challenge(
        self: Arc<Self>,
        request_id: u64,
        outcome: ChallengeOutcome,
    ) -> Result<(), YtmError> {
        run(async move {
            let reply = self
                .challenges
                .0
                .lock()
                .unwrap()
                .values_mut()
                .find(|pending| pending.id == request_id)
                .and_then(|pending| pending.reply.take())
                .ok_or(YtmError::InvalidArgument)?;
            reply.send(outcome).map_err(|_| YtmError::InvalidArgument)
        })
        .await
    }

    pub async fn sign_out(self: Arc<Self>, site: SignInSite) -> Result<(), YtmError> {
        run(async move {
            let _change = self.account_changes.write().await;
            let pending = self.challenges.0.lock().unwrap().remove(&site);
            if let Some(pending) = pending
                && pending.reply.is_some()
            {
                self.web.cancel(pending.id);
            }
            match site {
                SignInSite::Google => self.api.sign_out(),
                SignInSite::Spotify => {
                    self.secrets.delete(SPOTIFY_SECRET);
                    self.clear_spotify_client().await;
                }
            }
            self.web.forget_sign_in(site);
            Ok(())
        })
        .await
    }

    /// Absence is the signed-out state. Transport and service failures still throw.
    pub async fn account(self: Arc<Self>) -> Result<Option<Account>, YtmError> {
        run(async move {
            let _account = self.account_changes.read().await;
            if self.is_spotify() {
                let has_cookie = self
                    .secrets
                    .get(SPOTIFY_SECRET)
                    .is_some_and(|b| !b.is_empty());
                if !has_cookie {
                    return Ok(None);
                }
                let sp = self.spotify_client(true).await?;
                let (name, photo) = sp.profile_info().await?;
                return Ok(Some(Account { name: Some(name), photo }));
            }
            if !self.auth() {
                return Ok(None);
            }
            let (name, photo) = self.finish(ytm::account(&self.api).await)?;
            Ok(Some(Account { name, photo }))
        })
        .await
    }

    /// The signed-in Google account's email address, when YouTube shows it.
    pub async fn account_email(self: Arc<Self>) -> Result<Option<String>, YtmError> {
        run(async move {
            let _account = self.account_changes.read().await;
            if self.is_spotify() {
                return Ok(None);
            }
            self.require_account()?;
            self.finish(ytm::account_email(&self.api).await)
        })
        .await
    }

    pub async fn channels(self: Arc<Self>) -> Result<Channels, YtmError> {
        run(async move {
            let _account = self.account_changes.read().await;
            if self.is_spotify() {
                return Ok(Channels {
                    list: Vec::new(),
                    current: None,
                    epoch: self.api.epoch(),
                });
            }
            self.require_account()?;
            let list = self.finish(ytm::channels(&self.api).await)?;
            Ok(Channels {
                list: crate::convert(list),
                current: self
                    .api
                    .account()
                    .and_then(|account| account.channel().map(str::to_owned)),
                epoch: self.api.epoch(),
            })
        })
        .await
    }

    pub async fn switch_channel(
        self: Arc<Self>,
        page_id: Option<String>,
        expected_epoch: u64,
    ) -> Result<u64, YtmError> {
        run(async move {
            if let Some(id) = &page_id {
                require_text(id)?;
            }
            let _change = self.account_changes.write().await;
            self.require_epoch(expected_epoch)?;
            self.require_account()?;
            let epoch = self
                .api
                .switch_channel(page_id, expected_epoch)
                .map_err(|_| YtmError::Storage)?;
            self.warm_signed_in();
            Ok(epoch)
        })
        .await
    }
}

impl YtmClient {
    pub(crate) fn require_account(&self) -> Result<(), YtmError> {
        if self.auth() {
            Ok(())
        } else {
            Err(YtmError::SignInRequired)
        }
    }

    pub(crate) fn require_epoch(&self, expected: u64) -> Result<(), YtmError> {
        if self.api.epoch() == expected {
            Ok(())
        } else {
            Err(YtmError::AccountChanged)
        }
    }
}
