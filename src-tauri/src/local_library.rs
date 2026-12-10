use crate::Store;
use rusqlite::{params, Connection};
use serde::Serialize;
use std::path::{Path, PathBuf};

const AUDIO_EXTS: &[&str] = &[
    "flac", "wav", "alac", "aiff", "aif", "mp3", "m4a", "aac", "opus", "ogg", "wma",
];

#[derive(Clone, Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct LocalAudioTrack {
    pub path: String,
    pub title: String,
    pub folder: String,
    pub format: String,
    pub lossless: bool,
    pub size_bytes: u64,
}

#[derive(Clone, Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct LocalLibrarySnapshot {
    pub folders: Vec<String>,
    pub tracks: Vec<LocalAudioTrack>,
    pub total_bytes: u64,
}

pub fn initialize(db: &Connection) -> rusqlite::Result<()> {
    db.execute_batch(
        "CREATE TABLE IF NOT EXISTS local_folders(
            path TEXT PRIMARY KEY,
            added_at INTEGER NOT NULL DEFAULT(unixepoch())
        );",
    )
}

fn is_lossless_ext(ext: &str) -> bool {
    matches!(ext, "flac" | "wav" | "alac" | "aiff" | "aif")
}

fn scan_dir(root: &Path, depth: u8, out: &mut Vec<LocalAudioTrack>, limit: usize) {
    if depth > 5 || out.len() >= limit {
        return;
    }
    let Ok(entries) = std::fs::read_dir(root) else {
        return;
    };
    let mut dirs = Vec::new();
    for entry in entries.filter_map(Result::ok) {
        if out.len() >= limit {
            break;
        }
        let path = entry.path();
        if path.is_dir() {
            dirs.push(path);
        } else if path.is_file() {
            let Some(ext) = path
                .extension()
                .and_then(|e| e.to_str())
                .map(|e| e.to_ascii_lowercase())
            else {
                continue;
            };
            if !AUDIO_EXTS.contains(&ext.as_str()) {
                continue;
            }
            let title = path
                .file_stem()
                .and_then(|s| s.to_str())
                .unwrap_or("Audio Lokal")
                .to_string();
            let folder = path
                .parent()
                .and_then(|p| p.file_name())
                .and_then(|n| n.to_str())
                .unwrap_or("Lokal")
                .to_string();
            let size_bytes = entry.metadata().map(|m| m.len()).unwrap_or(0);
            out.push(LocalAudioTrack {
                path: path.to_string_lossy().into_owned(),
                title,
                folder,
                format: ext.to_uppercase(),
                lossless: is_lossless_ext(&ext),
                size_bytes,
            });
        }
    }
    for d in dirs {
        scan_dir(&d, depth + 1, out, limit);
    }
}

fn read_folders(db: &Connection) -> Result<Vec<String>, String> {
    let mut stmt = db
        .prepare("SELECT path FROM local_folders ORDER BY added_at DESC")
        .map_err(|e| e.to_string())?;
    let rows = stmt
        .query_map([], |r| r.get(0))
        .map_err(|e| e.to_string())?
        .collect::<Result<Vec<_>, _>>()
        .map_err(|e| e.to_string())?;
    Ok(rows)
}

fn scan_folders(folders: Vec<String>) -> LocalLibrarySnapshot {
    let mut tracks = Vec::new();
    for folder in &folders {
        let p = PathBuf::from(folder);
        if p.is_dir() {
            scan_dir(&p, 0, &mut tracks, 1500);
        }
    }
    tracks.sort_by(|a, b| a.title.to_lowercase().cmp(&b.title.to_lowercase()));
    let total_bytes = tracks.iter().map(|t| t.size_bytes).sum();
    LocalLibrarySnapshot {
        folders,
        tracks,
        total_bytes,
    }
}

#[cfg(test)]
pub fn list_snapshot(db: &Connection) -> Result<LocalLibrarySnapshot, String> {
    let folders = read_folders(db)?;
    Ok(scan_folders(folders))
}

#[tauri::command]
pub async fn scan_local_library(
    store: tauri::State<'_, Store>,
) -> Result<LocalLibrarySnapshot, String> {
    let folders = {
        let db = store.0.lock().map_err(|e| e.to_string())?;
        read_folders(&db)?
    };
    tauri::async_runtime::spawn_blocking(move || scan_folders(folders))
        .await
        .map_err(|e| e.to_string())
}

#[tauri::command]
pub async fn pick_local_folder(
    store: tauri::State<'_, Store>,
) -> Result<Option<LocalLibrarySnapshot>, String> {
    let Some(folder) = rfd::AsyncFileDialog::new().pick_folder().await else {
        return Ok(None);
    };
    let path = folder
        .path()
        .canonicalize()
        .unwrap_or_else(|_| folder.path().to_path_buf());
    if !path.is_dir() {
        return Err("Folder tidak ditemukan.".into());
    }
    let path_str = path.to_string_lossy().into_owned();
    let folders = {
        let db = store.0.lock().map_err(|e| e.to_string())?;
        db.execute(
            "INSERT OR IGNORE INTO local_folders(path) VALUES(?1)",
            params![path_str],
        )
        .map_err(|e| e.to_string())?;
        read_folders(&db)?
    };
    let snapshot = tauri::async_runtime::spawn_blocking(move || scan_folders(folders))
        .await
        .map_err(|e| e.to_string())?;
    Ok(Some(snapshot))
}

#[tauri::command]
pub async fn remove_local_folder(
    path: String,
    store: tauri::State<'_, Store>,
) -> Result<LocalLibrarySnapshot, String> {
    let folders = {
        let db = store.0.lock().map_err(|e| e.to_string())?;
        db.execute("DELETE FROM local_folders WHERE path=?1", params![path])
            .map_err(|e| e.to_string())?;
        read_folders(&db)?
    };
    tauri::async_runtime::spawn_blocking(move || scan_folders(folders))
        .await
        .map_err(|e| e.to_string())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn scans_local_audio_folder_and_flags_lossless_formats() {
        let dir = std::env::temp_dir().join(format!("sela-local-lib-test-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        std::fs::create_dir_all(&dir).unwrap();
        std::fs::write(dir.join("01-Track.flac"), b"fakeflac").unwrap();
        std::fs::write(dir.join("02-Track.mp3"), b"fakemp3").unwrap();
        std::fs::write(dir.join("notes.txt"), b"ignore").unwrap();

        let db = Connection::open_in_memory().unwrap();
        initialize(&db).unwrap();
        db.execute(
            "INSERT INTO local_folders(path) VALUES(?1)",
            params![dir.to_string_lossy().to_string()],
        )
        .unwrap();
        let snap = list_snapshot(&db).unwrap();
        assert_eq!(snap.tracks.len(), 2);
        assert!(snap.tracks.iter().any(|t| t.format == "FLAC" && t.lossless));
        assert!(snap.tracks.iter().any(|t| t.format == "MP3" && !t.lossless));
        let _ = std::fs::remove_dir_all(&dir);
    }
}
