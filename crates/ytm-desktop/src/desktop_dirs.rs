//! Desktop paths derived from the current user's platform directories.

use std::path::{Path, PathBuf};

use crate::platform::DataDirs;

pub struct DesktopDirs {
    data: PathBuf,
    downloads: PathBuf,
}

impl DesktopDirs {
    pub fn new() -> Self {
        let music = directories::UserDirs::new()
            .map(|dirs| dirs.audio_dir().map(Path::to_path_buf).unwrap_or_else(|| dirs.home_dir().join("Music")))
            .unwrap_or_else(|| PathBuf::from("."));
        Self { data: data_dir(), downloads: music.join("ytm-rs") }
    }
}

impl DataDirs for DesktopDirs {
    fn data(&self) -> &Path {
        &self.data
    }

    fn cache(&self) -> &Path {
        // The desktop profile already stores its caches beside its data.
        &self.data
    }

    fn downloads(&self) -> &Path {
        &self.downloads
    }
}


pub fn active() -> &'static dyn DataDirs {
    static DIRS: std::sync::LazyLock<DesktopDirs> = std::sync::LazyLock::new(DesktopDirs::new);
    &*DIRS
}

/// The dev profile and portable builds keep all data and caches together.
fn data_dir() -> PathBuf {
    if let Some(d) = std::env::var_os("YTM_DATA_DIR") {
        return d.into();
    }
    if let Some(dir) = crate::update::portable_dir() {
        return dir.join("data");
    }
    directories::ProjectDirs::from("", "", "ytm-rs").expect("no home directory").data_dir().to_path_buf()
}
