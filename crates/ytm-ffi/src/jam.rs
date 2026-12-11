use crate::{RUNTIME, Track, YtmClient, YtmError};
use std::{
    collections::HashMap,
    sync::{Arc, Mutex},
    time::Instant,
};
use ytm_core::jam::{self, Cmd, Event, Jam, RoomState, Tick};

#[derive(uniffi::Record)]
pub struct JamMember {
    pub id: String,
    pub name: String,
}

/// A song's votes in a room, from those in it now.
#[derive(uniffi::Record)]
pub struct JamVotes {
    pub video_id: String,
    pub up: u32,
    pub down: u32,
}

#[derive(uniffi::Record)]
pub struct JamPlayback {
    pub video_id: String,
    pub position_ms: u64,
    pub playing: bool,
}

impl JamPlayback {
    fn received(t: Tick, at: Instant) -> Self {
        Self {
            position_ms: t.position_at(at).as_millis() as u64,
            video_id: t.vid,
            playing: t.playing,
        }
    }
}

#[derive(uniffi::Record)]
pub struct JamQueue {
    pub tracks: Vec<Track>,
    pub index: u32,
    pub by: HashMap<String, String>,
    pub owner: HashMap<String, String>,
}

#[derive(uniffi::Enum)]
pub enum JamAction {
    Add { track: Track },
    Next { track: Track },
    Toggle,
    Skip,
    Previous,
    Seek { ms: u64 },
    Jump { index: u32 },
}
impl From<Cmd> for JamAction {
    fn from(c: Cmd) -> Self {
        match c {
            Cmd::Add { track } => Self::Add {
                track: track.into(),
            },
            Cmd::Next { track } => Self::Next {
                track: track.into(),
            },
            Cmd::Toggle => Self::Toggle,
            Cmd::Skip => Self::Skip,
            Cmd::Prev => Self::Previous,
            Cmd::Seek { pos } => Self::Seek { ms: pos },
            Cmd::Jump { index } => Self::Jump {
                index: index as u32,
            },
        }
    }
}
impl From<JamAction> for Cmd {
    fn from(c: JamAction) -> Self {
        match c {
            JamAction::Add { track } => Self::Add {
                track: track.into(),
            },
            JamAction::Next { track } => Self::Next {
                track: track.into(),
            },
            JamAction::Toggle => Self::Toggle,
            JamAction::Skip => Self::Skip,
            JamAction::Previous => Self::Prev,
            JamAction::Seek { ms } => Self::Seek { pos: ms },
            JamAction::Jump { index } => Self::Jump {
                index: index as usize,
            },
        }
    }
}

