use rusqlite::Connection;
use serde::Serialize;
use std::collections::{HashMap, HashSet};

#[derive(Serialize)]
pub struct Listen {
    pub id: i64,
    pub video_id: String,
    pub title: String,
    pub artist: Option<String>,
    pub played_at: i64,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct TopTrack {
    pub video_id: String,
    pub title: String,
    pub artist: Option<String>,
    pub plays: i64,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct TopArtist {
    pub artist: String,
    pub plays: i64,
    pub cover_video_id: String,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ReplayStats {
    pub range: String,
    pub total_plays: i64,
    pub unique_tracks: i64,
    pub unique_artists: i64,
    pub estimated_minutes: i64,
    pub peak_hour: Option<i64>,
    pub top_tracks: Vec<TopTrack>,
    pub top_artists: Vec<TopArtist>,
}

pub fn initialize(db: &Connection) -> rusqlite::Result<()> {
    db.execute_batch("CREATE TABLE IF NOT EXISTS history(id INTEGER PRIMARY KEY,session TEXT NOT NULL UNIQUE,video_id TEXT NOT NULL,title TEXT NOT NULL,artist TEXT,played_at INTEGER NOT NULL DEFAULT(unixepoch()));")
}

#[tauri::command]
pub fn listening_history(store: tauri::State<crate::Store>) -> Result<Vec<Listen>, String> {
    listening_history_core(&store)
}

pub(crate) fn listening_history_core(store: &crate::Store) -> Result<Vec<Listen>, String> {
    let db = store.0.lock().map_err(|e| e.to_string())?;
    let mut stmt = db
        .prepare("SELECT id,video_id,title,artist,played_at FROM history ORDER BY played_at DESC,id DESC LIMIT 1000")
        .map_err(|e| e.to_string())?;
    let rows = stmt
        .query_map([], |r| {
            Ok(Listen {
                id: r.get(0)?,
                video_id: r.get(1)?,
                title: r.get(2)?,
                artist: r.get(3)?,
                played_at: r.get(4)?,
            })
        })
        .map_err(|e| e.to_string())?;
    rows.collect::<Result<Vec<_>, _>>()
        .map_err(|e| e.to_string())
}

pub fn compute_stats(db: &Connection, range: &str, now_secs: i64) -> Result<ReplayStats, String> {
    let cutoff = match range {
        "week" => now_secs - 7 * 86_400,
        "month" => now_secs - 30 * 86_400,
        "all" => 0,
        _ => return Err("Rentang waktu tidak valid".into()),
    };
    let mut stmt = db
        .prepare("SELECT video_id,title,artist,played_at FROM history WHERE played_at >= ?1 ORDER BY played_at DESC")
        .map_err(|e| e.to_string())?;
    let rows = stmt
        .query_map([cutoff], |r| {
            Ok((
                r.get::<_, String>(0)?,
                r.get::<_, String>(1)?,
                r.get::<_, Option<String>>(2)?,
                r.get::<_, i64>(3)?,
            ))
        })
        .map_err(|e| e.to_string())?
        .collect::<Result<Vec<_>, _>>()
        .map_err(|e| e.to_string())?;

    let total_plays = rows.len() as i64;
    let mut track_map: HashMap<String, (String, Option<String>, i64)> = HashMap::new();
    let mut artist_map: HashMap<String, (String, String, i64)> = HashMap::new();
    let mut hour_counts: HashMap<i64, i64> = HashMap::new();
    let mut unique_track_ids = HashSet::new();

    for (video_id, title, artist, played_at) in rows {
        unique_track_ids.insert(video_id.clone());
        track_map
            .entry(video_id.clone())
            .and_modify(|e| e.2 += 1)
            .or_insert((title, artist.clone(), 1));
        if let Some(name) = artist.as_deref().map(str::trim).filter(|s| !s.is_empty()) {
            let key = name.to_lowercase();
            artist_map
                .entry(key)
                .and_modify(|e| e.2 += 1)
                .or_insert((name.to_string(), video_id, 1));
        }
        let hour = (played_at.rem_euclid(86_400)) / 3600;
        *hour_counts.entry(hour).or_insert(0) += 1;
    }

    let mut top_tracks: Vec<TopTrack> = track_map
        .into_iter()
        .map(|(video_id, (title, artist, plays))| TopTrack {
            video_id,
            title,
            artist,
            plays,
        })
        .collect();
    top_tracks.sort_by(|a, b| b.plays.cmp(&a.plays).then_with(|| a.title.cmp(&b.title)));
    top_tracks.truncate(10);

    let unique_artists = artist_map.len() as i64;
    let mut top_artists: Vec<TopArtist> = artist_map
        .into_iter()
        .map(|(_, (artist, cover_video_id, plays))| TopArtist {
            artist,
            plays,
            cover_video_id,
        })
        .collect();
    top_artists.sort_by(|a, b| b.plays.cmp(&a.plays).then_with(|| a.artist.cmp(&b.artist)));
    top_artists.truncate(8);

    let peak_hour = hour_counts
        .into_iter()
        .max_by_key(|(_, count)| *count)
        .map(|(hour, _)| hour);

    Ok(ReplayStats {
        range: range.to_string(),
        total_plays,
        unique_tracks: unique_track_ids.len() as i64,
        unique_artists,
        estimated_minutes: ((total_plays as f64) * 3.5).round() as i64,
        peak_hour,
        top_tracks,
        top_artists,
    })
}

#[tauri::command]
pub fn listening_stats(
    range: String,
    store: tauri::State<crate::Store>,
) -> Result<ReplayStats, String> {
    let now = std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map(|d| d.as_secs() as i64)
        .unwrap_or(0);
    let db = store.0.lock().map_err(|e| e.to_string())?;
    compute_stats(&db, &range, now)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn retries_do_not_duplicate_listens_but_replays_do() {
        let db = Connection::open_in_memory().unwrap();
        initialize(&db).unwrap();
        for session in ["first", "first", "replay"] {
            db.execute("INSERT OR IGNORE INTO history(session,video_id,title,artist) VALUES(?1,'dQw4w9WgXcQ','Song','Artist')", [session]).unwrap();
        }
        let sessions: Vec<String> = db
            .prepare("SELECT session FROM history ORDER BY id")
            .unwrap()
            .query_map([], |r| r.get(0))
            .unwrap()
            .collect::<Result<_, _>>()
            .unwrap();
        assert_eq!(sessions, vec!["first", "replay"]);
    }

    #[test]
    fn computes_replay_stats_by_time_range() {
        let db = Connection::open_in_memory().unwrap();
        initialize(&db).unwrap();
        let now = 1_750_000_000i64;
        db.execute(
            "INSERT INTO history(session,video_id,title,artist,played_at) VALUES('s1','aaaaaaaaaaa','Track A','Artist One',?1)",
            [now - 100],
        )
        .unwrap();
        db.execute(
            "INSERT INTO history(session,video_id,title,artist,played_at) VALUES('s2','aaaaaaaaaaa','Track A','Artist One',?1)",
            [now - 200],
        )
        .unwrap();
        db.execute(
            "INSERT INTO history(session,video_id,title,artist,played_at) VALUES('s3','bbbbbbbbbbb','Track B','Artist Two',?1)",
            [now - 40 * 86_400],
        )
        .unwrap();

        let week = compute_stats(&db, "week", now).unwrap();
        assert_eq!(week.total_plays, 2);
        assert_eq!(week.unique_tracks, 1);
        assert_eq!(week.top_tracks[0].plays, 2);

        let all = compute_stats(&db, "all", now).unwrap();
        assert_eq!(all.total_plays, 3);
        assert_eq!(all.unique_artists, 2);
        assert_eq!(all.top_artists[0].artist, "Artist One");
    }
}
