use crate::{library::Track, Store};
use rusqlite::{params, Connection};
use serde::Serialize;
use std::collections::HashSet;

#[derive(Clone, Debug, Serialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct BlockedItem {
    pub kind: String,
    pub key: String,
    pub label: String,
    pub created_at: i64,
}

pub fn initialize(db: &Connection) -> rusqlite::Result<()> {
    db.execute_batch(
        "CREATE TABLE IF NOT EXISTS blocked_items (
            kind TEXT NOT NULL,
            key TEXT NOT NULL,
            label TEXT NOT NULL,
            created_at INTEGER NOT NULL DEFAULT (unixepoch()),
            PRIMARY KEY (kind, key)
        );
        CREATE INDEX IF NOT EXISTS idx_blocked_items_created ON blocked_items(created_at DESC);",
    )
}

fn normalize_key(kind: &str, raw: &str) -> Result<String, String> {
    let trimmed = raw.trim();
    if trimmed.is_empty() || trimmed.len() > 240 {
        return Err("Data blokir tidak valid.".into());
    }
    match kind {
        "track" => Ok(trimmed.to_string()),
        "artist" => Ok(trimmed.to_lowercase()),
        _ => Err("Jenis blokir harus 'track' atau 'artist'.".into()),
    }
}

pub fn list(db: &Connection) -> Result<Vec<BlockedItem>, String> {
    let mut stmt = db
        .prepare("SELECT kind, key, label, created_at FROM blocked_items ORDER BY created_at DESC, label ASC")
        .map_err(|e| e.to_string())?;
    let rows = stmt
        .query_map([], |row| {
            Ok(BlockedItem {
                kind: row.get(0)?,
                key: row.get(1)?,
                label: row.get(2)?,
                created_at: row.get(3)?,
            })
        })
        .map_err(|e| e.to_string())?;
    rows.collect::<Result<Vec<_>, _>>().map_err(|e| e.to_string())
}

pub fn add(db: &Connection, kind: &str, raw_key: &str, label: &str) -> Result<BlockedItem, String> {
    let key = normalize_key(kind, raw_key)?;
    let clean_label = {
        let l = label.trim();
        if l.is_empty() {
            raw_key.trim().to_string()
        } else {
            l.chars().take(160).collect()
        }
    };
    let now = std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map(|d| d.as_secs() as i64)
        .unwrap_or(0);
    db.execute(
        "INSERT INTO blocked_items(kind, key, label, created_at) VALUES(?1, ?2, ?3, ?4)
         ON CONFLICT(kind, key) DO UPDATE SET label=excluded.label, created_at=excluded.created_at",
        params![kind, key, clean_label, now],
    )
    .map_err(|e| e.to_string())?;
    Ok(BlockedItem {
        kind: kind.to_string(),
        key,
        label: clean_label,
        created_at: now,
    })
}

pub fn remove(db: &Connection, kind: &str, raw_key: &str) -> Result<(), String> {
    let key = normalize_key(kind, raw_key)?;
    db.execute(
        "DELETE FROM blocked_items WHERE kind=?1 AND key=?2",
        params![kind, key],
    )
    .map_err(|e| e.to_string())?;
    Ok(())
}

pub struct BlockSet {
    tracks: HashSet<String>,
    artists: HashSet<String>,
}

impl BlockSet {
    pub fn load(db: &Connection) -> Self {
        let mut tracks = HashSet::new();
        let mut artists = HashSet::new();
        if let Ok(mut stmt) = db.prepare("SELECT kind, key FROM blocked_items") {
            if let Ok(rows) = stmt.query_map([], |row| {
                Ok((row.get::<_, String>(0)?, row.get::<_, String>(1)?))
            }) {
                for row in rows.flatten() {
                    if row.0 == "track" {
                        tracks.insert(row.1);
                    } else if row.0 == "artist" {
                        artists.insert(row.1);
                    }
                }
            }
        }
        Self { tracks, artists }
    }

    pub fn is_empty(&self) -> bool {
        self.tracks.is_empty() && self.artists.is_empty()
    }

    pub fn matches(&self, track: &Track) -> bool {
        if self.tracks.contains(&track.id) {
            return true;
        }
        if let Some(ch) = track.channel.as_deref() {
            let norm = ch.trim().to_lowercase();
            if !norm.is_empty() && self.artists.contains(&norm) {
                return true;
            }
            // Also strip YouTube auto-generated " - Topic" suffix when matching blocked artist
            if let Some(stripped) = norm.strip_suffix(" - topic") {
                if self.artists.contains(stripped.trim()) {
                    return true;
                }
            }
        }
        false
    }
}

pub fn filter_tracks(db: &Connection, tracks: Vec<Track>) -> Vec<Track> {
    let set = BlockSet::load(db);
    if set.is_empty() {
        return tracks;
    }
    tracks.into_iter().filter(|t| !set.matches(t)).collect()
}

#[tauri::command]
pub fn list_blocked_items(store: tauri::State<Store>) -> Result<Vec<BlockedItem>, String> {
    let db = store.0.lock().map_err(|e| e.to_string())?;
    list(&db)
}

#[tauri::command]
pub fn block_item(
    kind: String,
    key: String,
    label: String,
    store: tauri::State<Store>,
) -> Result<BlockedItem, String> {
    let db = store.0.lock().map_err(|e| e.to_string())?;
    add(&db, &kind, &key, &label)
}

#[tauri::command]
pub fn unblock_item(
    kind: String,
    key: String,
    store: tauri::State<Store>,
) -> Result<(), String> {
    let db = store.0.lock().map_err(|e| e.to_string())?;
    remove(&db, &kind, &key)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn blocks_tracks_and_artists_case_insensitively_including_topic_suffix() {
        let db = Connection::open_in_memory().unwrap();
        initialize(&db).unwrap();
        add(&db, "track", "dQw4w9WgXcQ", "Never Gonna Give You Up").unwrap();
        add(&db, "artist", "Tulus", "Tulus").unwrap();

        let input = vec![
            Track {
                id: "dQw4w9WgXcQ".into(),
                title: "Never Gonna Give You Up".into(),
                channel: Some("Rick Astley".into()),
            },
            Track {
                id: "11111111111".into(),
                title: "Hati-Hati di Jalan".into(),
                channel: Some("TULUS - Topic".into()),
            },
            Track {
                id: "22222222222".into(),
                title: "Keep Me".into(),
                channel: Some("For Revenge".into()),
            },
        ];
        let filtered = filter_tracks(&db, input);
        assert_eq!(filtered.len(), 1);
        assert_eq!(filtered[0].id, "22222222222");

        remove(&db, "artist", "tulus").unwrap();
        assert_eq!(list(&db).unwrap().len(), 1);
    }
}