#[derive(uniffi::Enum)]
pub enum JamUpdate {
    Welcome {
        you: String,
        host: String,
        control: bool,
        queue: bool,
        members: Vec<JamMember>,
        /// Whether the relay passes on reactions and votes (an older one refuses them).
        reactions: bool,
        /// Whether it passes on chat and voice notes.
        chat: bool,
        /// Whether it passes on who's on a phone call.
        calls: bool,
        votes: Vec<JamVotes>,
    },
    /// Someone else reacted; `emoji` is one of [`jam_reactions`].
    Reaction {
        from: String,
        name: String,
        emoji: String,
    },
    Votes {
        votes: JamVotes,
    },
    /// Someone else's chat message.
    Chat {
        from: String,
        name: String,
        text: String,
    },
    /// Someone else's voice note: AAC audio in an MP4 file, and how long it is.
    Voice {
        from: String,
        name: String,
        audio: Vec<u8>,
        duration_ms: u64,
    },
    /// Someone else's phone got a call (`on`), or the call ended.
    Call {
        from: String,
        name: String,
        on: bool,
    },
    Members {
        host: String,
        members: Vec<JamMember>,
    },
    Permissions {
        control: bool,
        queue: bool,
    },
    State {
        queue: JamQueue,
        playback: JamPlayback,
    },
    Tick {
        playback: JamPlayback,
    },
    Request {
        from: String,
        name: String,
        action: JamAction,
    },
    Notice {
        message: String,
    },
    Closed {
        message: String,
    },
    Reconnecting,
}
impl From<Event> for JamUpdate {
    fn from(e: Event) -> Self {
        let members = |m: Vec<jam::Member>| {
            m.into_iter()
                .map(|m| JamMember {
                    id: m.id,
                    name: m.name,
                })
                .collect()
        };
        match e {
            Event::Welcome {
                you,
                host,
                control,
                queue,
                members: m,
                features,
                votes,
            } => Self::Welcome {
                you,
                host,
                control,
                queue,
                members: members(m),
                reactions: ["react", "vote"].iter().all(|f| features.iter().any(|x| x == f)),
                chat: ["chat", "voice"].iter().all(|f| features.iter().any(|x| x == f)),
                calls: features.iter().any(|x| x == "call"),
                votes: votes
                    .into_iter()
                    .map(|(video_id, (up, down))| JamVotes { video_id, up, down })
                    .collect(),
            },
            Event::Reaction { from, name, emoji } => Self::Reaction { from, name, emoji },
            Event::Chat { from, name, text } => Self::Chat { from, name, text },
            Event::Voice { from, name, audio, ms } => Self::Voice { from, name, audio, duration_ms: ms },
            Event::Call { from, name, on } => Self::Call { from, name, on },
            Event::Votes { vid, up, down } => Self::Votes {
                votes: JamVotes {
                    video_id: vid,
                    up,
                    down,
                },
            },
            Event::Members { host, members: m } => Self::Members {
                host,
                members: members(m),
            },
            Event::Control { on, queue } => Self::Permissions { control: on, queue },
            Event::State(s, at) => Self::State {
                queue: JamQueue {
                    tracks: s.queue.into_iter().map(Into::into).collect(),
                    index: s.index as u32,
                    by: s.by,
                    owner: s.owner,
                },
                playback: JamPlayback::received(
                    Tick {
                        vid: s.vid,
                        pos: s.pos,
                        playing: s.playing,
                    },
                    at,
                ),
            },
            Event::Tick(t, at) => Self::Tick {
                playback: JamPlayback::received(t, at),
            },
            Event::Req { from, name, cmd } => Self::Request {
                from,
                name,
                action: cmd.into(),
            },
            Event::Closed(message) => Self::Closed { message },
            Event::Notice(message) => Self::Notice { message },
            Event::Reconnecting => Self::Reconnecting,
        }
    }
}
#[uniffi::export(callback_interface)]
pub trait JamEvents: Send + Sync {
    fn update(&self, event: JamUpdate);
}

