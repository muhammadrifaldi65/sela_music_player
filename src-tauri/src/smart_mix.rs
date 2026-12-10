use crate::{
    discovery::{infer_vibes, Vibe},
    library::Track,
    Store,
};
use rusqlite::Connection;
use serde::Serialize;
use std::collections::HashSet;

#[derive(Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct SmartMix {
    pub id: String,
    pub title: String,
    pub subtitle: String,
    pub accent: String,
    pub cover_video_id: Option<String>,
    pub tracks: Vec<Track>,
}

fn read_top_replayed(db: &Connection, limit: usize) -> Vec<Track> {
    let Ok(mut stmt) = db.prepare(
        "SELECT video_id, title, artist, COUNT(*) AS plays
         FROM history
         WHERE length(video_id) = 11
         GROUP BY video_id
         ORDER BY plays DESC, MAX(played_at) DESC
         LIMIT ?1",
    ) else {
        return Vec::new();
    };
    stmt.query_map([limit as i64], |r| {
        Ok(Track {
            id: r.get(0)?,
            title: r.get(1)?,
            channel: r.get(2)?,
        })
    })
    .ok()
    .map(|rows| rows.filter_map(Result::ok).collect())
    .unwrap_or_default()
}

fn read_weekly_recent(db: &Connection, limit: usize) -> Vec<Track> {
    let Ok(mut stmt) = db.prepare(
        "SELECT video_id, title, artist
         FROM history
         WHERE length(video_id) = 11 AND played_at >= unixepoch() - 604800
         GROUP BY video_id
         ORDER BY MAX(played_at) DESC
         LIMIT ?1",
    ) else {
        return Vec::new();
    };
    stmt.query_map([limit as i64], |r| {
        Ok(Track {
            id: r.get(0)?,
            title: r.get(1)?,
            channel: r.get(2)?,
        })
    })
    .ok()
    .map(|rows| rows.filter_map(Result::ok).collect())
    .unwrap_or_default()
}

fn read_all_known_tracks(db: &Connection) -> Vec<Track> {
    let mut out = Vec::new();
    let mut seen = HashSet::new();
    let queries = [
        "SELECT video_id, title, artist FROM track_feedback WHERE signal = 1 ORDER BY updated_at DESC LIMIT 80",
        "SELECT video_id, title, artist FROM history WHERE length(video_id) = 11 GROUP BY video_id ORDER BY MAX(played_at) DESC LIMIT 120",
        "SELECT video_id, title, channel FROM playlist_entries WHERE length(video_id) = 11 ORDER BY id DESC LIMIT 120",
    ];
    for q in queries {
        if let Ok(mut stmt) = db.prepare(q) {
            if let Ok(rows) = stmt.query_map([], |r| {
                Ok(Track {
                    id: r.get(0)?,
                    title: r.get(1)?,
                    channel: r.get(2)?,
                })
            }) {
                for track in rows.filter_map(Result::ok) {
                    if seen.insert(track.id.clone()) {
                        out.push(track);
                    }
                }
            }
        }
    }
    out
}

pub fn build_smart_mixes(db: &Connection) -> Vec<SmartMix> {
    let mut mixes = Vec::new();

    let top25 = read_top_replayed(db, 25);
    if !top25.is_empty() {
        mixes.push(SmartMix {
            id: "top-replayed".into(),
            title: "Top 25 Paling Sering Diputar".into(),
            subtitle: format!("{} lagu favorit sepanjang waktu di perangkat ini", top25.len()),
            accent: "#A8C9F5".into(),
            cover_video_id: top25.first().map(|t| t.id.clone()),
            tracks: top25,
        });
    }

    let weekly = read_weekly_recent(db, 20);
    if !weekly.is_empty() {
        mixes.push(SmartMix {
            id: "weekly-rotation".into(),
            title: "Rotasi Minggu Ini".into(),
            subtitle: format!("{} lagu yang kamu putar dalam 7 hari terakhir", weekly.len()),
            accent: "#8CE5B4".into(),
            cover_video_id: weekly.first().map(|t| t.id.clone()),
            tracks: weekly,
        });
    }

    let pool = read_all_known_tracks(db);
    let chill: Vec<Track> = pool
        .iter()
        .filter(|t| {
            infer_vibes(&t.title, t.channel.as_deref())
                .iter()
                .any(|(v, _)| matches!(v, Vibe::Slow | Vibe::Indie | Vibe::Jazz | Vibe::Rnb))
        })
        .take(25)
        .cloned()
        .collect();
    if chill.len() >= 2 {
        mixes.push(SmartMix {
            id: "chill-focus".into(),
            title: "Mix Santai & Fokus".into(),
            subtitle: format!("{} lagu bernuansa slow, akustik, indie & R&B", chill.len()),
            accent: "#C5B4FF".into(),
            cover_video_id: chill.first().map(|t| t.id.clone()),
            tracks: chill,
        });
    }

    let upbeat: Vec<Track> = pool
        .iter()
        .filter(|t| {
            infer_vibes(&t.title, t.channel.as_deref())
                .iter()
                .any(|(v, _)| matches!(v, Vibe::Rock | Vibe::Pop | Vibe::Edm | Vibe::HipHop | Vibe::Kpop))
        })
        .take(25)
        .cloned()
        .collect();
    if upbeat.len() >= 2 {
        mixes.push(SmartMix {
            id: "energy-mix".into(),
            title: "Mix Energi & Semangat".into(),
            subtitle: format!("{} lagu rock, pop, dan ritme bertenaga", upbeat.len()),
            accent: "#F8C28B".into(),
            cover_video_id: upbeat.first().map(|t| t.id.clone()),
            tracks: upbeat,
        });
    }

    mixes
}

#[tauri::command]
pub fn smart_mixes(store: tauri::State<Store>) -> Result<Vec<SmartMix>, String> {
    let db = store.0.lock().map_err(|e| e.to_string())?;
    Ok(build_smart_mixes(&db))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn builds_top_and_vibe_smart_mixes_from_local_history() {
        let db = Connection::open_in_memory().unwrap();
        crate::history::initialize(&db).unwrap();
        crate::discovery::initialize(&db).unwrap();
        db.execute_batch("CREATE TABLE playlists(id INTEGER PRIMARY KEY, name TEXT NOT NULL);")
            .unwrap();
        crate::library::initialize(&db).unwrap();

        for i in 0..3 {
            db.execute(
                "INSERT INTO history(session, video_id, title, artist) VALUES(?1, 'aaaaaaaaaaa', 'Lagu Akustik Senja', 'Tulus')",
                [format!("s1-{i}")],
            )
            .unwrap();
        }
        db.execute(
            "INSERT INTO history(session, video_id, title, artist) VALUES('s2', 'bbbbbbbbbbb', 'Slow Ballad Rindu', 'Mahalini')",
            [],
        )
        .unwrap();

        let mixes = build_smart_mixes(&db);
        assert!(mixes.iter().any(|m| m.id == "top-replayed"));
        assert!(mixes.iter().any(|m| m.id == "chill-focus"));
    }
}
