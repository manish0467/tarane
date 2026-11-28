pub mod shazam;
pub mod signature;

use std::time::Instant;

#[derive(Clone, Debug, PartialEq)]
pub enum Problem {
    /// This system can't record what it plays.
    Unsupported,
    /// macOS: the output is a headset, with a microphone of its own, and only an output
    /// without one can be recorded.
    #[cfg_attr(not(target_os = "macos"), allow(dead_code))]
    HeadsetOutput,
    NoDevice,
    NothingPlaying,
    DeviceChanged,
    Offline,
    NoAnswer,
    /// Shazam asks to wait until then.
    RateLimited(Instant),
}
