use crate::{sync, Store};
use rusqlite::Connection;
use serde::Serialize;
use std::path::{Path, PathBuf};
use std::time::{SystemTime, UNIX_EPOCH};
use tauri::Manager;

const MAX_BACKUPS: usize = 3;
const AUTO_INTERVAL_SECS: u64 = 24 * 60 * 60;

#[derive(Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct BackupEntry {
    pub filename: String,
    pub created_at: u64,
    pub size_bytes: u64,
    pub playlist_count: usize,
    pub liked_count: usize,
}

fn backup_dir(app_data: &Path) -> PathBuf {
    app_data.join("backups")
}

fn now_unix() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_secs())
        .unwrap_or(0)
}

fn parse_backup_ts(name: &str) -> Option<u64> {
    name.strip_prefix("sela-backup-")?
        .strip_suffix(".json")?
        .parse()
        .ok()
}

fn prune_old_backups(dir: &Path) {
    let Ok(entries) = std::fs::read_dir(dir) else {
        return;
    };
    let mut files: Vec<(u64, PathBuf)> = entries
        .filter_map(Result::ok)
        .filter_map(|e| {
            let name = e.file_name().to_str()?.to_string();
            let ts = parse_backup_ts(&name)?;
            Some((ts, e.path()))
        })
        .collect();
    files.sort_by(|a, b| b.0.cmp(&a.0));
    for (_, old_path) in files.into_iter().skip(MAX_BACKUPS) {
        let _ = std::fs::remove_file(old_path);
    }
}

pub fn create_snapshot(db: &Connection, app_data: &Path) -> Result<BackupEntry, String> {
    let payload = sync::build_payload(db)?;
    let playlist_count = payload.playlists.len();
    let liked_count = payload.feedback.iter().filter(|f| f.signal == 1).count();
    let json = serde_json::to_string_pretty(&payload).map_err(|e| e.to_string())?;

    let dir = backup_dir(app_data);
    std::fs::create_dir_all(&dir).map_err(|e| e.to_string())?;
    let ts = now_unix();
    let filename = format!("sela-backup-{ts}.json");
    let path = dir.join(&filename);
    std::fs::write(&path, json.as_bytes()).map_err(|e| e.to_string())?;
    prune_old_backups(&dir);

    Ok(BackupEntry {
        filename,
        created_at: ts,
        size_bytes: json.len() as u64,
        playlist_count,
        liked_count,
    })
}

pub fn maybe_auto_backup(db: &Connection, app_data: &Path) {
    let Ok(payload) = sync::build_payload(db) else {
        return;
    };
    if payload.playlists.is_empty() && payload.feedback.is_empty() {
        return;
    }
    let dir = backup_dir(app_data);
    let now = now_unix();
    let latest_ts = std::fs::read_dir(&dir)
        .ok()
        .into_iter()
        .flatten()
        .filter_map(Result::ok)
        .filter_map(|e| parse_backup_ts(e.file_name().to_str()?))
        .max()
        .unwrap_or(0);
    if now.saturating_sub(latest_ts) >= AUTO_INTERVAL_SECS {
        let _ = create_snapshot(db, app_data);
    }
}

pub fn list_snapshots(app_data: &Path) -> Result<Vec<BackupEntry>, String> {
    let dir = backup_dir(app_data);
    if !dir.is_dir() {
        return Ok(Vec::new());
    }
    let mut rows = Vec::new();
    for entry in std::fs::read_dir(&dir)
        .map_err(|e| e.to_string())?
        .filter_map(Result::ok)
    {
        let Some(name) = entry.file_name().to_str().map(str::to_string) else {
            continue;
        };
        let Some(created_at) = parse_backup_ts(&name) else {
            continue;
        };
        let path = entry.path();
        let size_bytes = entry.metadata().map(|m| m.len()).unwrap_or(0);
        let (playlist_count, liked_count) = std::fs::read_to_string(&path)
            .ok()
            .and_then(|raw| serde_json::from_str::<sync::SyncPayload>(&raw).ok())
            .map(|p| {
                (
                    p.playlists.len(),
                    p.feedback.iter().filter(|f| f.signal == 1).count(),
                )
            })
            .unwrap_or((0, 0));
        rows.push(BackupEntry {
            filename: name,
            created_at,
            size_bytes,
            playlist_count,
            liked_count,
        });
    }
    rows.sort_by(|a, b| b.created_at.cmp(&a.created_at));
    Ok(rows)
}

#[tauri::command]
pub fn list_auto_backups(app: tauri::AppHandle) -> Result<Vec<BackupEntry>, String> {
    let dir = app.path().app_data_dir().map_err(|e| e.to_string())?;
    list_snapshots(&dir)
}

#[tauri::command]
pub fn create_backup_now(
    app: tauri::AppHandle,
    store: tauri::State<Store>,
) -> Result<BackupEntry, String> {
    let dir = app.path().app_data_dir().map_err(|e| e.to_string())?;
    let db = store.0.lock().map_err(|e| e.to_string())?;
    create_snapshot(&db, &dir)
}

pub(crate) fn restore_auto_backup_core(
    filename: String,
    app_data: &Path,
    store: &Store,
) -> Result<sync::SyncImportSummary, String> {
    if parse_backup_ts(&filename).is_none() || filename.contains(['/', '\\']) {
        return Err("Nama berkas cadangan tidak valid.".into());
    }
    let path = backup_dir(app_data).join(&filename);
    let raw = std::fs::read_to_string(&path)
        .map_err(|_| "Berkas cadangan tidak ditemukan.".to_string())?;
    let payload: sync::SyncPayload =
        serde_json::from_str(&raw).map_err(|_| "Format cadangan rusak.".to_string())?;
    let mut db = store.0.lock().map_err(|e| e.to_string())?;
    sync::merge_payload(&mut db, payload)
}

#[tauri::command]
pub fn restore_auto_backup(
    filename: String,
    app: tauri::AppHandle,
    store: tauri::State<Store>,
) -> Result<sync::SyncImportSummary, String> {
    let app_data = app.path().app_data_dir().map_err(|e| e.to_string())?;
    restore_auto_backup_core(filename, &app_data, store.inner())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn creates_prunes_and_lists_auto_backups() {
        let dir = std::env::temp_dir().join(format!("sela-backup-test-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        let db = Connection::open_in_memory().unwrap();
        db.execute_batch("PRAGMA foreign_keys=ON; CREATE TABLE playlists(id INTEGER PRIMARY KEY, name TEXT NOT NULL);").unwrap();
        crate::library::initialize(&db).unwrap();
        crate::preferences::initialize(&db).unwrap();
        crate::discovery::initialize(&db).unwrap();
        db.execute("INSERT INTO playlists(name) VALUES('My Mix')", []).unwrap();

        let created = create_snapshot(&db, &dir).unwrap();
        assert_eq!(created.playlist_count, 1);
        let list = list_snapshots(&dir).unwrap();
        assert_eq!(list.len(), 1);
        let _ = std::fs::remove_dir_all(&dir);
    }
}
