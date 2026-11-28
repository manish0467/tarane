//! Open download locations in the desktop file manager.

use std::path::Path;
#[cfg(windows)]
use std::path::PathBuf;

use crate::downloads::{self, Shown};
use crate::model::Track;

pub(super) fn open_folder() {
    let dir = crate::downloads::folder();
    let _ = std::fs::create_dir_all(&dir);
    open_dir(&dir);
}

fn open_dir(dir: &Path) {
    // Quoted: unquoted, explorer reads a comma in it as the end of the folder.
    #[cfg(windows)]
    {
        use std::os::windows::process::CommandExt;
        let dir: PathBuf = dir.components().collect();
        let _ = std::process::Command::new("explorer").raw_arg(format!("\"{}\"", dir.display())).spawn();
    }
    #[cfg(target_os = "macos")]
    let _ = std::process::Command::new("open").arg(dir).spawn();
    #[cfg(all(unix, not(target_os = "macos")))]
    let _ = std::process::Command::new("xdg-open").arg(dir).spawn();
}

/// Open the song's folder in Explorer with the file selected.
pub(super) fn show_file(path: &Path) {
    #[cfg(windows)]
    {
        use std::os::windows::process::CommandExt;
        let _ = std::process::Command::new("explorer").raw_arg(format!("/select,\"{}\"", path.display())).spawn();
    }
    // macOS: Finder reveals it.
    #[cfg(target_os = "macos")]
    let _ = std::process::Command::new("open").arg("-R").arg(path).spawn();
    // Linux: the file manager's ShowItems selects it (Nautilus, Dolphin, Nemo, …);
    // without one, just open the folder.
    #[cfg(all(unix, not(target_os = "macos")))]
    {
        // dbus-send splits an array at commas: one in the name is escaped.
        let uri = url::Url::from_file_path(path).map(|u| u.to_string().replace(',', "%2C")).unwrap_or_default();
        let shown = std::process::Command::new("dbus-send")
            .args(["--session", "--print-reply", "--dest=org.freedesktop.FileManager1", "/org/freedesktop/FileManager1", "org.freedesktop.FileManager1.ShowItems"])
            .arg(format!("array:string:{uri}"))
            .arg("string:")
            .output()
            .is_ok_and(|o| o.status.success());
        if !shown && let Some(dir) = path.parent() {
            let _ = std::process::Command::new("xdg-open").arg(dir).spawn();
        }
    }
}

pub(super) fn show_list(id: &str, tracks: &[Track]) {
    let (id, tracks) = (id.to_owned(), tracks.to_vec());
    std::thread::spawn(move || match downloads::list_location(&id, &tracks) {
        Shown::Folder(dir) => open_dir(&dir),
        Shown::File(file) => show_file(&file),
    });
}
