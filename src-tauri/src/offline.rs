use crate::library::Track;
use rusqlite::{params, Connection, OptionalExtension};
use serde::Serialize;
use std::path::{Path, PathBuf};

#[derive(Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct OfflineTrack {
    pub id: String,
    pub title: String,
    pub channel: Option<String>,
    pub size_bytes: u64,
    pub saved_at: i64,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct OfflineLibrary {
    pub items: Vec<OfflineTrack>,
    pub total_bytes: u64,
}

pub fn initialize(db: &Connection) -> rusqlite::Result<()> {
    db.execute_batch(
        "CREATE TABLE IF NOT EXISTS offline_tracks(
            video_id TEXT PRIMARY KEY,
            title TEXT NOT NULL,
            channel TEXT,
            file_path TEXT NOT NULL,
            size_bytes INTEGER NOT NULL DEFAULT 0,
            saved_at INTEGER NOT NULL DEFAULT(unixepoch())
        );",
    )
}

pub fn valid_id(id: &str) -> bool {
    id.len() == 11
        && id
            .bytes()
            .all(|b| b.is_ascii_alphanumeric() || b == b'_' || b == b'-')
}

pub fn local_path(db: &Connection, video_id: &str) -> Option<PathBuf> {
    if !valid_id(video_id) {
        return None;
    }
    let path: Option<String> = db
        .query_row(
            "SELECT file_path FROM offline_tracks WHERE video_id=?1",
            [video_id],
            |r| r.get(0),
        )
        .optional()
        .ok()
        .flatten();
    path.map(PathBuf::from).filter(|p| p.is_file())
}

pub fn record(
    db: &Connection,
    track: &Track,
    path: &Path,
    size_bytes: u64,
) -> Result<OfflineTrack, String> {
    if !valid_id(&track.id) || track.title.trim().is_empty() {
        return Err("Metadata lagu tidak valid.".into());
    }
    let path_str = path
        .to_str()
        .ok_or("Lokasi berkas offline tidak valid.")?
        .to_string();
    db.execute(
        "INSERT INTO offline_tracks(video_id, title, channel, file_path, size_bytes, saved_at)
         VALUES(?1, ?2, ?3, ?4, ?5, unixepoch())
         ON CONFLICT(video_id) DO UPDATE SET
            title=excluded.title,
            channel=excluded.channel,
            file_path=excluded.file_path,
            size_bytes=excluded.size_bytes,
            saved_at=unixepoch()",
        params![track.id, track.title, track.channel, path_str, size_bytes as i64],
    )
    .map_err(|e| e.to_string())?;
    let saved_at: i64 = db
        .query_row(
            "SELECT saved_at FROM offline_tracks WHERE video_id=?1",
            [&track.id],
            |r| r.get(0),
        )
        .map_err(|e| e.to_string())?;
    Ok(OfflineTrack {
        id: track.id.clone(),
        title: track.title.clone(),
        channel: track.channel.clone(),
        size_bytes,
        saved_at,
    })
}

pub fn list(db: &Connection) -> Result<OfflineLibrary, String> {
    let mut stmt = db
        .prepare(
            "SELECT video_id, title, channel, file_path, size_bytes, saved_at
             FROM offline_tracks
             ORDER BY saved_at DESC",
        )
        .map_err(|e| e.to_string())?;
    let rows = stmt
        .query_map([], |r| {
            Ok((
                r.get::<_, String>(0)?,
                r.get::<_, String>(1)?,
                r.get::<_, Option<String>>(2)?,
                r.get::<_, String>(3)?,
                r.get::<_, i64>(4)?,
                r.get::<_, i64>(5)?,
            ))
        })
        .map_err(|e| e.to_string())?
        .collect::<Result<Vec<_>, _>>()
        .map_err(|e| e.to_string())?;

    let mut items = Vec::new();
    let mut total_bytes = 0u64;
    let mut stale = Vec::new();
    for (id, title, channel, file_path, size_bytes, saved_at) in rows {
        let path = PathBuf::from(&file_path);
        if path.is_file() {
            let actual_size = std::fs::metadata(&path)
                .map(|m| m.len())
                .unwrap_or(size_bytes.max(0) as u64);
            total_bytes += actual_size;
            items.push(OfflineTrack {
                id,
                title,
                channel,
                size_bytes: actual_size,
                saved_at,
            });
        } else {
            stale.push(id);
        }
    }
    for id in stale {
        let _ = db.execute("DELETE FROM offline_tracks WHERE video_id=?1", [id]);
    }
    Ok(OfflineLibrary { items, total_bytes })
}

pub fn remove(db: &Connection, video_id: &str) -> Result<(), String> {
    if !valid_id(video_id) {
        return Err("ID lagu tidak valid.".into());
    }
    let path: Option<String> = db
        .query_row(
            "SELECT file_path FROM offline_tracks WHERE video_id=?1",
            [video_id],
            |r| r.get(0),
        )
        .optional()
        .map_err(|e| e.to_string())?;
    db.execute("DELETE FROM offline_tracks WHERE video_id=?1", [video_id])
        .map_err(|e| e.to_string())?;
    if let Some(p) = path {
        let _ = std::fs::remove_file(p);
    }
    Ok(())
}

pub fn clear_all(db: &Connection) -> Result<usize, String> {
    let mut stmt = db
        .prepare("SELECT file_path FROM offline_tracks")
        .map_err(|e| e.to_string())?;
    let paths: Vec<String> = stmt
        .query_map([], |r| r.get(0))
        .map_err(|e| e.to_string())?
        .collect::<Result<Vec<_>, _>>()
        .map_err(|e| e.to_string())?;
    let count = db
        .execute("DELETE FROM offline_tracks", [])
        .map_err(|e| e.to_string())?;
    for path in paths {
        let _ = std::fs::remove_file(path);
    }
    Ok(count)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn offline_tracks_record_lookup_and_remove_cleanly() {
        let db = Connection::open_in_memory().unwrap();
        initialize(&db).unwrap();
        let file = std::env::temp_dir().join(format!("sela-offline-test-{}.m4a", std::process::id()));
        std::fs::write(&file, b"fake-audio-data").unwrap();
        let track = Track {
            id: "dQw4w9WgXcQ".into(),
            title: "Never Gonna Give You Up".into(),
            channel: Some("Rick Astley".into()),
        };
        let saved = record(&db, &track, &file, 15).unwrap();
        assert_eq!(saved.id, "dQw4w9WgXcQ");
        assert_eq!(local_path(&db, "dQw4w9WgXcQ"), Some(file.clone()));
        let lib = list(&db).unwrap();
        assert_eq!(lib.items.len(), 1);
        assert_eq!(lib.total_bytes, 15);
        remove(&db, "dQw4w9WgXcQ").unwrap();
        assert!(local_path(&db, "dQw4w9WgXcQ").is_none());
        assert!(!file.exists());
    }
}