#[derive(uniffi::Object)]
pub struct JamRoom {
    conn: Jam,
    // Dropping the foreign handle also releases the sleeping event pump.
    pump: Mutex<Option<crate::AbortOnDrop>>,
}
/// The reactions a room passes on, in the order to offer them.
#[uniffi::export]
pub fn jam_reactions() -> Vec<String> {
    jam::REACTIONS.iter().map(|e| e.to_string()).collect()
}
#[uniffi::export]
pub fn jam_code(input: String) -> Option<String> {
    jam::normalize_code(&input).or_else(|| ytm_core::link::jam_code(&input))
}
#[uniffi::export]
impl YtmClient {
    pub fn host_jam(
        &self,
        name: String,
        events: Box<dyn JamEvents>,
    ) -> Result<Arc<JamRoom>, YtmError> {
        self.start_jam(jam::new_code(), true, name, events)
    }
    pub fn join_jam(
        &self,
        input: String,
        name: String,
        events: Box<dyn JamEvents>,
    ) -> Result<Arc<JamRoom>, YtmError> {
        self.start_jam(
            jam_code(input).ok_or(YtmError::InvalidArgument)?,
            false,
            name,
            events,
        )
    }
}
impl YtmClient {
    fn start_jam(
        &self,
        code: String,
        host: bool,
        name: String,
        events: Box<dyn JamEvents>,
    ) -> Result<Arc<JamRoom>, YtmError> {
        let runtime = RUNTIME.as_ref().map_err(|_| YtmError::Internal)?;
        let notify = Arc::new(tokio::sync::Notify::new());
        let wake = notify.clone();
        let conn = Jam::start(
            runtime.handle(),
            Arc::new(move || wake.notify_one()),
            self.proxy.clone(),
            code,
            host,
            name,
        );
        let room = Arc::new(JamRoom {
            conn,
            pump: Mutex::default(),
        });
        let weak = Arc::downgrade(&room);
        let task = runtime.spawn(async move {
            loop {
                notify.notified().await;
                let Some(room) = weak.upgrade() else { break };
                while let Some(event) = room.conn.try_recv() {
                    let closed = matches!(event, Event::Closed(_));
                    events.update(event.into());
                    if closed {
                        return;
                    }
                }
            }
        });
        *room.pump.lock().unwrap() = Some(crate::AbortOnDrop(task.abort_handle()));
        Ok(room)
    }
}
#[uniffi::export]
impl JamRoom {
    pub fn code(&self) -> String {
        self.conn.code.clone()
    }
    pub fn share_link(&self) -> String {
        jam::share_link(&self.conn.code)
    }
    pub fn leave(&self, end_room: bool) {
        self.pump.lock().unwrap().take();
        if end_room {
            self.conn.end()
        }
        self.conn.leave()
    }
    pub fn permissions(&self, control: bool, queue: bool) {
        self.conn.set_control(control, queue)
    }
    pub fn request(&self, action: JamAction) {
        self.conn.request(action.into())
    }
    /// Only when the welcome said `reactions`.
    pub fn react(&self, emoji: String) {
        self.conn.react(&emoji)
    }
    /// Only when the welcome said `chat`.
    pub fn chat(&self, text: String) {
        self.conn.chat(&text)
    }
    /// A voice note (AAC in MP4, up to 150 KB and 30 s). Only when the welcome said `chat`.
    pub fn voice(&self, audio: Vec<u8>, duration_ms: u64) {
        self.conn.voice(&audio, duration_ms)
    }
    /// This phone is on a call, or no longer. Only when the welcome said `calls`.
    pub fn call(&self, on: bool) {
        self.conn.call(on)
    }
    /// 1 up, -1 down, 0 takes it back. Only when the welcome said `reactions`.
    pub fn vote(&self, video_id: String, value: i8) {
        self.conn.vote(&video_id, value)
    }
    pub fn send_state(&self, queue: JamQueue, playback: JamPlayback) {
        self.conn.send_state(&RoomState {
            queue: queue.tracks.into_iter().map(Into::into).collect(),
            index: queue.index as usize,
            by: queue.by,
            owner: queue.owner,
            vid: playback.video_id,
            pos: playback.position_ms,
            playing: playback.playing,
        })
    }
    pub fn send_tick(&self, playback: JamPlayback) {
        self.conn.send_tick(&Tick {
            vid: playback.video_id,
            pos: playback.position_ms,
            playing: playback.playing,
        })
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;
    #[test]
    fn room_actions_use_the_desktop_connection() {
        let (conn, mut messages) = Jam::test_connection();
        let room = JamRoom {
            conn,
            pump: Mutex::default(),
        };
        assert_eq!(jam_code(room.share_link()), Some(room.code()));
        assert_eq!(jam_code("INVALID".into()), None);
        room.permissions(true, false);
        room.request(JamAction::Seek { ms: 920 });
        room.react("🔥".into());
        room.react("nope".into());
        room.vote("dQw4w9WgXcQ".into(), -1);
        room.chat("  hello  ".into());
        room.voice(vec![0, 1, 2, 255], 1200);
        room.voice(vec![0], 40_000);
        room.call(true);
        room.leave(true);
        assert_eq!(
            messages(),
            vec![
                json!({"t":"control","on":true,"queue":false}),
                json!({"t":"req","cmd":{"k":"seek","pos":920}}),
                json!({"t":"react","e":"🔥"}),
                json!({"t":"vote","vid":"dQw4w9WgXcQ","v":-1}),
                json!({"t":"chat","text":"hello"}),
                json!({"t":"voice","data":"AAEC/w==","ms":1200}),
                json!({"t":"call","on":true}),
                json!({"t":"end"}),
                json!({"t":"bye"})
            ]
        );
    }
    #[test]
    fn received_position_accounts_for_relay_age_only_while_playing() {
        let at = Instant::now() - std::time::Duration::from_secs(2);
        for playing in [true, false] {
            let JamUpdate::Tick { playback } = Event::Tick(
                Tick {
                    vid: "v".into(),
                    pos: 100,
                    playing,
                },
                at,
            )
            .into() else {
                unreachable!()
            };
            if playing {
                assert!(playback.position_ms >= 2100)
            } else {
                assert_eq!(playback.position_ms, 100)
            }
        }
    }
}
