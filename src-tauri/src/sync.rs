use crate::{discovery, library::Track, preferences, Store};
use rusqlite::{params, Connection};
use serde::{Deserialize, Serialize};
use std::{
    collections::HashSet,
    io::{Read, Write},
    net::{IpAddr, Ipv4Addr, TcpListener, UdpSocket},
    sync::{
        atomic::{AtomicBool, Ordering},
        Arc, Mutex,
    },
    time::{Duration, SystemTime, UNIX_EPOCH},
};

#[derive(Serialize, Deserialize, Clone)]
#[serde(rename_all = "camelCase")]
pub struct SyncPlaylist {
    pub name: String,
    pub tracks: Vec<Track>,
}

#[derive(Serialize, Deserialize, Clone)]
#[serde(rename_all = "camelCase")]
pub struct SyncFeedback {
    pub video_id: String,
    pub signal: i8,
    pub title: String,
    pub artist: Option<String>,
}

#[derive(Serialize, Deserialize, Clone)]
#[serde(rename_all = "camelCase")]
pub struct SyncPayload {
    pub version: u8,
    pub region: String,
    pub genres: Vec<String>,
    pub playlists: Vec<SyncPlaylist>,
    pub feedback: Vec<SyncFeedback>,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct SyncHostInfo {
    pub address: String,
    pub pin: String,
    pub uri: String,
    pub playlist_count: usize,
    pub liked_count: usize,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct SyncImportSummary {
    pub playlists_added: usize,
    pub tracks_added: usize,
    pub likes_merged: usize,
    pub region: String,
}

struct ActiveHost {
    stop: Arc<AtomicBool>,
}

static HOST: Mutex<Option<ActiveHost>> = Mutex::new(None);

fn detect_lan_ip() -> String {
    if let Ok(socket) = UdpSocket::bind("0.0.0.0:0") {
        if socket.connect("8.8.8.8:80").is_ok() {
            if let Ok(addr) = socket.local_addr() {
                if let IpAddr::V4(ip) = addr.ip() {
                    if !ip.is_loopback() && !ip.is_unspecified() {
                        return ip.to_string();
                    }
                }
            }
        }
    }
    "127.0.0.1".into()
}

fn generate_pin() -> String {
    let nanos = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_nanos())
        .unwrap_or(123456);
    let mixed = (nanos ^ ((std::process::id() as u128) << 17)) % 900_000 + 100_000;
    format!("{mixed:06}")
}

fn is_allowed_lan_host(host: &str) -> bool {
    let trimmed = host.trim();
    if trimmed.eq_ignore_ascii_case("localhost") {
        return true;
    }
    let Ok(ip) = trimmed.parse::<Ipv4Addr>() else {
        return false;
    };
    let o = ip.octets();
    ip.is_loopback()
        || o[0] == 10
        || (o[0] == 172 && (16..=31).contains(&o[1]))
        || (o[0] == 192 && o[1] == 168)
}

pub fn build_payload(db: &Connection) -> Result<SyncPayload, String> {
    let (region, _) = discovery::read_region_and_reset(db)?;
    let genres = preferences::selected(db);

    let mut pl_stmt = db
        .prepare("SELECT id, name FROM playlists ORDER BY id ASC")
        .map_err(|e| e.to_string())?;
    let raw_playlists = pl_stmt
        .query_map([], |r| Ok((r.get::<_, i64>(0)?, r.get::<_, String>(1)?)))
        .map_err(|e| e.to_string())?
        .collect::<Result<Vec<_>, _>>()
        .map_err(|e| e.to_string())?;

    let mut playlists = Vec::new();
    for (id, name) in raw_playlists {
        let entries = crate::library::entries(db, id)?;
        playlists.push(SyncPlaylist {
            name,
            tracks: entries.into_iter().map(|e| e.track).collect(),
        });
    }

    let mut fb_stmt = db
        .prepare("SELECT video_id, signal, title, artist FROM track_feedback ORDER BY updated_at DESC")
        .map_err(|e| e.to_string())?;
    let feedback = fb_stmt
        .query_map([], |r| {
            Ok(SyncFeedback {
                video_id: r.get(0)?,
                signal: r.get(1)?,
                title: r.get(2)?,
                artist: r.get(3)?,
            })
        })
        .map_err(|e| e.to_string())?
        .collect::<Result<Vec<_>, _>>()
        .map_err(|e| e.to_string())?;

    Ok(SyncPayload {
        version: 1,
        region,
        genres,
        playlists,
        feedback,
    })
}

pub fn merge_payload(db: &mut Connection, payload: SyncPayload) -> Result<SyncImportSummary, String> {
    if payload.version != 1 {
        return Err("Versi format sinkronisasi tidak didukung.".into());
    }
    let tx = db.transaction().map_err(|e| e.to_string())?;

    // Merge region if valid
    let final_region = if discovery::valid_region(&payload.region) {
        tx.execute(
            "INSERT INTO discovery_profile(id, region, activity_reset_at) VALUES(1, ?1, 0)
             ON CONFLICT(id) DO UPDATE SET region=excluded.region",
            [&payload.region],
        )
        .map_err(|e| e.to_string())?;
        payload.region.clone()
    } else {
        discovery::DEFAULT_REGION.to_string()
    };

    // Merge genres if non-empty and valid
    if !payload.genres.is_empty()
        && payload
            .genres
            .iter()
            .all(|g| preferences::genre_query(g).is_some())
    {
        if let Ok(raw) = serde_json::to_string(&payload.genres) {
            let _ = tx.execute(
                "INSERT INTO music_preferences(id, genres) VALUES(1, ?1)
                 ON CONFLICT(id) DO UPDATE SET genres=excluded.genres",
                [raw],
            );
        }
    }

    // Merge playlists by name without duplicating existing tracks
    let mut existing_playlists: std::collections::HashMap<String, i64> =
        std::collections::HashMap::new();
    {
        let mut stmt = tx
            .prepare("SELECT id, name FROM playlists")
            .map_err(|e| e.to_string())?;
        let rows = stmt
            .query_map([], |r| Ok((r.get::<_, i64>(0)?, r.get::<_, String>(1)?)))
            .map_err(|e| e.to_string())?
            .collect::<Result<Vec<_>, _>>()
            .map_err(|e| e.to_string())?;
        for (id, name) in rows {
            existing_playlists.insert(name.trim().to_lowercase(), id);
        }
    }

    let mut playlists_added = 0usize;
    let mut tracks_added = 0usize;
    for pl in payload.playlists {
        let clean_name = pl.name.trim();
        if clean_name.is_empty() || clean_name.chars().count() > 120 {
            continue;
        }
        let key = clean_name.to_lowercase();
        let playlist_id = if let Some(&id) = existing_playlists.get(&key) {
            id
        } else {
            tx.execute("INSERT INTO playlists(name) VALUES(?1)", [clean_name])
                .map_err(|e| e.to_string())?;
            let id = tx.last_insert_rowid();
            existing_playlists.insert(key, id);
            playlists_added += 1;
            id
        };

        let existing_ids: HashSet<String> = {
            let mut stmt = tx
                .prepare("SELECT video_id FROM playlist_entries WHERE playlist_id=?1")
                .map_err(|e| e.to_string())?;
            let rows = stmt
                .query_map([playlist_id], |r| r.get::<_, String>(0))
                .map_err(|e| e.to_string())?
                .collect::<Result<Vec<_>, _>>()
                .map_err(|e| e.to_string())?;
            rows.into_iter().collect()
        };

        for track in pl.tracks {
            if existing_ids.contains(&track.id) {
                continue;
            }
            if crate::library::add(&tx, playlist_id, track).is_ok() {
                tracks_added += 1;
            }
        }
    }

    // Merge track feedback (Likes / Dislikes)
    let mut likes_merged = 0usize;
    for fb in payload.feedback {
        if !matches!(fb.signal, -1 | 1)
            || !crate::offline::valid_id(&fb.video_id)
            || fb.title.trim().is_empty()
        {
            continue;
        }
        let changed = tx
            .execute(
                "INSERT OR IGNORE INTO track_feedback(video_id, signal, title, artist, updated_at)
                 VALUES(?1, ?2, ?3, ?4, unixepoch())",
                params![fb.video_id, fb.signal, fb.title, fb.artist],
            )
            .map_err(|e| e.to_string())?;
        if changed > 0 && fb.signal == 1 {
            likes_merged += 1;
        }
    }

    tx.commit().map_err(|e| e.to_string())?;
    Ok(SyncImportSummary {
        playlists_added,
        tracks_added,
        likes_merged,
        region: final_region,
    })
}

fn constant_time_eq(a: &[u8], b: &[u8]) -> bool {
    if a.len() != b.len() {
        return false;
    }
    let mut diff = 0u8;
    for (x, y) in a.iter().zip(b.iter()) {
        diff |= x ^ y;
    }
    diff == 0
}

fn parse_pin_from_request(request: &str) -> Option<String> {
    let first_line = request.lines().next()?;
    let path = first_line.split_whitespace().nth(1)?;
    let query = path.split_once('?')?.1;
    for pair in query.split('&') {
        if let Some((k, v)) = pair.split_once('=') {
            if k == "pin" {
                return Some(v.to_string());
            }
        }
    }
    None
}

#[tauri::command]
pub fn sync_start_host(store: tauri::State<Store>) -> Result<SyncHostInfo, String> {
    sync_start_host_core(&store)
}

pub(crate) fn sync_start_host_core(store: &Store) -> Result<SyncHostInfo, String> {
    let payload = {
        let db = store.0.lock().map_err(|e| e.to_string())?;
        build_payload(&db)?
    };
    let playlist_count = payload.playlists.len();
    let liked_count = payload.feedback.iter().filter(|f| f.signal == 1).count();
    let body = serde_json::to_vec(&payload).map_err(|e| e.to_string())?;

    // Stop any previous host first
    {
        let mut slot = HOST.lock().map_err(|e| e.to_string())?;
        if let Some(old) = slot.take() {
            old.stop.store(true, Ordering::SeqCst);
        }
    }

    let listener = TcpListener::bind("0.0.0.0:0").map_err(|e| format!("Gagal membuka server sinkronisasi: {e}"))?;
    listener
        .set_nonblocking(true)
        .map_err(|e| e.to_string())?;
    let port = listener.local_addr().map_err(|e| e.to_string())?.port();
    let ip = detect_lan_ip();
    let address = format!("{ip}:{port}");
    let pin = generate_pin();
    let uri = format!("sela-sync://{address}/{pin}");

    let stop = Arc::new(AtomicBool::new(false));
    let stop_thread = stop.clone();
    let pin_thread = pin.clone();
    let body_arc = Arc::new(body);

    std::thread::spawn(move || {
        let deadline = std::time::Instant::now() + Duration::from_secs(300);
        let mut failed_attempts = 0u32;
        while !stop_thread.load(Ordering::SeqCst) && std::time::Instant::now() < deadline {
            match listener.accept() {
                Ok((mut stream, _)) => {
                    let _ = stream.set_read_timeout(Some(Duration::from_secs(3)));
                    let _ = stream.set_write_timeout(Some(Duration::from_secs(5)));
                    let mut buf = [0u8; 2048];
                    if let Ok(n) = stream.read(&mut buf) {
                        let req = String::from_utf8_lossy(&buf[..n]);
                        let provided = parse_pin_from_request(&req);
                        let pin_ok = provided
                            .as_deref()
                            .is_some_and(|p| constant_time_eq(p.as_bytes(), pin_thread.as_bytes()));
                        if pin_ok {
                            let header = format!(
                                "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: {}\r\nConnection: close\r\n\r\n",
                                body_arc.len()
                            );
                            let _ = stream.write_all(header.as_bytes());
                            let _ = stream.write_all(&body_arc);
                        } else {
                            failed_attempts += 1;
                            if failed_attempts >= 8 {
                                let resp = b"HTTP/1.1 429 Too Many Requests\r\nContent-Length: 17\r\nConnection: close\r\n\r\nToo many attempts";
                                let _ = stream.write_all(resp);
                                stop_thread.store(true, Ordering::SeqCst);
                                break;
                            }
                            let resp = b"HTTP/1.1 403 Forbidden\r\nContent-Length: 11\r\nConnection: close\r\n\r\nInvalid PIN";
                            let _ = stream.write_all(resp);
                        }
                    }
                }
                Err(ref e) if e.kind() == std::io::ErrorKind::WouldBlock => {
                    std::thread::sleep(Duration::from_millis(80));
                }
                Err(_) => break,
            }
        }
    });

    {
        let mut slot = HOST.lock().map_err(|e| e.to_string())?;
        *slot = Some(ActiveHost { stop });
    }

    Ok(SyncHostInfo {
        address,
        pin,
        uri,
        playlist_count,
        liked_count,
    })
}

#[tauri::command]
pub fn sync_stop_host() -> Result<(), String> {
    let mut slot = HOST.lock().map_err(|e| e.to_string())?;
    if let Some(old) = slot.take() {
        old.stop.store(true, Ordering::SeqCst);
    }
    Ok(())
}

#[tauri::command]
pub fn sync_export_json(store: tauri::State<Store>) -> Result<String, String> {
    let db = store.0.lock().map_err(|e| e.to_string())?;
    let payload = build_payload(&db)?;
    serde_json::to_string_pretty(&payload).map_err(|e| e.to_string())
}

#[tauri::command]
pub fn sync_import_json(
    json_text: String,
    store: tauri::State<Store>,
) -> Result<SyncImportSummary, String> {
    if json_text.len() > 8 * 1024 * 1024 {
        return Err("Berkas sinkronisasi terlalu besar.".into());
    }
    let payload: SyncPayload =
        serde_json::from_str(&json_text).map_err(|_| "Format data sinkronisasi tidak valid.")?;
    let mut db = store.0.lock().map_err(|e| e.to_string())?;
    merge_payload(&mut db, payload)
}

#[tauri::command]
pub async fn sync_pull_from_host(
    address: String,
    pin: String,
    store: tauri::State<'_, Store>,
) -> Result<SyncImportSummary, String> {
    sync_pull_from_host_core(address, pin, &store).await
}

pub(crate) async fn sync_pull_from_host_core(
    address: String,
    pin: String,
    store: &Store,
) -> Result<SyncImportSummary, String> {
    let raw = address.trim();
    let (host_port, resolved_pin) = if let Some(rest) = raw.strip_prefix("sela-sync://") {
        let mut parts = rest.splitn(2, '/');
        let hp = parts.next().unwrap_or("").trim().to_string();
        let p = parts.next().unwrap_or(pin.trim()).trim().to_string();
        (hp, p)
    } else {
        (
            raw.trim_start_matches("http://")
                .trim_end_matches('/')
                .to_string(),
            pin.trim().to_string(),
        )
    };

    let (host, port_str) = host_port
        .rsplit_once(':')
        .ok_or("Masukkan alamat dengan format IP:PORT (contoh 192.168.1.5:54321).")?;
    let port: u16 = port_str
        .parse()
        .map_err(|_| "Nomor port sinkronisasi tidak valid.")?;
    if !is_allowed_lan_host(host) {
        return Err("Sinkronisasi hanya diizinkan pada jaringan Wi-Fi lokal (LAN).".into());
    }
    if resolved_pin.len() != 6 || !resolved_pin.bytes().all(|b| b.is_ascii_digit()) {
        return Err("Kode PIN harus 6 digit angka.".into());
    }

    let url = format!("http://{host}:{port}/sync?pin={resolved_pin}");
    let client = reqwest::Client::builder()
        .timeout(Duration::from_secs(12))
        .build()
        .map_err(|e| e.to_string())?;
    let resp = client
        .get(&url)
        .send()
        .await
        .map_err(|_| "Tidak dapat terhubung ke perangkat pengirim. Pastikan kedua perangkat berada di Wi-Fi yang sama.")?;
    if resp.status().as_u16() == 403 {
        return Err("Kode PIN salah.".into());
    }
    let resp = resp
        .error_for_status()
        .map_err(|e| format!("Gagal mengambil data sinkronisasi: {e}"))?;
    let bytes = resp.bytes().await.map_err(|e| e.to_string())?;
    if bytes.len() > 8 * 1024 * 1024 {
        return Err("Data sinkronisasi melebihi batas 8 MB.".into());
    }
    let payload: SyncPayload =
        serde_json::from_slice(&bytes).map_err(|_| "Respons sinkronisasi tidak valid.")?;
    let mut db = store.0.lock().map_err(|e| e.to_string())?;
    merge_payload(&mut db, payload)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::{discovery, history, library, offline, preferences};

    #[test]
    fn sync_payload_roundtrips_and_merges_without_duplicates() {
        let src = Connection::open_in_memory().unwrap();
        src.execute_batch("CREATE TABLE playlists(id INTEGER PRIMARY KEY, name TEXT NOT NULL);")
            .unwrap();
        library::initialize(&src).unwrap();
        history::initialize(&src).unwrap();
        preferences::initialize(&src).unwrap();
        discovery::initialize(&src).unwrap();
        offline::initialize(&src).unwrap();

        src.execute("INSERT INTO playlists(name) VALUES('Chill Night')", [])
            .unwrap();
        let pid = src.last_insert_rowid();
        library::add(
            &src,
            pid,
            Track {
                id: "dQw4w9WgXcQ".into(),
                title: "Song One".into(),
                channel: Some("Artist A".into()),
            },
        )
        .unwrap();
        src.execute(
            "INSERT INTO track_feedback(video_id, signal, title, artist) VALUES('dQw4w9WgXcQ', 1, 'Song One', 'Artist A')",
            [],
        )
        .unwrap();
        src.execute("UPDATE discovery_profile SET region='JP' WHERE id=1", [])
            .unwrap();

        let payload = build_payload(&src).unwrap();
        assert_eq!(payload.region, "JP");
        assert_eq!(payload.playlists.len(), 1);
        assert_eq!(payload.feedback.len(), 1);

        let mut dst = Connection::open_in_memory().unwrap();
        dst.execute_batch("CREATE TABLE playlists(id INTEGER PRIMARY KEY, name TEXT NOT NULL);")
            .unwrap();
        library::initialize(&dst).unwrap();
        history::initialize(&dst).unwrap();
        preferences::initialize(&dst).unwrap();
        discovery::initialize(&dst).unwrap();
        offline::initialize(&dst).unwrap();

        let summary1 = merge_payload(&mut dst, payload.clone()).unwrap();
        assert_eq!(summary1.playlists_added, 1);
        assert_eq!(summary1.tracks_added, 1);
        assert_eq!(summary1.likes_merged, 1);
        assert_eq!(summary1.region, "JP");

        // Second merge is idempotent (no duplicate playlists/tracks/likes)
        let summary2 = merge_payload(&mut dst, payload).unwrap();
        assert_eq!(summary2.playlists_added, 0);
        assert_eq!(summary2.tracks_added, 0);
        assert_eq!(summary2.likes_merged, 0);
    }
}
