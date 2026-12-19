//! Multi-Source Lossless Audio Resolver for Sela (Desktop & Native Android).
//! Supports BitChord-compatible Pluggable Addon Servers (FLAC / ALAC / Hi-Res / DASH / HLS),
//! personal Navidrome / OpenSubsonic & Jellyfin Lossless libraries, built-in Internet Archive
//! (True Lossless FLAC), built-in JioSaavn (320 kbps AAC), built-in Audius (320 kbps Hi-Fi),
//! and YouTube Music Opus fallback.

use crate::Store;
use rusqlite::{params, Connection};
use serde::{Deserialize, Serialize};
use serde_json::Value;
use std::collections::HashMap;
use std::sync::LazyLock;
use std::time::{Duration, SystemTime, UNIX_EPOCH};

static HTTP: LazyLock<reqwest::Client> = LazyLock::new(|| {
    reqwest::Client::builder()
        .timeout(Duration::from_secs(12))
        .user_agent("Sela/0.5.0 (Windows NT 10.0; Win64; x64)")
        .build()
        .unwrap_or_else(|_| reqwest::Client::new())
});

#[derive(Clone, Debug, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AudioSourceConfig {
    pub id: String,
    pub kind: String, // "addon" | "jiosaavn" | "youtube"
    pub label: String,
    pub base_url: String,
    pub enabled: bool,
    pub picked_quality: Option<String>,
    pub priority: i32,
}

#[derive(Clone, Debug, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SourceHealthResult {
    pub ok: bool,
    pub name: String,
    pub message: String,
    pub qualities: Vec<String>,
}

#[derive(Clone, Debug, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ResolvedAudioStream {
    pub url: String,
    pub source_id: String,
    pub source_name: String,
    pub source_kind: String, // "addon" | "jiosaavn" | "youtube"
    pub codec: String,
    pub container: String,
    pub manifest: Option<String>, // None | Some("hls") | Some("dash")
    pub kbps: Option<u32>,
    pub sample_rate: Option<u32>,
    pub bit_depth: Option<u8>,
    pub is_lossless: bool,
    pub quality_label: String,
    pub headers: HashMap<String, String>,
    #[serde(default)]
    pub thumbnail: Option<String>,
}

pub fn is_yt_video_id(id: &str) -> bool {
    id.len() == 11
        && id
            .bytes()
            .all(|b| b.is_ascii_alphanumeric() || b == b'_' || b == b'-')
}

pub fn valid_track_id(id: &str) -> bool {
    if is_yt_video_id(id) {
        return true;
    }
    if let Some(rest) = id.strip_prefix("saavn:") {
        return !rest.is_empty()
            && rest.len() <= 96
            && rest
                .bytes()
                .all(|b| b.is_ascii_alphanumeric() || matches!(b, b'_' | b'-' | b'.' | b'~'));
    }
    if let Some(rest) = id.strip_prefix("addon:") {
        if let Some((src_id, tr_id)) = rest.split_once(':') {
            return !src_id.is_empty()
                && !tr_id.is_empty()
                && rest.len() <= 160
                && !rest.contains("..")
                && rest
                    .bytes()
                    .all(|b| b.is_ascii_graphic() && !matches!(b, b'\\' | b'/' | b'?' | b'#'));
        }
    }
    false
}

pub fn initialize(db: &Connection) -> rusqlite::Result<()> {
    db.execute_batch(
        "CREATE TABLE IF NOT EXISTS audio_sources (
            id TEXT PRIMARY KEY,
            kind TEXT NOT NULL,
            label TEXT NOT NULL,
            base_url TEXT NOT NULL DEFAULT '',
            enabled INTEGER NOT NULL DEFAULT 1,
            picked_quality TEXT,
            priority INTEGER NOT NULL DEFAULT 50,
            auth_json TEXT NOT NULL DEFAULT ''
        );",
    )?;
    // Safe idempotent migration for databases created before v0.5.0 server auth support
    let _ = db.execute(
        "ALTER TABLE audio_sources ADD COLUMN auth_json TEXT NOT NULL DEFAULT ''",
        [],
    );
    // Seed built-in sources: Internet Archive (Lossless FLAC), JioSaavn (320k AAC),
    // Audius (320k Hi-Fi), and YouTube Music (always active fallback).
    db.execute(
        "INSERT OR IGNORE INTO audio_sources(id, kind, label, base_url, enabled, picked_quality, priority)
         VALUES ('builtin_archive', 'archive', 'Internet Archive (Lossless FLAC)', '', 1, 'flac', 40)",
        [],
    )?;
    db.execute(
        "INSERT OR IGNORE INTO audio_sources(id, kind, label, base_url, enabled, picked_quality, priority)
         VALUES ('builtin_jiosaavn', 'jiosaavn', 'JioSaavn (320 kbps AAC)', '', 1, '320', 80)",
        [],
    )?;
    db.execute(
        "INSERT OR IGNORE INTO audio_sources(id, kind, label, base_url, enabled, picked_quality, priority)
         VALUES ('builtin_audius', 'audius', 'Audius (320 kbps Hi-Fi)', '', 1, '320', 85)",
        [],
    )?;
    db.execute(
        "INSERT OR IGNORE INTO audio_sources(id, kind, label, base_url, enabled, picked_quality, priority)
         VALUES ('builtin_youtube', 'youtube', 'YouTube Music', '', 1, 'auto', 100)",
        [],
    )?;
    Ok(())
}

#[derive(Clone, Debug, Default, Serialize, Deserialize)]
struct ServerAuth {
    #[serde(default)]
    username: String,
    #[serde(default)]
    secret: String,
}

fn read_source_auth(db: &Connection, id: &str) -> ServerAuth {
    db.query_row(
        "SELECT auth_json FROM audio_sources WHERE id = ?1",
        [id],
        |r| r.get::<_, String>(0),
    )
    .ok()
    .and_then(|raw| serde_json::from_str::<ServerAuth>(&raw).ok())
    .unwrap_or_default()
}

fn clear_upgrade_cache() {
    if let Ok(mut map) = UPGRADE_CACHE.lock() {
        map.clear();
    }
}

/// Marks a track's upgrade lookup as failed (caches `None` for 10 min) so automatic
/// playback retry after an audio load error falls back cleanly instead of looping on
/// the same broken FLAC/addon URL.
pub fn mark_upgrade_failed(title: &str, artist: &str) {
    let nt = normalize_text(title);
    let na = normalize_text(artist);
    if let Ok(mut map) = UPGRADE_CACHE.lock() {
        let now = std::time::Instant::now();
        map.insert((nt.clone(), na.clone(), "lossless".into()), (now, None));
        map.insert((nt, na, "high".into()), (now, None));
    }
}

pub fn list_sources(db: &Connection) -> Result<Vec<AudioSourceConfig>, String> {
    let mut stmt = db
        .prepare(
            "SELECT id, kind, label, base_url, enabled, picked_quality, priority
             FROM audio_sources
             ORDER BY priority ASC, id ASC",
        )
        .map_err(|e| e.to_string())?;
    let rows = stmt
        .query_map([], |r| {
            Ok(AudioSourceConfig {
                id: r.get(0)?,
                kind: r.get(1)?,
                label: r.get(2)?,
                base_url: r.get(3)?,
                enabled: r.get::<_, i64>(4)? != 0,
                picked_quality: r.get(5)?,
                priority: r.get(6)?,
            })
        })
        .map_err(|e| e.to_string())?;
    rows.collect::<Result<Vec<_>, _>>()
        .map_err(|e| e.to_string())
}

fn normalize_addon_base(raw: &str) -> Result<String, String> {
    let trimmed = raw.trim().trim_end_matches('/');
    let stripped = trimmed
        .strip_suffix("/manifest.json")
        .unwrap_or(trimmed)
        .trim_end_matches('/');
    let parsed = url::Url::parse(stripped).map_err(|_| "URL server addon tidak valid.".to_string())?;
    if !matches!(parsed.scheme(), "http" | "https") {
        return Err("URL addon harus menggunakan http:// atau https://.".into());
    }
    Ok(stripped.to_string())
}

pub fn add_server_source_db(
    db: &Connection,
    label: &str,
    base_url: &str,
    picked_quality: Option<String>,
    kind: Option<&str>,
    username: Option<&str>,
    secret: Option<&str>,
) -> Result<AudioSourceConfig, String> {
    let norm = normalize_addon_base(base_url)?;
    let kind_norm = match kind.map(|s| s.trim().to_ascii_lowercase()).as_deref() {
        Some("subsonic") | Some("navidrome") => "subsonic",
        Some("jellyfin") => "jellyfin",
        _ => "addon",
    };
    let parsed = url::Url::parse(&norm).map_err(|e| e.to_string())?;
    let default_name = match kind_norm {
        "subsonic" => format!("Navidrome ({})", parsed.host_str().unwrap_or("Server")),
        "jellyfin" => format!("Jellyfin ({})", parsed.host_str().unwrap_or("Server")),
        _ => parsed.host_str().unwrap_or("Lossless Addon").to_string(),
    };
    let final_label = if label.trim().is_empty() {
        default_name
    } else {
        label.trim().to_string()
    };
    let ts = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis())
        .unwrap_or(1);
    let id = format!("{kind_norm}_{ts}");
    let priority = match kind_norm {
        "subsonic" | "jellyfin" => 5,
        _ => 10,
    };
    let auth = ServerAuth {
        username: username.unwrap_or("").trim().to_string(),
        secret: secret.unwrap_or("").trim().to_string(),
    };
    let auth_json = serde_json::to_string(&auth).unwrap_or_default();
    db.execute(
        "INSERT INTO audio_sources(id, kind, label, base_url, enabled, picked_quality, priority, auth_json)
         VALUES (?1, ?2, ?3, ?4, 1, ?5, ?6, ?7)",
        params![id, kind_norm, final_label, norm, picked_quality, priority, auth_json],
    )
    .map_err(|e| e.to_string())?;
    clear_upgrade_cache();
    Ok(AudioSourceConfig {
        id,
        kind: kind_norm.into(),
        label: final_label,
        base_url: norm,
        enabled: true,
        picked_quality,
        priority,
    })
}

pub fn toggle_source_db(db: &Connection, id: &str, enabled: bool) -> Result<Vec<AudioSourceConfig>, String> {
    if id == "builtin_youtube" {
        // YouTube Music stays enabled as safe primary catalog/fallback
        return list_sources(db);
    }
    db.execute(
        "UPDATE audio_sources SET enabled = ?1 WHERE id = ?2",
        params![if enabled { 1 } else { 0 }, id],
    )
    .map_err(|e| e.to_string())?;
    clear_upgrade_cache();
    list_sources(db)
}

pub fn remove_source_db(db: &Connection, id: &str) -> Result<Vec<AudioSourceConfig>, String> {
    if id.starts_with("builtin_") {
        return Err("Sumber bawaan tidak dapat dihapus.".into());
    }
    db.execute("DELETE FROM audio_sources WHERE id = ?1", [id])
        .map_err(|e| e.to_string())?;
    clear_upgrade_cache();
    list_sources(db)
}

fn subsonic_auth_params(username: &str, password: &str) -> (String, String) {
    let salt = format!(
        "sela{:x}",
        SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .map(|d| d.as_secs())
            .unwrap_or(42)
    );
    let token = format!("{:x}", md5::compute(format!("{password}{salt}")));
    let _ = username;
    (salt, token)
}

pub async fn test_source_health(
    base_url: &str,
    kind: Option<&str>,
    username: Option<&str>,
    secret: Option<&str>,
) -> Result<SourceHealthResult, String> {
    let base = normalize_addon_base(base_url)?;
    let kind_norm = match kind.map(|s| s.trim().to_ascii_lowercase()).as_deref() {
        Some("subsonic") | Some("navidrome") => "subsonic",
        Some("jellyfin") => "jellyfin",
        _ => "addon",
    };

    if kind_norm == "subsonic" {
        let user = username.unwrap_or("").trim();
        let pass = secret.unwrap_or("").trim();
        if user.is_empty() || pass.is_empty() {
            return Ok(SourceHealthResult {
                ok: false,
                name: "Navidrome / OpenSubsonic".into(),
                message: "Username dan password wajib diisi.".into(),
                qualities: Vec::new(),
            });
        }
        let (salt, token) = subsonic_auth_params(user, pass);
        let resp = HTTP
            .get(format!("{base}/rest/ping.view"))
            .query(&[
                ("u", user),
                ("t", token.as_str()),
                ("s", salt.as_str()),
                ("v", "1.16.1"),
                ("c", "Sela"),
                ("f", "json"),
            ])
            .timeout(Duration::from_secs(6))
            .send()
            .await;
        return match resp {
            Ok(r) if r.status().is_success() => {
                if let Ok(val) = r.json::<Value>().await {
                    let sr = &val["subsonic-response"];
                    if sr["status"].as_str() == Some("ok") {
                        let srv_name = sr["type"]
                            .as_str()
                            .unwrap_or("Navidrome / OpenSubsonic")
                            .to_string();
                        return Ok(SourceHealthResult {
                            ok: true,
                            name: srv_name,
                            message: "Terhubung · OpenSubsonic Lossless siap".into(),
                            qualities: vec!["FLAC / RAW".into()],
                        });
                    }
                    let err_msg = sr["error"]["message"]
                        .as_str()
                        .unwrap_or("Autentikasi ditolak")
                        .to_string();
                    return Ok(SourceHealthResult {
                        ok: false,
                        name: "Navidrome / OpenSubsonic".into(),
                        message: err_msg,
                        qualities: Vec::new(),
                    });
                }
                Ok(SourceHealthResult {
                    ok: false,
                    name: "Navidrome / OpenSubsonic".into(),
                    message: "Respons server bukan JSON Subsonic.".into(),
                    qualities: Vec::new(),
                })
            }
            Ok(r) => Ok(SourceHealthResult {
                ok: false,
                name: "Navidrome / OpenSubsonic".into(),
                message: format!("HTTP {}", r.status().as_u16()),
                qualities: Vec::new(),
            }),
            Err(e) => Ok(SourceHealthResult {
                ok: false,
                name: "Navidrome / OpenSubsonic".into(),
                message: format!("Gagal terhubung: {e}"),
                qualities: Vec::new(),
            }),
        };
    }

    if kind_norm == "jellyfin" {
        let api_key = secret.unwrap_or("").trim();
        let mut req = HTTP
            .get(format!("{base}/System/Info/Public"))
            .timeout(Duration::from_secs(6));
        if !api_key.is_empty() {
            req = req.header("X-Emby-Token", api_key);
        }
        return match req.send().await {
            Ok(r) if r.status().is_success() => {
                let name = r
                    .json::<Value>()
                    .await
                    .ok()
                    .and_then(|v| v["ServerName"].as_str().map(str::to_string))
                    .unwrap_or_else(|| "Jellyfin".into());
                if api_key.is_empty() {
                    return Ok(SourceHealthResult {
                        ok: false,
                        name,
                        message: "Server ditemukan, tapi API Key Jellyfin wajib diisi.".into(),
                        qualities: Vec::new(),
                    });
                }
                let auth_ok = HTTP
                    .get(format!("{base}/Items"))
                    .query(&[("Limit", "1"), ("IncludeItemTypes", "Audio"), ("Recursive", "true")])
                    .header("X-Emby-Token", api_key)
                    .timeout(Duration::from_secs(5))
                    .send()
                    .await
                    .map(|res| res.status().is_success())
                    .unwrap_or(false);
                Ok(SourceHealthResult {
                    ok: auth_ok,
                    name,
                    message: if auth_ok {
                        "Terhubung · Jellyfin Lossless siap".into()
                    } else {
                        "API Key Jellyfin ditolak (HTTP 401/403).".into()
                    },
                    qualities: if auth_ok { vec!["FLAC / Static".into()] } else { Vec::new() },
                })
            }
            Ok(r) => Ok(SourceHealthResult {
                ok: false,
                name: "Jellyfin".into(),
                message: format!("HTTP {}", r.status().as_u16()),
                qualities: Vec::new(),
            }),
            Err(e) => Ok(SourceHealthResult {
                ok: false,
                name: "Jellyfin".into(),
                message: format!("Gagal terhubung: {e}"),
                qualities: Vec::new(),
            }),
        };
    }

    let manifest_url = format!("{base}/manifest.json");
    let resp = HTTP.get(&manifest_url).send().await;
    if let Ok(r) = resp {
        if r.status().is_success() {
            if let Ok(val) = r.json::<Value>().await {
                let name = val["name"]
                    .as_str()
                    .filter(|s| !s.trim().is_empty())
                    .or_else(|| val["id"].as_str())
                    .unwrap_or("Addon Server")
                    .to_string();
                let mut qualities = Vec::new();
                if let Some(settings) = val["settings"].as_array() {
                    for s in settings {
                        if s["key"].as_str() == Some("quality") {
                            if let Some(opts) = s["options"].as_array() {
                                for o in opts {
                                    if let Some(v) = o["value"].as_str() {
                                        qualities.push(v.to_string());
                                    }
                                }
                            }
                        }
                    }
                }
                return Ok(SourceHealthResult {
                    ok: true,
                    name,
                    message: "Terhubung · Manifest valid".into(),
                    qualities,
                });
            }
        }
    }
    // Fallback probe: /search?q=test (compatible with addons without manifest.json)
    let probe_url = format!("{base}/search?q=test");
    match HTTP.get(&probe_url).send().await {
        Ok(r) if r.status().is_success() => {
            if let Ok(val) = r.json::<Value>().await {
                if val.get("tracks").and_then(Value::as_array).is_some() {
                    return Ok(SourceHealthResult {
                        ok: true,
                        name: base,
                        message: "Terhubung · Endpoint /search aktif".into(),
                        qualities: Vec::new(),
                    });
                }
            }
            Ok(SourceHealthResult {
                ok: false,
                name: base,
                message: "Server merespons tetapi bukan format addon Sela.".into(),
                qualities: Vec::new(),
            })
        }
        Ok(r) => Ok(SourceHealthResult {
            ok: false,
            name: base,
            message: format!("HTTP {}", r.status().as_u16()),
            qualities: Vec::new(),
        }),
        Err(e) => Ok(SourceHealthResult {
            ok: false,
            name: base,
            message: format!("Gagal terhubung: {e}"),
            qualities: Vec::new(),
        }),
    }
}

// ── Cross-Source Track Matcher ──────────────────────────────────────────────

fn normalize_text(raw: &str) -> String {
    let lower = raw.to_lowercase();
    let mut cleaned = String::with_capacity(lower.len());
    let mut depth = 0usize;
    for ch in lower.chars() {
        match ch {
            '(' | '[' => depth += 1,
            ')' | ']' => depth = depth.saturating_sub(1),
            c if depth == 0 => {
                if c.is_alphanumeric() || c.is_whitespace() {
                    cleaned.push(c);
                } else {
                    cleaned.push(' ');
                }
            }
            _ => {}
        }
    }
    cleaned
        .split_whitespace()
        .filter(|w| !matches!(*w, "official" | "video" | "audio" | "lyric" | "lyrics" | "mv" | "hd" | "hq" | "topic" | "vevo"))
        .collect::<Vec<_>>()
        .join(" ")
}

fn token_overlap(a: &str, b: &str) -> f64 {
    let ta: Vec<&str> = a.split_whitespace().collect();
    let tb: Vec<&str> = b.split_whitespace().collect();
    if ta.is_empty() || tb.is_empty() {
        return 0.0;
    }
    let hits = ta.iter().filter(|w| tb.contains(w)).count();
    (2.0 * hits as f64) / ((ta.len() + tb.len()) as f64)
}

fn score_candidate(
    target_title: &str,
    target_artist: &str,
    target_dur: Option<u32>,
    cand_title: &str,
    cand_artist: &str,
    cand_dur: Option<u32>,
) -> f64 {
    let nt = normalize_text(target_title);
    let na = normalize_text(target_artist);
    let ct = normalize_text(cand_title);
    let ca = normalize_text(cand_artist);
    if nt.is_empty() || ct.is_empty() {
        return 0.0;
    }

    // Reject karaoke / cover / slowed / remix mismatch unless explicitly requested
    let raw_t = target_title.to_lowercase();
    let raw_c = cand_title.to_lowercase();
    for tag in ["karaoke", "instrumental", "slowed", "sped up", "8d", "cover"] {
        if raw_c.contains(tag) && !raw_t.contains(tag) {
            return -10.0;
        }
    }

    let title_sim = if ct == nt {
        1.0
    } else if ct.contains(&nt) || nt.contains(&ct) {
        0.86
    } else {
        token_overlap(&nt, &ct)
    };
    if title_sim < 0.45 {
        return 0.0;
    }

    let artist_sim = if na.is_empty() {
        0.5
    } else if ca == na || ca.contains(&na) || na.contains(&ca) {
        1.0
    } else {
        token_overlap(&na, &ca)
    };
    if !na.is_empty() && artist_sim < 0.25 {
        return 0.0;
    }

    let mut score = title_sim * 60.0 + artist_sim * 35.0;
    if let (Some(td), Some(cd)) = (target_dur, cand_dur) {
        if td > 20 && cd > 20 {
            let diff = td.abs_diff(cd);
            if diff <= 3 {
                score += 15.0;
            } else if diff <= 7 {
                score += 8.0;
            } else if diff <= 15 {
                score -= 5.0;
            } else {
                return 0.0;
            }
        }
    }
    score
}

// ── BitChord-Compatible Addon Resolver ──────────────────────────────────────

fn detect_manifest(val: &Value, url: &str) -> Option<String> {
    for key in ["manifest", "mediaType", "mimeType", "format"] {
        if let Some(s) = val[key].as_str() {
            let l = s.to_lowercase();
            if l.contains("dash") || l.contains("mpd") {
                return Some("dash".into());
            }
            if l.contains("hls") || l.contains("m3u8") {
                return Some("hls".into());
            }
        }
    }
    let ul = url.to_lowercase();
    if ul.contains(".mpd") {
        return Some("dash".into());
    }
    if ul.contains(".m3u8") {
        return Some("hls".into());
    }
    None
}

fn is_lossless_meta(codec: &str, quality_text: &str, url: &str) -> bool {
    let combined = format!("{codec} {quality_text} {url}").to_lowercase();
    combined.contains("flac")
        || combined.contains("alac")
        || combined.contains("lossless")
        || combined.contains("hi_res")
        || combined.contains("hi-res")
        || combined.contains("wav")
        || combined.contains("pcm")
        || combined.contains("24-bit")
}

async fn resolve_via_addon(
    src: &AudioSourceConfig,
    title: &str,
    artist: &str,
    duration_sec: Option<u32>,
    want_lossless: bool,
) -> Option<ResolvedAudioStream> {
    let base = normalize_addon_base(&src.base_url).ok()?;
    let tier = if want_lossless {
        src.picked_quality.as_deref().unwrap_or("LOSSLESS")
    } else {
        "HIGH"
    };

    let clean_t = normalize_text(title);
    let clean_a = normalize_text(artist);
    let query = if clean_a.is_empty() {
        clean_t.clone()
    } else {
        format!("{clean_a} {clean_t}")
    };

    let mut search_url = url::Url::parse(&format!("{base}/search")).ok()?;
    {
        let mut qp = search_url.query_pairs_mut();
        qp.append_pair("q", &query);
        qp.append_pair("quality", tier);
        if !title.trim().is_empty() {
            qp.append_pair("title", title.trim());
        }
        if !artist.trim().is_empty() {
            qp.append_pair("artist", artist.trim());
        }
    }

    let search_val: Value = HTTP
        .get(search_url)
        .timeout(Duration::from_secs(7))
        .send()
        .await
        .ok()?
        .json()
        .await
        .ok()?;
    let tracks = search_val["tracks"].as_array()?;
    let mut best: Option<(f64, &Value)> = None;
    for tr in tracks.iter().take(12) {
        let ct = tr["title"].as_str().unwrap_or("");
        let ca = tr["artist"].as_str().unwrap_or("");
        let cd = tr["duration"].as_f64().map(|d| d.round() as u32);
        let mut sc = score_candidate(title, artist, duration_sec, ct, ca, cd);
        let qtext = format!(
            "{} {}",
            tr["audioQuality"].as_str().unwrap_or(""),
            tr["format"].as_str().unwrap_or("")
        );
        if want_lossless && is_lossless_meta("", &qtext, "") {
            sc += 8.0;
        }
        if sc >= 58.0 && best.map_or(true, |(bs, _)| sc > bs) {
            best = Some((sc, tr));
        }
    }

    let (_, chosen) = best?;
    let row_stream_url = chosen["streamURL"]
        .as_str()
        .map(str::trim)
        .filter(|s| s.starts_with("http://") || s.starts_with("https://"));

    let stream_val = if let Some(track_id) = chosen["id"].as_str().filter(|s| !s.is_empty()) {
        let mut stream_url = url::Url::parse(&base).ok()?;
        stream_url
            .path_segments_mut()
            .ok()?
            .push("stream")
            .push(track_id);
        stream_url.query_pairs_mut().append_pair("quality", tier);
        HTTP.get(stream_url)
            .timeout(Duration::from_secs(9))
            .send()
            .await
            .ok()
            .and_then(|r| if r.status().is_success() { Some(r) } else { None })
    } else {
        None
    };

    let json_stream: Option<Value> = match stream_val {
        Some(r) => r.json::<Value>().await.ok(),
        None => None,
    };

    let (final_url, meta_obj) = if let Some(ref sv) = json_stream {
        // Reject DRM-encrypted streams
        let encrypted = match sv.get("encrypted") {
            Some(Value::Bool(true)) => true,
            Some(Value::String(s)) => !s.is_empty() && !s.eq_ignore_ascii_case("false") && !s.eq_ignore_ascii_case("none"),
            _ => false,
        };
        if encrypted {
            return None;
        }
        let u = sv["url"]
            .as_str()
            .or_else(|| sv["streamURL"].as_str())
            .map(str::trim)
            .filter(|s| s.starts_with("http://") || s.starts_with("https://"))
            .map(str::to_string);
        match u {
            Some(url_str) => (url_str, sv),
            None => (row_stream_url?.to_string(), chosen),
        }
    } else {
        (row_stream_url?.to_string(), chosen)
    };

    let codec = meta_obj["codec"]
        .as_str()
        .or_else(|| meta_obj["fileCodec"].as_str())
        .or_else(|| meta_obj["format"].as_str())
        .unwrap_or("flac")
        .to_uppercase();
    let container = meta_obj["container"]
        .as_str()
        .or_else(|| meta_obj["containerFormat"].as_str())
        .unwrap_or(&codec)
        .to_lowercase();
    let quality_text = format!(
        "{} {} {} {}",
        meta_obj["quality"].as_str().unwrap_or(""),
        meta_obj["streamQuality"].as_str().unwrap_or(""),
        meta_obj["audioQuality"].as_str().unwrap_or(""),
        meta_obj["format"].as_str().unwrap_or("")
    );
    let lossless = is_lossless_meta(&codec, &quality_text, &final_url);
    if want_lossless && !lossless {
        // Only treat genuinely lossless streams as a lossless upgrade over YTM
        return None;
    }

    let raw_br = meta_obj["bitrate"].as_f64();
    let kbps = raw_br.map(|b| if b > 10_000.0 { (b / 1000.0).round() as u32 } else { b.round() as u32 });
    let sample_rate = meta_obj["sampleRate"].as_f64().map(|sr| {
        if sr < 1000.0 {
            (sr * 1000.0).round() as u32
        } else {
            sr.round() as u32
        }
    });
    let bit_depth = meta_obj["bitDepth"].as_f64().map(|b| b.round() as u8);
    let manifest = detect_manifest(meta_obj, &final_url);

    let quality_label = if lossless {
        match (bit_depth, sample_rate) {
            (Some(bd), Some(sr)) if bd >= 24 || sr > 48_000 => {
                format!("HI-RES LOSSLESS · {bd}-bit / {:.1} kHz", sr as f64 / 1000.0)
            }
            (Some(bd), Some(sr)) => {
                format!("LOSSLESS · {bd}-bit / {:.1} kHz", sr as f64 / 1000.0)
            }
            _ => format!("LOSSLESS · {codec}"),
        }
    } else if let Some(k) = kbps {
        format!("{codec} · {k} kbps")
    } else {
        codec.clone()
    };

    let mut headers = HashMap::new();
    if let Some(hmap) = meta_obj["headers"].as_object() {
        for (k, v) in hmap {
            if let Some(vs) = v.as_str() {
                headers.insert(k.clone(), vs.to_string());
            }
        }
    }

    Some(ResolvedAudioStream {
        url: final_url,
        source_id: src.id.clone(),
        source_name: src.label.clone(),
        source_kind: "addon".into(),
        codec,
        container,
        manifest,
        kbps,
        sample_rate,
        bit_depth,
        is_lossless: lossless,
        quality_label,
        headers,
        thumbnail: chosen["thumbnail"]
            .as_str()
            .or_else(|| chosen["cover"].as_str())
            .or_else(|| chosen["artwork"].as_str())
            .map(str::to_string),
    })
}

// ── Pure-Rust DES-ECB Decryption for JioSaavn 320 kbps AAC ─────────────────

const IP: [u8; 64] = [
    58,50,42,34,26,18,10,2, 60,52,44,36,28,20,12,4,
    62,54,46,38,30,22,14,6, 64,56,48,40,32,24,16,8,
    57,49,41,33,25,17,9,1,  59,51,43,35,27,19,11,3,
    61,53,45,37,29,21,13,5, 63,55,47,39,31,23,15,7,
];
const FP: [u8; 64] = [
    40,8,48,16,56,24,64,32, 39,7,47,15,55,23,63,31,
    38,6,46,14,54,22,62,30, 37,5,45,13,53,21,61,29,
    36,4,44,12,52,20,60,28, 35,3,43,11,51,19,59,27,
    34,2,42,10,50,18,58,26, 33,1,41,9,49,17,57,25,
];
const E_TAB: [u8; 48] = [
    32,1,2,3,4,5, 4,5,6,7,8,9, 8,9,10,11,12,13, 12,13,14,15,16,17,
    16,17,18,19,20,21, 20,21,22,23,24,25, 24,25,26,27,28,29, 28,29,30,31,32,1,
];
const P_TAB: [u8; 32] = [
    16,7,20,21,29,12,28,17, 1,15,23,26,5,18,31,10,
    2,8,24,14,32,27,3,9,    19,13,30,6,22,11,4,25,
];
const PC1: [u8; 56] = [
    57,49,41,33,25,17,9,  1,58,50,42,34,26,18,
    10,2,59,51,43,35,27,  19,11,3,60,52,44,36,
    63,55,47,39,31,23,15, 7,62,54,46,38,30,22,
    14,6,61,53,45,37,29,  21,13,5,28,20,12,4,
];
const PC2: [u8; 48] = [
    14,17,11,24,1,5,   3,28,15,6,21,10,
    23,19,12,4,26,8,   16,7,27,20,13,2,
    41,52,31,37,47,55, 30,40,51,45,33,48,
    44,49,39,56,34,53, 46,42,50,36,29,32,
];
const SHIFTS: [u32; 16] = [1,1,2,2,2,2,2,2,1,2,2,2,2,2,2,1];
const SBOX: [[[u8; 16]; 4]; 8] = [
    [[14,4,13,1,2,15,11,8,3,10,6,12,5,9,0,7],[0,15,7,4,14,2,13,1,10,6,12,11,9,5,3,8],[4,1,14,8,13,6,2,11,15,12,9,7,3,10,5,0],[15,12,8,2,4,9,1,7,5,11,3,14,10,0,6,13]],
    [[15,1,8,14,6,11,3,4,9,7,2,13,12,0,5,10],[3,13,4,7,15,2,8,14,12,0,1,10,6,9,11,5],[0,14,7,11,10,4,13,1,5,8,12,6,9,3,2,15],[13,8,10,1,3,15,4,2,11,6,7,12,0,5,14,9]],
    [[10,0,9,14,6,3,15,5,1,13,12,7,11,4,2,8],[13,7,0,9,3,4,6,10,2,8,5,14,12,11,15,1],[13,6,4,9,8,15,3,0,11,1,2,12,5,10,14,7],[1,10,13,0,6,9,8,7,4,15,14,3,11,5,2,12]],
    [[7,13,14,3,0,6,9,10,1,2,8,5,11,12,4,15],[13,8,11,5,6,15,0,3,4,7,2,12,1,10,14,9],[10,6,9,0,12,11,7,13,15,1,3,14,5,2,8,4],[3,15,0,6,10,1,13,8,9,4,5,11,12,7,2,14]],
    [[2,12,4,1,7,10,11,6,8,5,3,15,13,0,14,9],[14,11,2,12,4,7,13,1,5,0,15,10,3,9,8,6],[4,2,1,11,10,13,7,8,15,9,12,5,6,3,0,14],[11,8,12,7,1,14,2,13,6,15,0,9,10,4,5,3]],
    [[12,1,10,15,9,2,6,8,0,13,3,4,14,7,5,11],[10,15,4,2,7,12,9,5,6,1,13,14,0,11,3,8],[9,14,15,5,2,8,12,3,7,0,4,10,1,13,11,6],[4,3,2,12,9,5,15,10,11,14,1,7,6,0,8,13]],
    [[4,11,2,14,15,0,8,13,3,12,9,7,5,10,6,1],[13,0,11,7,4,9,1,10,14,3,5,12,2,15,8,6],[1,4,11,13,12,3,7,14,10,15,6,8,0,5,9,2],[6,11,13,8,1,4,10,7,9,5,0,15,14,2,3,12]],
    [[13,2,8,4,6,15,11,1,10,9,3,14,5,0,12,7],[1,15,13,8,10,3,7,4,12,5,6,11,0,14,9,2],[7,11,4,1,9,12,14,2,0,6,10,13,15,3,5,8],[2,1,14,7,4,10,8,13,15,12,9,0,3,5,6,11]],
];

fn permute(val: u64, table: &[u8], in_bits: u32) -> u64 {
    let mut out = 0u64;
    for &pos in table {
        let bit = (val >> (in_bits - pos as u32)) & 1;
        out = (out << 1) | bit;
    }
    out
}

fn des_subkeys(key_bytes: [u8; 8]) -> [u64; 16] {
    let k64 = u64::from_be_bytes(key_bytes);
    let k56 = permute(k64, &PC1, 64);
    let mut c = ((k56 >> 28) & 0x0FFF_FFFF) as u32;
    let mut d = (k56 & 0x0FFF_FFFF) as u32;
    let mut keys = [0u64; 16];
    for i in 0..16 {
        let s = SHIFTS[i];
        c = ((c << s) | (c >> (28 - s))) & 0x0FFF_FFFF;
        d = ((d << s) | (d >> (28 - s))) & 0x0FFF_FFFF;
        let cd = ((c as u64) << 28) | (d as u64);
        keys[i] = permute(cd, &PC2, 56);
    }
    keys
}

fn des_decrypt_block(block: [u8; 8], subkeys: &[u64; 16]) -> [u8; 8] {
    let b = permute(u64::from_be_bytes(block), &IP, 64);
    let mut l = (b >> 32) as u32;
    let mut r = (b & 0xFFFF_FFFF) as u32;
    for round in (0..16).rev() {
        let er = permute(r as u64, &E_TAB, 32) ^ subkeys[round];
        let mut s_out = 0u32;
        for s_idx in 0..8 {
            let chunk = ((er >> (42 - s_idx * 6)) & 0x3F) as usize;
            let row = ((chunk & 0x20) >> 4) | (chunk & 0x01);
            let col = (chunk >> 1) & 0x0F;
            s_out = (s_out << 4) | (SBOX[s_idx][row][col] as u32);
        }
        let f = permute(s_out as u64, &P_TAB, 32) as u32;
        let next_r = l ^ f;
        l = r;
        r = next_r;
    }
    let pre = ((r as u64) << 32) | (l as u64);
    permute(pre, &FP, 64).to_be_bytes()
}

fn b64_decode(input: &str) -> Option<Vec<u8>> {
    let mut out = Vec::with_capacity(input.len() * 3 / 4);
    let mut buf = 0u32;
    let mut bits = 0u32;
    for b in input.bytes() {
        let v = match b {
            b'A'..=b'Z' => b - b'A',
            b'a'..=b'z' => b - b'a' + 26,
            b'0'..=b'9' => b - b'0' + 52,
            b'+' | b'-' => 62,
            b'/' | b'_' => 63,
            b'=' | b'\n' | b'\r' | b' ' => continue,
            _ => return None,
        };
        buf = (buf << 6) | (v as u32);
        bits += 6;
        if bits >= 8 {
            bits -= 8;
            out.push(((buf >> bits) & 0xFF) as u8);
        }
    }
    Some(out)
}

fn decrypt_saavn_url(encrypted_b64: &str) -> Option<String> {
    let raw = b64_decode(encrypted_b64)?;
    if raw.is_empty() || raw.len() % 8 != 0 {
        return None;
    }
    let subkeys = des_subkeys(*b"38346591");
    let mut plain = Vec::with_capacity(raw.len());
    for chunk in raw.chunks_exact(8) {
        let mut blk = [0u8; 8];
        blk.copy_from_slice(chunk);
        plain.extend_from_slice(&des_decrypt_block(blk, &subkeys));
    }
    // Remove PKCS5 padding
    if let Some(&pad) = plain.last() {
        let p = pad as usize;
        if (1..=8).contains(&p) && plain.len() >= p && plain[plain.len() - p..].iter().all(|&x| x == pad) {
            plain.truncate(plain.len() - p);
        }
    }
    String::from_utf8(plain).ok().map(|s| s.trim().to_string())
}

fn select_saavn_320(decrypted: &str, supports_320: bool) -> Option<(String, u32)> {
    if decrypted.is_empty() {
        return None;
    }
    for (tag, rate) in [("_320.mp4", 320u32), ("_160.mp4", 160), ("_96.mp4", 96), ("_48.mp4", 48)] {
        if let Some(pos) = decrypted.find(tag) {
            if supports_320 {
                let mut upgraded = String::with_capacity(decrypted.len() + 2);
                upgraded.push_str(&decrypted[..pos]);
                upgraded.push_str("_320.mp4");
                upgraded.push_str(&decrypted[pos + tag.len()..]);
                return Some((upgraded, 320));
            }
            return Some((decrypted.to_string(), rate));
        }
    }
    Some((decrypted.to_string(), if supports_320 { 320 } else { 160 }))
}

async fn resolve_via_jiosaavn(
    src: &AudioSourceConfig,
    title: &str,
    artist: &str,
    duration_sec: Option<u32>,
) -> Option<ResolvedAudioStream> {
    let query = format!("{} {}", normalize_text(artist), normalize_text(title))
        .trim()
        .to_string();
    if query.is_empty() {
        return None;
    }
    let val: Value = HTTP
        .get("https://www.jiosaavn.com/api.php")
        .query(&[
            ("__call", "search.getResults"),
            ("_format", "json"),
            ("_marker", "0"),
            ("api_version", "4"),
            ("ctx", "android"),
            ("q", query.as_str()),
            ("p", "1"),
            ("n", "8"),
        ])
        .header("X-Forwarded-For", "49.36.0.1")
        .header("Accept-Language", "en-IN,en;q=0.9")
        .header("Cookie", "explicit_content=1")
        .timeout(Duration::from_secs(6))
        .send()
        .await
        .ok()?
        .json()
        .await
        .ok()?;

    let results = val["results"].as_array()?;
    let mut best: Option<(f64, &Value)> = None;
    for item in results {
        let ct = item["title"].as_str().unwrap_or("");
        let ca = item["more_info"]["artistMap"]["primary_artists"]
            .as_array()
            .map(|arr| {
                arr.iter()
                    .filter_map(|a| a["name"].as_str())
                    .collect::<Vec<_>>()
                    .join(", ")
            })
            .unwrap_or_default();
        let cd = item["more_info"]["duration"]
            .as_str()
            .and_then(|s| s.parse::<u32>().ok());
        let sc = score_candidate(title, artist, duration_sec, ct, &ca, cd);
        if sc >= 62.0 && best.map_or(true, |(bs, _)| sc > bs) {
            best = Some((sc, item));
        }
    }
    let (_, chosen) = best?;
    let enc = chosen["more_info"]["encrypted_media_url"].as_str()?;
    let supports_320 = chosen["more_info"]["320kbps"]
        .as_str()
        .map(|s| s.eq_ignore_ascii_case("true"))
        .unwrap_or(false);
    let decrypted = decrypt_saavn_url(enc)?;
    let (stream_url, kbps) = select_saavn_320(&decrypted, supports_320)?;
    if kbps <= 160 {
        // Don't downgrade YouTube's ~160kbps Opus
        return None;
    }

    Some(ResolvedAudioStream {
        url: stream_url,
        source_id: src.id.clone(),
        source_name: src.label.clone(),
        source_kind: "jiosaavn".into(),
        codec: "AAC".into(),
        container: "mp4".into(),
        manifest: None,
        kbps: Some(kbps),
        sample_rate: Some(44_100),
        bit_depth: Some(16),
        is_lossless: false,
        quality_label: format!("HI-FI · AAC {kbps} kbps"),
        headers: HashMap::new(),
        thumbnail: upgrade_saavn_image(chosen["image"].as_str()),
    })
}

fn is_lossless_suffix_or_codec(s: &str) -> bool {
    let l = s.to_ascii_lowercase();
    matches!(
        l.as_str(),
        "flac" | "alac" | "wav" | "aiff" | "aif" | "wv" | "wavpack" | "ape" | "dsf" | "dff"
    ) || l.contains("flac")
        || l.contains("alac")
        || l.contains("pcm")
}

async fn resolve_via_subsonic(
    src: &AudioSourceConfig,
    auth: &ServerAuth,
    title: &str,
    artist: &str,
    duration_sec: Option<u32>,
) -> Option<ResolvedAudioStream> {
    if src.base_url.trim().is_empty() || auth.username.is_empty() || auth.secret.is_empty() {
        return None;
    }
    let query = format!("{} {}", normalize_text(artist), normalize_text(title))
        .trim()
        .to_string();
    if query.is_empty() {
        return None;
    }
    let (salt, token) = subsonic_auth_params(&auth.username, &auth.secret);
    let val: Value = HTTP
        .get(format!("{}/rest/search3.view", src.base_url.trim_end_matches('/')))
        .query(&[
            ("u", auth.username.as_str()),
            ("t", token.as_str()),
            ("s", salt.as_str()),
            ("v", "1.16.1"),
            ("c", "Sela"),
            ("f", "json"),
            ("query", query.as_str()),
            ("songCount", "8"),
            ("albumCount", "0"),
            ("artistCount", "0"),
        ])
        .timeout(Duration::from_secs(3))
        .send()
        .await
        .ok()?
        .json()
        .await
        .ok()?;
    let songs = val["subsonic-response"]["searchResult3"]["song"].as_array()?;
    let mut best: Option<(f64, &Value)> = None;
    for song in songs {
        let ct = song["title"].as_str().unwrap_or("");
        let ca = song["artist"].as_str().unwrap_or("");
        let cd = song["duration"].as_u64().map(|v| v as u32);
        let sc = score_candidate(title, artist, duration_sec, ct, ca, cd);
        if sc >= 62.0 && best.map_or(true, |(bs, _)| sc > bs) {
            best = Some((sc, song));
        }
    }
    let (_, chosen) = best?;
    let song_id = chosen["id"].as_str()?.trim();
    if song_id.is_empty() {
        return None;
    }
    let suffix = chosen["suffix"].as_str().unwrap_or("flac").to_ascii_lowercase();
    let is_lossless = is_lossless_suffix_or_codec(&suffix);
    let kbps = chosen["bitRate"].as_u64().map(|v| v as u32).filter(|&v| v > 0);
    let sample_rate = chosen["samplingRate"]
        .as_u64()
        .map(|v| v as u32)
        .filter(|&v| v > 0)
        .or(Some(44_100));
    let bit_depth = chosen["bitDepth"]
        .as_u64()
        .map(|v| v as u8)
        .filter(|&v| v > 0)
        .or_else(|| if is_lossless { Some(16) } else { None });
    let codec = suffix.to_uppercase();

    let mut stream_url = url::Url::parse(&format!(
        "{}/rest/stream.view",
        src.base_url.trim_end_matches('/')
    ))
    .ok()?;
    stream_url
        .query_pairs_mut()
        .append_pair("id", song_id)
        .append_pair("u", &auth.username)
        .append_pair("t", &token)
        .append_pair("s", &salt)
        .append_pair("v", "1.16.1")
        .append_pair("c", "Sela")
        .append_pair("format", "raw");

    let quality_label = if is_lossless {
        match (bit_depth, sample_rate) {
            (Some(bd), Some(sr)) => {
                format!("LOSSLESS · {codec} {bd}-bit / {:.1} kHz", sr as f64 / 1000.0)
            }
            _ => format!("LOSSLESS · {codec}"),
        }
    } else if let Some(k) = kbps {
        format!("HI-FI · {codec} {k} kbps")
    } else {
        codec.clone()
    };

    Some(ResolvedAudioStream {
        url: stream_url.to_string(),
        source_id: src.id.clone(),
        source_name: src.label.clone(),
        source_kind: "subsonic".into(),
        codec,
        container: suffix,
        manifest: None,
        kbps,
        sample_rate,
        bit_depth,
        is_lossless,
        quality_label,
        headers: HashMap::new(),
        thumbnail: None,
    })
}

async fn resolve_via_jellyfin(
    src: &AudioSourceConfig,
    auth: &ServerAuth,
    title: &str,
    artist: &str,
    duration_sec: Option<u32>,
) -> Option<ResolvedAudioStream> {
    if src.base_url.trim().is_empty() || auth.secret.is_empty() {
        return None;
    }
    let query = format!("{} {}", normalize_text(artist), normalize_text(title))
        .trim()
        .to_string();
    if query.is_empty() {
        return None;
    }
    let base = src.base_url.trim_end_matches('/');
    let val: Value = HTTP
        .get(format!("{base}/Items"))
        .query(&[
            ("SearchTerm", query.as_str()),
            ("IncludeItemTypes", "Audio"),
            ("Recursive", "true"),
            ("Limit", "8"),
            ("Fields", "MediaSources"),
        ])
        .header("X-Emby-Token", auth.secret.as_str())
        .timeout(Duration::from_secs(3))
        .send()
        .await
        .ok()?
        .json()
        .await
        .ok()?;
    let items = val["Items"].as_array()?;
    let mut best: Option<(f64, &Value)> = None;
    for item in items {
        let ct = item["Name"].as_str().unwrap_or("");
        let ca = item["Artists"]
            .as_array()
            .map(|arr| {
                arr.iter()
                    .filter_map(Value::as_str)
                    .collect::<Vec<_>>()
                    .join(", ")
            })
            .filter(|s| !s.is_empty())
            .or_else(|| item["AlbumArtist"].as_str().map(str::to_string))
            .unwrap_or_default();
        let cd = item["RunTimeTicks"]
            .as_u64()
            .map(|t| (t / 10_000_000) as u32);
        let sc = score_candidate(title, artist, duration_sec, ct, &ca, cd);
        if sc >= 62.0 && best.map_or(true, |(bs, _)| sc > bs) {
            best = Some((sc, item));
        }
    }
    let (_, chosen) = best?;
    let item_id = chosen["Id"].as_str()?.trim();
    if item_id.is_empty() {
        return None;
    }
    let ms = chosen["MediaSources"].as_array().and_then(|a| a.first());
    let container = ms
        .and_then(|m| m["Container"].as_str())
        .unwrap_or("flac")
        .to_ascii_lowercase();
    let audio_stream = ms
        .and_then(|m| m["MediaStreams"].as_array())
        .and_then(|arr| arr.iter().find(|s| s["Type"].as_str() == Some("Audio")));
    let codec_raw = audio_stream
        .and_then(|s| s["Codec"].as_str())
        .unwrap_or(&container);
    let is_lossless =
        is_lossless_suffix_or_codec(codec_raw) || is_lossless_suffix_or_codec(&container);
    let kbps = audio_stream
        .and_then(|s| s["BitRate"].as_u64())
        .or_else(|| ms.and_then(|m| m["Bitrate"].as_u64()))
        .map(|b| (b / 1000) as u32)
        .filter(|&v| v > 0);
    let sample_rate = audio_stream
        .and_then(|s| s["SampleRate"].as_u64())
        .map(|v| v as u32)
        .filter(|&v| v > 0)
        .or(Some(44_100));
    let bit_depth = audio_stream
        .and_then(|s| s["BitDepth"].as_u64())
        .map(|v| v as u8)
        .filter(|&v| v > 0)
        .or_else(|| if is_lossless { Some(16) } else { None });
    let codec = codec_raw.to_uppercase();

    let mut stream_url = url::Url::parse(&format!("{base}/Audio/{item_id}/stream")).ok()?;
    stream_url
        .query_pairs_mut()
        .append_pair("static", "true")
        .append_pair("api_key", &auth.secret);

    let quality_label = if is_lossless {
        match (bit_depth, sample_rate) {
            (Some(bd), Some(sr)) => {
                format!("LOSSLESS · {codec} {bd}-bit / {:.1} kHz", sr as f64 / 1000.0)
            }
            _ => format!("LOSSLESS · {codec}"),
        }
    } else if let Some(k) = kbps {
        format!("HI-FI · {codec} {k} kbps")
    } else {
        codec.clone()
    };

    Some(ResolvedAudioStream {
        url: stream_url.to_string(),
        source_id: src.id.clone(),
        source_name: src.label.clone(),
        source_kind: "jellyfin".into(),
        codec,
        container,
        manifest: None,
        kbps,
        sample_rate,
        bit_depth,
        is_lossless,
        quality_label,
        headers: HashMap::new(),
        thumbnail: None,
    })
}

async fn resolve_via_archive(
    src: &AudioSourceConfig,
    title: &str,
    artist: &str,
    duration_sec: Option<u32>,
) -> Option<ResolvedAudioStream> {
    let clean_title = normalize_text(title);
    let clean_artist = normalize_text(artist);
    if clean_title.len() < 3 {
        return None;
    }
    let q = if clean_artist.len() >= 2 {
        format!(
            "title:(\"{clean_title}\") AND (creator:(\"{clean_artist}\") OR title:(\"{clean_artist}\")) AND mediatype:audio AND (format:Flac OR format:\"24bit Flac\")"
        )
    } else {
        format!(
            "title:(\"{clean_title}\") AND mediatype:audio AND (format:Flac OR format:\"24bit Flac\")"
        )
    };
    let val: Value = HTTP
        .get("https://archive.org/advancedsearch.php")
        .query(&[
            ("q", q.as_str()),
            ("fl[]", "identifier"),
            ("fl[]", "title"),
            ("fl[]", "creator"),
            ("rows", "3"),
            ("output", "json"),
        ])
        .timeout(Duration::from_millis(2400))
        .send()
        .await
        .ok()?
        .json()
        .await
        .ok()?;
    let docs = val["response"]["docs"].as_array()?;
    let identifier = docs
        .iter()
        .filter_map(|d| d["identifier"].as_str())
        .next()?;

    let meta: Value = HTTP
        .get(format!("https://archive.org/metadata/{identifier}/files"))
        .timeout(Duration::from_millis(2400))
        .send()
        .await
        .ok()?
        .json()
        .await
        .ok()?;
    let files = meta["result"].as_array()?;
    let mut best: Option<(f64, String, bool, Option<u32>)> = None;
    for f in files {
        let Some(name) = f["name"].as_str() else { continue };
        if !name.to_ascii_lowercase().ends_with(".flac") {
            continue;
        }
        if f["private"].as_bool() == Some(true)
            || f["private"]
                .as_str()
                .is_some_and(|s| s.eq_ignore_ascii_case("true"))
        {
            continue;
        }
        let fmt = f["format"].as_str().unwrap_or("");
        let is_24 = fmt.to_ascii_lowercase().contains("24bit");
        let ft = f["title"]
            .as_str()
            .filter(|s| !s.trim().is_empty())
            .unwrap_or(name);
        let fa = f["artist"]
            .as_str()
            .or_else(|| f["creator"].as_str())
            .unwrap_or(artist);
        let fd = f["length"]
            .as_str()
            .and_then(|s| s.parse::<f64>().ok())
            .map(|s| s.round() as u32);
        let sc = score_candidate(title, artist, duration_sec, ft, fa, fd);
        if sc >= 68.0 && best.as_ref().map_or(true, |(bs, _, _, _)| sc > *bs) {
            best = Some((sc, name.to_string(), is_24, fd));
        }
    }
    let (_, file_name, is_24, _) = best?;
    let mut dl = url::Url::parse("https://archive.org/download").ok()?;
    dl.path_segments_mut().ok()?.push(identifier);
    for seg in file_name.split('/') {
        if !seg.is_empty() {
            dl.path_segments_mut().ok()?.push(seg);
        }
    }
    // Verify file is publicly readable and resolve the final direct CDN URL so libmpv
    // skips the archive.org redirect hop and never opens a 401/403/404 FLAC silently.
    let probe_resp = HTTP
        .get(dl.as_str())
        .header("Range", "bytes=0-1")
        .timeout(Duration::from_millis(1800))
        .send()
        .await
        .ok()?;
    let code = probe_resp.status().as_u16();
    if code != 200 && code != 206 {
        return None;
    }
    let final_url = probe_resp.url().to_string();
    let bit_depth = if is_24 { 24 } else { 16 };
    let sample_rate = if is_24 { 96_000 } else { 44_100 };
    Some(ResolvedAudioStream {
        url: final_url,
        source_id: src.id.clone(),
        source_name: "Internet Archive".into(),
        source_kind: "archive".into(),
        codec: "FLAC".into(),
        container: "flac".into(),
        manifest: None,
        kbps: Some(if is_24 { 2100 } else { 950 }),
        sample_rate: Some(sample_rate),
        bit_depth: Some(bit_depth),
        is_lossless: true,
        quality_label: format!("LOSSLESS · Archive FLAC {bit_depth}-bit"),
        headers: HashMap::new(),
        thumbnail: None,
    })
}

async fn resolve_via_audius(
    src: &AudioSourceConfig,
    title: &str,
    artist: &str,
    duration_sec: Option<u32>,
) -> Option<ResolvedAudioStream> {
    let query = format!("{} {}", normalize_text(artist), normalize_text(title))
        .trim()
        .to_string();
    if query.len() < 3 {
        return None;
    }
    let val: Value = HTTP
        .get("https://api.audius.co/v1/tracks/search")
        .query(&[("query", query.as_str()), ("app_name", "Sela")])
        .timeout(Duration::from_millis(2400))
        .send()
        .await
        .ok()?
        .json()
        .await
        .ok()?;
    let tracks = val["data"].as_array()?;
    let mut best: Option<(f64, &Value)> = None;
    for item in tracks.iter().take(10) {
        if item["is_streamable"].as_bool() == Some(false) {
            continue;
        }
        let ct = item["title"].as_str().unwrap_or("");
        let ca = item["user"]["name"].as_str().unwrap_or("");
        let cd = item["duration"].as_u64().map(|v| v as u32);
        let sc = score_candidate(title, artist, duration_sec, ct, ca, cd);
        if sc >= 66.0 && best.map_or(true, |(bs, _)| sc > bs) {
            best = Some((sc, item));
        }
    }
    let (_, chosen) = best?;
    let track_id = chosen["id"].as_str()?.trim();
    if track_id.is_empty() {
        return None;
    }
    let thumb = chosen["artwork"]["480x480"]
        .as_str()
        .or_else(|| chosen["artwork"]["1000x1000"].as_str())
        .map(str::to_string);
    Some(ResolvedAudioStream {
        url: format!("https://api.audius.co/v1/tracks/{track_id}/stream?app_name=Sela"),
        source_id: src.id.clone(),
        source_name: "Audius".into(),
        source_kind: "audius".into(),
        codec: "MP3".into(),
        container: "mp3".into(),
        manifest: None,
        kbps: Some(320),
        sample_rate: Some(44_100),
        bit_depth: Some(16),
        is_lossless: false,
        quality_label: "HI-FI · Audius 320 kbps".into(),
        headers: HashMap::new(),
        thumbnail: thumb,
    })
}

static UPGRADE_CACHE: LazyLock<
    std::sync::Mutex<HashMap<(String, String, String), (std::time::Instant, Option<ResolvedAudioStream>)>>,
> = LazyLock::new(|| std::sync::Mutex::new(HashMap::new()));

/// Resolves the highest-priority stream above YouTube Music according to the user's configured sources
/// and active quality tier (`lossless` | `highest` | `high` | `standard` | `saver`).
/// Runs all enabled sources CONCURRENTLY so priority order is preserved:
///   1. Personal Lossless Servers (Navidrome / OpenSubsonic / Jellyfin) & BitChord Addons (FLAC/ALAC)
///   2. Internet Archive (True Lossless FLAC 16/24-bit)
///   3. JioSaavn (320 kbps AAC Hi-Fi)
///   4. Audius (320 kbps Hi-Fi)
/// Returns `None` if playback should use YouTube Music Opus directly.
pub async fn resolve_best_upgrade_core(
    title: String,
    artist: String,
    duration_sec: Option<u32>,
    quality_tier: String,
    store: &Store,
) -> Result<Option<ResolvedAudioStream>, String> {
    let tier = quality_tier.to_lowercase();
    if matches!(tier.as_str(), "standard" | "saver") {
        return Ok(None);
    }
    let want_lossless = matches!(tier.as_str(), "lossless" | "highest");
    let cache_key = (
        normalize_text(&title),
        normalize_text(&artist),
        if want_lossless { "lossless".into() } else { "high".into() },
    );
    if let Ok(mut map) = UPGRADE_CACHE.lock() {
        if let Some((at, hit)) = map.get(&cache_key) {
            if at.elapsed() < Duration::from_secs(10 * 60) {
                return Ok(hit.clone());
            }
            map.remove(&cache_key);
        }
    }

    let (sources, auth_map) = {
        let db = store.0.lock().map_err(|e| e.to_string())?;
        let list = list_sources(&db)?;
        let mut auths = HashMap::new();
        for s in &list {
            if matches!(s.kind.as_str(), "subsonic" | "jellyfin") {
                auths.insert(s.id.clone(), read_source_auth(&db, &s.id));
            }
        }
        (list, auths)
    };

    // Launch ALL enabled providers IN PARALLEL at t = 0 into a shared channel.
    // Instant-return policy:
    //   - Tier 1 (Navidrome/Jellyfin/Addon FLAC): wins immediately on arrival.
    //   - Tier 2 (Internet Archive FLAC): wins immediately if no Tier 1 is pending.
    //   - Tier 3 (JioSaavn 320k): wins immediately if no Tier 1 is pending (NEVER stalls on slow Archive.org!).
    //   - Tier 4 (Audius 320k): wins immediately if Tier 1 & Tier 3 finished with None.
    //   - If all fast providers (Tier 1/3/4) finish with None, give Archive.org at most 200ms
    //     before returning None so pre-buffered YouTube Opus plays instantly!
    let (tx, mut rx) = tokio::sync::mpsc::unbounded_channel::<(u8, Option<ResolvedAudioStream>)>();
    let mut handles = Vec::new();
    let mut pending_t1: usize = 0;
    let mut pending_t2: usize = 0;
    let mut pending_t3: usize = 0;
    let mut pending_t4: usize = 0;

    for src in sources.into_iter().filter(|s| s.enabled) {
        let t = title.clone();
        let a = artist.clone();
        let tx_c = tx.clone();
        match src.kind.as_str() {
            "subsonic" => {
                pending_t1 += 1;
                let auth = auth_map.get(&src.id).cloned().unwrap_or_default();
                handles.push(tokio::spawn(async move {
                    let res = resolve_via_subsonic(&src, &auth, &t, &a, duration_sec).await;
                    let _ = tx_c.send((1, res));
                }));
            }
            "jellyfin" => {
                pending_t1 += 1;
                let auth = auth_map.get(&src.id).cloned().unwrap_or_default();
                handles.push(tokio::spawn(async move {
                    let res = resolve_via_jellyfin(&src, &auth, &t, &a, duration_sec).await;
                    let _ = tx_c.send((1, res));
                }));
            }
            "addon" if want_lossless => {
                pending_t1 += 1;
                handles.push(tokio::spawn(async move {
                    let res = resolve_via_addon(&src, &t, &a, duration_sec, true).await;
                    let _ = tx_c.send((1, res));
                }));
            }
            "archive" if want_lossless => {
                pending_t2 += 1;
                handles.push(tokio::spawn(async move {
                    let res = resolve_via_archive(&src, &t, &a, duration_sec).await;
                    let _ = tx_c.send((2, res));
                }));
            }
            "jiosaavn" => {
                pending_t3 += 1;
                handles.push(tokio::spawn(async move {
                    let res = resolve_via_jiosaavn(&src, &t, &a, duration_sec).await;
                    let _ = tx_c.send((3, res));
                }));
            }
            "audius" => {
                pending_t4 += 1;
                handles.push(tokio::spawn(async move {
                    let res = resolve_via_audius(&src, &t, &a, duration_sec).await;
                    let _ = tx_c.send((4, res));
                }));
            }
            _ => {}
        }
    }
    drop(tx);

    let mut best_t1: Option<ResolvedAudioStream> = None;
    let mut best_t2: Option<ResolvedAudioStream> = None;
    let mut best_t3: Option<ResolvedAudioStream> = None;
    let mut best_t4: Option<ResolvedAudioStream> = None;
    let deadline = tokio::time::Instant::now() + Duration::from_millis(1800);

    loop {
        // Check if we already have an unbeatable winner without waiting on slower tiers
        if best_t1.is_some() {
            break;
        }
        if pending_t1 == 0 && (best_t2.is_some() || best_t3.is_some()) {
            break;
        }
        if pending_t1 == 0 && pending_t3 == 0 && best_t4.is_some() {
            break;
        }
        let total_pending = pending_t1 + pending_t2 + pending_t3 + pending_t4;
        if total_pending == 0 {
            break;
        }
        // If only Archive.org is still pending after all fast sources finished with None,
        // cap the extra wait at 200ms so YouTube Opus starts immediately.
        let step_deadline = if pending_t1 == 0 && pending_t3 == 0 && pending_t4 == 0 && pending_t2 > 0 {
            (tokio::time::Instant::now() + Duration::from_millis(200)).min(deadline)
        } else {
            deadline
        };
        let Ok(Some((tier_num, result))) = tokio::time::timeout_at(step_deadline, rx.recv()).await else {
            break;
        };
        match tier_num {
            1 => {
                pending_t1 = pending_t1.saturating_sub(1);
                if best_t1.is_none() && result.is_some() {
                    best_t1 = result;
                }
            }
            2 => {
                pending_t2 = pending_t2.saturating_sub(1);
                if best_t2.is_none() && result.is_some() {
                    best_t2 = result;
                }
            }
            3 => {
                pending_t3 = pending_t3.saturating_sub(1);
                if best_t3.is_none() && result.is_some() {
                    best_t3 = result;
                }
            }
            4 => {
                pending_t4 = pending_t4.saturating_sub(1);
                if best_t4.is_none() && result.is_some() {
                    best_t4 = result;
                }
            }
            _ => {}
        }
    }

    for h in handles {
        h.abort();
    }
    let chosen = best_t1.or(best_t2).or(best_t3).or(best_t4);

    if let Ok(mut map) = UPGRADE_CACHE.lock() {
        if map.len() > 256 {
            map.retain(|_, (at, _)| at.elapsed() < Duration::from_secs(10 * 60));
        }
        map.insert(cache_key, (std::time::Instant::now(), chosen.clone()));
    }
    Ok(chosen)
}

#[derive(Clone, Debug, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MultiSourceTrack {
    pub id: String,
    pub title: String,
    pub artist: String,
    pub album: Option<String>,
    pub thumbnail: Option<String>,
    pub duration_sec: Option<u32>,
    pub source_id: String,
    pub source_name: String,
    pub source_kind: String, // "addon" | "jiosaavn" | "youtube"
    pub quality_badge: Option<String>,
    pub is_lossless: bool,
    pub direct_url: Option<String>,
    pub codec: Option<String>,
    pub kbps: Option<u32>,
    pub sample_rate: Option<u32>,
    pub bit_depth: Option<u8>,
}

#[derive(Clone, Debug, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MultiSourceShelf {
    pub id: String,
    pub title: String,
    pub subtitle: String,
    pub source_kind: String,
    pub items: Vec<MultiSourceTrack>,
}

#[derive(Clone, Debug, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct StreamOption {
    pub id: String,
    pub source_id: String,
    pub source_name: String,
    pub source_kind: String, // "addon" | "jiosaavn" | "youtube"
    pub codec: String,
    pub kbps: Option<u32>,
    pub sample_rate: Option<u32>,
    pub bit_depth: Option<u8>,
    pub is_lossless: bool,
    pub quality_label: String,
    pub available: bool,
    pub note: Option<String>,
    pub url: Option<String>,
}

fn html_unescape_basic(s: &str) -> String {
    s.replace("&quot;", "\"")
        .replace("&#039;", "'")
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
}

fn upgrade_saavn_image(raw: Option<&str>) -> Option<String> {
    let u = raw?.trim();
    if u.is_empty() {
        return None;
    }
    let https = if let Some(rest) = u.strip_prefix("http://") {
        format!("https://{rest}")
    } else {
        u.to_string()
    };
    Some(
        https
            .replace("150x150", "500x500")
            .replace("50x50", "500x500"),
    )
}

fn extract_saavn_artist(item: &Value) -> String {
    if let Some(arr) = item["more_info"]["artistMap"]["primary_artists"].as_array() {
        let joined = arr
            .iter()
            .filter_map(|a| a["name"].as_str())
            .map(html_unescape_basic)
            .collect::<Vec<_>>()
            .join(", ");
        if !joined.is_empty() {
            return joined;
        }
    }
    if let Some(arr) = item["more_info"]["artistMap"]["artists"].as_array() {
        let joined = arr
            .iter()
            .filter_map(|a| a["name"].as_str())
            .map(html_unescape_basic)
            .take(3)
            .collect::<Vec<_>>()
            .join(", ");
        if !joined.is_empty() {
            return joined;
        }
    }
    item["subtitle"]
        .as_str()
        .or_else(|| item["more_info"]["music"].as_str())
        .map(html_unescape_basic)
        .unwrap_or_else(|| "JioSaavn".into())
}

fn parse_saavn_track(item: &Value) -> Option<MultiSourceTrack> {
    let raw_id = item["id"].as_str()?.trim();
    if raw_id.is_empty() {
        return None;
    }
    let title = html_unescape_basic(item["title"].as_str().unwrap_or("").trim());
    if title.is_empty() {
        return None;
    }
    let artist = extract_saavn_artist(item);
    let album = item["more_info"]["album"]
        .as_str()
        .map(|s| html_unescape_basic(s.trim()))
        .filter(|s| !s.is_empty());
    let thumbnail = upgrade_saavn_image(item["image"].as_str());
    let duration_sec = item["more_info"]["duration"]
        .as_str()
        .and_then(|s| s.parse::<u32>().ok())
        .or_else(|| item["more_info"]["duration"].as_u64().map(|v| v as u32));
    let enc = item["more_info"]["encrypted_media_url"].as_str().unwrap_or("");
    let supports_320 = item["more_info"]["320kbps"]
        .as_str()
        .map(|s| s.eq_ignore_ascii_case("true"))
        .unwrap_or(false);
    let (direct_url, kbps) = if !enc.is_empty() {
        match decrypt_saavn_url(enc).and_then(|d| select_saavn_320(&d, supports_320)) {
            Some((u, k)) => (Some(u), Some(k)),
            None => (None, None),
        }
    } else {
        (None, None)
    };
    let badge = match kbps {
        Some(k) if k >= 300 => Some("HI-FI 320k".into()),
        Some(k) => Some(format!("AAC {k}k")),
        None if supports_320 => Some("HI-FI 320k".into()),
        None => None,
    };
    Some(MultiSourceTrack {
        id: format!("saavn:{raw_id}"),
        title,
        artist,
        album,
        thumbnail,
        duration_sec,
        source_id: "builtin_jiosaavn".into(),
        source_name: "JioSaavn".into(),
        source_kind: "jiosaavn".into(),
        quality_badge: badge,
        is_lossless: false,
        direct_url,
        codec: Some("AAC".into()),
        kbps,
        sample_rate: Some(44_100),
        bit_depth: Some(16),
    })
}

async fn query_jiosaavn_tracks(query: &str, limit: usize) -> Vec<MultiSourceTrack> {
    let limit_str = limit.clamp(4, 24).to_string();
    let Ok(resp) = HTTP
        .get("https://www.jiosaavn.com/api.php")
        .query(&[
            ("__call", "search.getResults"),
            ("_format", "json"),
            ("_marker", "0"),
            ("api_version", "4"),
            ("ctx", "android"),
            ("q", query),
            ("p", "1"),
            ("n", limit_str.as_str()),
        ])
        .header("X-Forwarded-For", "49.36.0.1")
        .header("X-Real-IP", "49.36.0.1")
        .header("Accept-Language", "en-IN,en;q=0.9")
        .header("Cookie", "explicit_content=1")
        .timeout(Duration::from_secs(7))
        .send()
        .await
    else {
        return Vec::new();
    };
    let Ok(val) = resp.json::<Value>().await else {
        return Vec::new();
    };
    let Some(results) = val["results"].as_array() else {
        return Vec::new();
    };
    let mut tracks: Vec<MultiSourceTrack> = results
        .iter()
        .filter_map(parse_saavn_track)
        .filter(|t| t.direct_url.is_some())
        .collect();
    // Put 320 kbps Hi-Fi tracks first
    tracks.sort_by_key(|t| std::cmp::Reverse(t.kbps.unwrap_or(0)));
    tracks
}

pub async fn resolve_saavn_by_id(saavn_id: &str) -> Option<ResolvedAudioStream> {
    let clean_id = saavn_id.strip_prefix("saavn:").unwrap_or(saavn_id).trim();
    if clean_id.is_empty() {
        return None;
    }
    let val: Value = HTTP
        .get("https://www.jiosaavn.com/api.php")
        .query(&[
            ("__call", "song.getDetails"),
            ("_format", "json"),
            ("_marker", "0"),
            ("api_version", "4"),
            ("ctx", "android"),
            ("pids", clean_id),
        ])
        .header("X-Forwarded-For", "49.36.0.1")
        .header("X-Real-IP", "49.36.0.1")
        .header("Accept-Language", "en-IN,en;q=0.9")
        .header("Cookie", "explicit_content=1")
        .timeout(Duration::from_secs(7))
        .send()
        .await
        .ok()?
        .json()
        .await
        .ok()?;
    let song_val = val["songs"]
        .as_array()
        .and_then(|arr| arr.first())
        .or_else(|| val.get(clean_id))
        .or_else(|| val.as_object().and_then(|m| m.values().find(|v| v.is_object())))?;
    let enc = song_val["more_info"]["encrypted_media_url"].as_str()?;
    let supports_320 = song_val["more_info"]["320kbps"]
        .as_str()
        .map(|s| s.eq_ignore_ascii_case("true"))
        .unwrap_or(false);
    let decrypted = decrypt_saavn_url(enc)?;
    let (stream_url, kbps) = select_saavn_320(&decrypted, supports_320)?;
    Some(ResolvedAudioStream {
        url: stream_url,
        source_id: "builtin_jiosaavn".into(),
        source_name: "JioSaavn (320 kbps AAC)".into(),
        source_kind: "jiosaavn".into(),
        codec: "AAC".into(),
        container: "mp4".into(),
        manifest: None,
        kbps: Some(kbps),
        sample_rate: Some(44_100),
        bit_depth: Some(16),
        is_lossless: false,
        quality_label: if kbps >= 300 {
            format!("HI-FI · AAC {kbps} kbps")
        } else {
            format!("AAC · {kbps} kbps")
        },
        headers: HashMap::new(),
        thumbnail: upgrade_saavn_image(song_val["image"].as_str()),
    })
}

fn parse_addon_track(src: &AudioSourceConfig, tr: &Value) -> Option<MultiSourceTrack> {
    let raw_id = tr["id"].as_str()?.trim();
    let title = tr["title"].as_str()?.trim();
    if raw_id.is_empty() || title.is_empty() {
        return None;
    }
    let artist = tr["artist"]
        .as_str()
        .or_else(|| tr["artists"].as_str())
        .unwrap_or("Unknown Artist")
        .trim()
        .to_string();
    let album = tr["album"].as_str().map(|s| s.trim().to_string()).filter(|s| !s.is_empty());
    let thumbnail = tr["thumbnail"]
        .as_str()
        .or_else(|| tr["cover"].as_str())
        .or_else(|| tr["artwork"].as_str())
        .or_else(|| tr["image"].as_str())
        .map(|s| s.trim().to_string())
        .filter(|s| s.starts_with("http://") || s.starts_with("https://"));
    let duration_sec = tr["duration"].as_f64().map(|d| d.round() as u32);
    let codec = tr["codec"]
        .as_str()
        .or_else(|| tr["format"].as_str())
        .map(|s| s.to_uppercase());
    let qtext = format!(
        "{} {} {}",
        tr["audioQuality"].as_str().unwrap_or(""),
        tr["quality"].as_str().unwrap_or(""),
        codec.as_deref().unwrap_or("")
    );
    let direct_url = tr["streamURL"]
        .as_str()
        .or_else(|| tr["url"].as_str())
        .map(|s| s.trim().to_string())
        .filter(|s| s.starts_with("http://") || s.starts_with("https://"));
    let lossless = is_lossless_meta(
        codec.as_deref().unwrap_or(""),
        &qtext,
        direct_url.as_deref().unwrap_or(""),
    );
    let bit_depth = tr["bitDepth"].as_f64().map(|b| b.round() as u8);
    let sample_rate = tr["sampleRate"].as_f64().map(|sr| {
        if sr < 1000.0 {
            (sr * 1000.0).round() as u32
        } else {
            sr.round() as u32
        }
    });
    let kbps = tr["bitrate"]
        .as_f64()
        .map(|b| if b > 10_000.0 { (b / 1000.0).round() as u32 } else { b.round() as u32 });
    let badge = if lossless {
        if bit_depth.unwrap_or(0) >= 24 || sample_rate.unwrap_or(0) > 48_000 || qtext.to_lowercase().contains("hi_res") || qtext.to_lowercase().contains("hi-res") {
            Some("HI-RES LOSSLESS".into())
        } else {
            Some("LOSSLESS".into())
        }
    } else if let Some(k) = kbps {
        Some(format!("{} {k}k", codec.as_deref().unwrap_or("HI-FI")))
    } else {
        codec.clone()
    };
    Some(MultiSourceTrack {
        id: format!("addon:{}:{raw_id}", src.id),
        title: title.to_string(),
        artist,
        album,
        thumbnail,
        duration_sec,
        source_id: src.id.clone(),
        source_name: src.label.clone(),
        source_kind: "addon".into(),
        quality_badge: badge,
        is_lossless: lossless,
        direct_url,
        codec: codec.or_else(|| if lossless { Some("FLAC".into()) } else { None }),
        kbps,
        sample_rate,
        bit_depth,
    })
}

async fn query_addon_tracks(src: &AudioSourceConfig, query: &str) -> Vec<MultiSourceTrack> {
    let Ok(base) = normalize_addon_base(&src.base_url) else {
        return Vec::new();
    };
    let tier = src.picked_quality.as_deref().unwrap_or("LOSSLESS");
    let Ok(mut search_url) = url::Url::parse(&format!("{base}/search")) else {
        return Vec::new();
    };
    {
        let mut qp = search_url.query_pairs_mut();
        qp.append_pair("q", query);
        qp.append_pair("quality", tier);
    }
    let Ok(resp) = HTTP.get(search_url).timeout(Duration::from_secs(7)).send().await else {
        return Vec::new();
    };
    let Ok(val) = resp.json::<Value>().await else {
        return Vec::new();
    };
    let Some(tracks) = val["tracks"].as_array() else {
        return Vec::new();
    };
    tracks
        .iter()
        .take(18)
        .filter_map(|tr| parse_addon_track(src, tr))
        .collect()
}

pub async fn resolve_addon_by_id(
    store: &Store,
    full_id: &str,
) -> Option<ResolvedAudioStream> {
    let rest = full_id.strip_prefix("addon:")?;
    let (source_id, track_id) = rest.split_once(':')?;
    let src = {
        let db = store.0.lock().ok()?;
        list_sources(&db)
            .ok()?
            .into_iter()
            .find(|s| s.id == source_id)?
    };
    let base = normalize_addon_base(&src.base_url).ok()?;
    let tier = src.picked_quality.as_deref().unwrap_or("LOSSLESS");
    let mut stream_url = url::Url::parse(&base).ok()?;
    stream_url
        .path_segments_mut()
        .ok()?
        .push("stream")
        .push(track_id);
    stream_url.query_pairs_mut().append_pair("quality", tier);
    let resp = HTTP
        .get(stream_url)
        .timeout(Duration::from_secs(9))
        .send()
        .await
        .ok()?;
    if !resp.status().is_success() {
        return None;
    }
    let sv: Value = resp.json().await.ok()?;
    let encrypted = match sv.get("encrypted") {
        Some(Value::Bool(true)) => true,
        Some(Value::String(s)) => {
            !s.is_empty() && !s.eq_ignore_ascii_case("false") && !s.eq_ignore_ascii_case("none")
        }
        _ => false,
    };
    if encrypted {
        return None;
    }
    let final_url = sv["url"]
        .as_str()
        .or_else(|| sv["streamURL"].as_str())
        .map(str::trim)
        .filter(|s| s.starts_with("http://") || s.starts_with("https://"))?
        .to_string();
    let codec = sv["codec"]
        .as_str()
        .or_else(|| sv["fileCodec"].as_str())
        .or_else(|| sv["format"].as_str())
        .unwrap_or("FLAC")
        .to_uppercase();
    let container = sv["container"]
        .as_str()
        .or_else(|| sv["containerFormat"].as_str())
        .unwrap_or(&codec)
        .to_lowercase();
    let quality_text = format!(
        "{} {} {} {}",
        sv["quality"].as_str().unwrap_or(""),
        sv["streamQuality"].as_str().unwrap_or(""),
        sv["audioQuality"].as_str().unwrap_or(""),
        sv["format"].as_str().unwrap_or("")
    );
    let lossless = is_lossless_meta(&codec, &quality_text, &final_url);
    let kbps = sv["bitrate"]
        .as_f64()
        .map(|b| if b > 10_000.0 { (b / 1000.0).round() as u32 } else { b.round() as u32 });
    let sample_rate = sv["sampleRate"].as_f64().map(|sr| {
        if sr < 1000.0 {
            (sr * 1000.0).round() as u32
        } else {
            sr.round() as u32
        }
    });
    let bit_depth = sv["bitDepth"].as_f64().map(|b| b.round() as u8);
    let manifest = detect_manifest(&sv, &final_url);
    let quality_label = if lossless {
        match (bit_depth, sample_rate) {
            (Some(bd), Some(sr)) if bd >= 24 || sr > 48_000 => {
                format!("HI-RES LOSSLESS · {bd}-bit / {:.1} kHz", sr as f64 / 1000.0)
            }
            (Some(bd), Some(sr)) => {
                format!("LOSSLESS · {bd}-bit / {:.1} kHz", sr as f64 / 1000.0)
            }
            _ => format!("LOSSLESS · {codec}"),
        }
    } else if let Some(k) = kbps {
        format!("{codec} · {k} kbps")
    } else {
        codec.clone()
    };
    let mut headers = HashMap::new();
    if let Some(hmap) = sv["headers"].as_object() {
        for (k, v) in hmap {
            if let Some(vs) = v.as_str() {
                headers.insert(k.clone(), vs.to_string());
            }
        }
    }
    Some(ResolvedAudioStream {
        url: final_url,
        source_id: src.id,
        source_name: src.label,
        source_kind: "addon".into(),
        codec,
        container,
        manifest,
        kbps,
        sample_rate,
        bit_depth,
        is_lossless: lossless,
        quality_label,
        headers,
        thumbnail: sv["thumbnail"]
            .as_str()
            .or_else(|| sv["cover"].as_str())
            .or_else(|| sv["artwork"].as_str())
            .map(str::to_string),
    })
}

pub async fn source_home_feed_core(
    source_filter: &str,
    store: &Store,
) -> Result<Vec<MultiSourceShelf>, String> {
    let filter = source_filter.trim().to_lowercase();
    let sources = {
        let db = store.0.lock().map_err(|e| e.to_string())?;
        list_sources(&db)?
    };
    let mut shelves = Vec::new();

    let jiosaavn_enabled = sources
        .iter()
        .any(|s| s.kind == "jiosaavn" && s.enabled);

    // Put real Lossless Addon shelves first when enabled
    if filter == "addon" || filter == "all" {
        let addons: Vec<AudioSourceConfig> = sources
            .iter()
            .filter(|s| s.kind == "addon" && s.enabled)
            .cloned()
            .collect();
        for src in addons {
            let items = query_addon_tracks(&src, "top hits").await;
            if !items.is_empty() {
                shelves.push(MultiSourceShelf {
                    id: format!("addon-home-{}", src.id),
                    title: format!("{} · Lossless", src.label),
                    subtitle: "Katalog FLAC / Hi-Res Lossless langsung dari server addon".into(),
                    source_kind: "addon".into(),
                    items,
                });
            }
        }
    }

    if filter == "jiosaavn" || (filter == "all" && jiosaavn_enabled) {
        let h1 = tokio::spawn(query_jiosaavn_tracks("top global pop hits", 14));
        let h2 = tokio::spawn(query_jiosaavn_tracks("tulus mahalini hindia bernadya", 14));
        let pop_hits = h1.await.unwrap_or_default();
        let indo_hits = h2.await.unwrap_or_default();
        if !pop_hits.is_empty() {
            shelves.push(MultiSourceShelf {
                id: "saavn-trending".into(),
                title: "Hi-Fi 320k · Global & Pop".into(),
                subtitle: "Stream langsung 320 kbps AAC dari JioSaavn".into(),
                source_kind: "jiosaavn".into(),
                items: pop_hits,
            });
        }
        if !indo_hits.is_empty() {
            shelves.push(MultiSourceShelf {
                id: "saavn-indo".into(),
                title: "Hi-Fi 320k · Pilihan Populer".into(),
                subtitle: "Pilihan lagu populer kualitas 320 kbps dari JioSaavn".into(),
                source_kind: "jiosaavn".into(),
                items: indo_hits,
            });
        }
    }

    Ok(shelves)
}

pub async fn search_multi_source_core(
    query: &str,
    source_filter: &str,
    store: &Store,
) -> Result<Vec<MultiSourceTrack>, String> {
    let q = query.trim();
    if q.is_empty() {
        return Ok(Vec::new());
    }
    let filter = source_filter.trim().to_lowercase();
    let sources = {
        let db = store.0.lock().map_err(|e| e.to_string())?;
        list_sources(&db)?
    };
    let mut results = Vec::new();

    if filter == "all" || filter == "addon" {
        let addons: Vec<AudioSourceConfig> = sources
            .iter()
            .filter(|s| s.kind == "addon" && s.enabled)
            .cloned()
            .collect();
        for src in addons {
            let mut items = query_addon_tracks(&src, q).await;
            results.append(&mut items);
        }
    }

    let jiosaavn_enabled = sources
        .iter()
        .any(|s| s.kind == "jiosaavn" && s.enabled);

    if filter == "jiosaavn" || (filter == "all" && jiosaavn_enabled) {
        let mut saavn_items = query_jiosaavn_tracks(q, 18).await;
        results.append(&mut saavn_items);
    }

    Ok(results)
}

pub async fn list_track_stream_options_core(
    title: &str,
    artist: &str,
    duration_sec: Option<u32>,
    video_id: Option<&str>,
    store: &Store,
) -> Result<Vec<StreamOption>, String> {
    let mut options = Vec::new();

    // 1. Probe all configured personal/addon servers + built-in Archive/JioSaavn/Audius in parallel
    let (sources_all, auth_map) = {
        let db = store.0.lock().map_err(|e| e.to_string())?;
        let list = list_sources(&db)?;
        let mut auths = HashMap::new();
        for s in &list {
            if matches!(s.kind.as_str(), "subsonic" | "jellyfin") {
                auths.insert(s.id.clone(), read_source_auth(&db, &s.id));
            }
        }
        (list, auths)
    };
    let custom_servers: Vec<AudioSourceConfig> = sources_all
        .iter()
        .filter(|s| matches!(s.kind.as_str(), "addon" | "subsonic" | "jellyfin"))
        .cloned()
        .collect();
    let archive_src = sources_all
        .iter()
        .find(|s| s.kind == "archive")
        .cloned();
    let audius_src = sources_all
        .iter()
        .find(|s| s.kind == "audius")
        .cloned();
    let saavn_src = sources_all
        .iter()
        .find(|s| s.kind == "jiosaavn")
        .cloned()
        .unwrap_or(AudioSourceConfig {
            id: "builtin_jiosaavn".into(),
            kind: "jiosaavn".into(),
            label: "JioSaavn (320 kbps AAC)".into(),
            base_url: String::new(),
            enabled: true,
            picked_quality: Some("320".into()),
            priority: 80,
        });

    let title_a = title.to_string();
    let artist_a = artist.to_string();
    let addon_task = tokio::spawn(async move {
        let mut found = Vec::new();
        for src in &custom_servers {
            let resolved = match src.kind.as_str() {
                "subsonic" => {
                    let auth = auth_map.get(&src.id).cloned().unwrap_or_default();
                    resolve_via_subsonic(src, &auth, &title_a, &artist_a, duration_sec).await
                }
                "jellyfin" => {
                    let auth = auth_map.get(&src.id).cloned().unwrap_or_default();
                    resolve_via_jellyfin(src, &auth, &title_a, &artist_a, duration_sec).await
                }
                _ => match resolve_via_addon(src, &title_a, &artist_a, duration_sec, true).await {
                    Some(s) => Some(s),
                    None => resolve_via_addon(src, &title_a, &artist_a, duration_sec, false).await,
                },
            };
            if let Some(s) = resolved {
                found.push(StreamOption {
                    id: format!("opt_{}", s.source_id),
                    source_id: s.source_id,
                    source_name: s.source_name,
                    source_kind: s.source_kind,
                    codec: s.codec,
                    kbps: s.kbps,
                    sample_rate: s.sample_rate,
                    bit_depth: s.bit_depth,
                    is_lossless: s.is_lossless,
                    quality_label: s.quality_label,
                    available: true,
                    note: None,
                    url: Some(s.url),
                });
            }
        }
        found
    });

    let title_ia = title.to_string();
    let artist_ia = artist.to_string();
    let archive_task = tokio::spawn(async move {
        let src = archive_src?;
        if !src.enabled {
            return None;
        }
        resolve_via_archive(&src, &title_ia, &artist_ia, duration_sec).await
    });

    let title_au = title.to_string();
    let artist_au = artist.to_string();
    let audius_task = tokio::spawn(async move {
        let src = audius_src?;
        if !src.enabled {
            return None;
        }
        resolve_via_audius(&src, &title_au, &artist_au, duration_sec).await
    });

    let title_s = title.to_string();
    let artist_s = artist.to_string();
    let vid_s = video_id.map(str::to_string);
    let saavn_task = tokio::spawn(async move {
        if let Some(ref vid) = vid_s {
            if vid.starts_with("saavn:") {
                if let Some(s) = resolve_saavn_by_id(vid).await {
                    return Some(s);
                }
            }
        }
        resolve_via_jiosaavn(&saavn_src, &title_s, &artist_s, duration_sec).await
    });

    let mut addon_opts = addon_task.await.unwrap_or_default();
    let archive_opt = archive_task.await.unwrap_or(None);
    let saavn_opt = saavn_task.await.unwrap_or(None);
    let audius_opt = audius_task.await.unwrap_or(None);
    options.append(&mut addon_opts);

    if let Some(s) = archive_opt {
        options.push(StreamOption {
            id: "opt_archive".into(),
            source_id: s.source_id,
            source_name: "Internet Archive".into(),
            source_kind: "archive".into(),
            codec: s.codec,
            kbps: s.kbps,
            sample_rate: s.sample_rate,
            bit_depth: s.bit_depth,
            is_lossless: true,
            quality_label: s.quality_label,
            available: true,
            note: Some("True Lossless FLAC".into()),
            url: Some(s.url),
        });
    }

    if let Some(s) = saavn_opt {
        options.push(StreamOption {
            id: "opt_jiosaavn".into(),
            source_id: s.source_id,
            source_name: "JioSaavn".into(),
            source_kind: "jiosaavn".into(),
            codec: s.codec,
            kbps: s.kbps,
            sample_rate: s.sample_rate,
            bit_depth: s.bit_depth,
            is_lossless: false,
            quality_label: s.quality_label,
            available: true,
            note: Some("320 kbps AAC Hi-Fi".into()),
            url: Some(s.url),
        });
    } else {
        options.push(StreamOption {
            id: "opt_jiosaavn_na".into(),
            source_id: "builtin_jiosaavn".into(),
            source_name: "JioSaavn".into(),
            source_kind: "jiosaavn".into(),
            codec: "AAC".into(),
            kbps: Some(320),
            sample_rate: Some(44_100),
            bit_depth: Some(16),
            is_lossless: false,
            quality_label: "Tidak tersedia di JioSaavn".into(),
            available: false,
            note: None,
            url: None,
        });
    }

    if let Some(s) = audius_opt {
        options.push(StreamOption {
            id: "opt_audius".into(),
            source_id: s.source_id,
            source_name: "Audius".into(),
            source_kind: "audius".into(),
            codec: s.codec,
            kbps: s.kbps,
            sample_rate: s.sample_rate,
            bit_depth: s.bit_depth,
            is_lossless: false,
            quality_label: s.quality_label,
            available: true,
            note: Some("320 kbps Hi-Fi".into()),
            url: Some(s.url),
        });
    }

    // 3. YouTube Music option (always available if video_id is a valid YT ID or searchable)
    let is_yt_id = video_id
        .map(|v| v.len() == 11 && v.bytes().all(|b| b.is_ascii_alphanumeric() || b == b'_' || b == b'-'))
        .unwrap_or(false);
    options.push(StreamOption {
        id: "opt_youtube".into(),
        source_id: "builtin_youtube".into(),
        source_name: "YouTube Music".into(),
        source_kind: "youtube".into(),
        codec: "OPUS".into(),
        kbps: Some(160),
        sample_rate: Some(48_000),
        bit_depth: None,
        is_lossless: false,
        quality_label: "Standard · Opus ~160 kbps".into(),
        available: is_yt_id || !title.trim().is_empty(),
        note: None,
        url: None,
    });

    Ok(options)
}

pub async fn related_tracks_for_external(
    seed: &crate::library::Track,
    store: &Store,
) -> Vec<crate::library::Track> {
    let mut out = Vec::new();
    let mut seen = std::collections::HashSet::new();
    seen.insert(seed.id.clone());

    if let Some(raw_id) = seed.id.strip_prefix("saavn:") {
        // 1. JioSaavn native recommendations endpoint
        if let Ok(resp) = HTTP
            .get("https://www.jiosaavn.com/api.php")
            .query(&[
                ("__call", "reco.getreco"),
                ("_format", "json"),
                ("_marker", "0"),
                ("api_version", "4"),
                ("ctx", "android"),
                ("pid", raw_id),
            ])
            .header("X-Forwarded-For", "49.36.0.1")
            .header("X-Real-IP", "49.36.0.1")
            .header("Accept-Language", "en-IN,en;q=0.9")
            .header("Cookie", "explicit_content=1")
            .timeout(Duration::from_secs(6))
            .send()
            .await
        {
            if let Ok(val) = resp.json::<Value>().await {
                if let Some(arr) = val.as_array() {
                    for item in arr {
                        if let Some(ms) = parse_saavn_track(item) {
                            if ms.direct_url.is_some() && seen.insert(ms.id.clone()) {
                                out.push(crate::library::Track {
                                    id: ms.id,
                                    title: ms.title,
                                    channel: Some(ms.artist),
                                });
                            }
                        }
                    }
                }
            }
        }
        // 2. Supplement with artist / title search on JioSaavn for continuous Hi-Fi autoplay
        if out.len() < 8 {
            let query = seed
                .channel
                .as_deref()
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .unwrap_or(&seed.title);
            for ms in query_jiosaavn_tracks(query, 16).await {
                if seen.insert(ms.id.clone()) {
                    out.push(crate::library::Track {
                        id: ms.id,
                        title: ms.title,
                        channel: Some(ms.artist),
                    });
                }
            }
        }
    } else if let Some(rest) = seed.id.strip_prefix("addon:") {
        if let Some((src_id, _)) = rest.split_once(':') {
            let src_opt = store
                .0
                .lock()
                .ok()
                .and_then(|db| list_sources(&db).ok())
                .and_then(|list| list.into_iter().find(|s| s.id == src_id));
            if let Some(src) = src_opt {
                let query = seed
                    .channel
                    .as_deref()
                    .map(str::trim)
                    .filter(|s| !s.is_empty())
                    .unwrap_or(&seed.title);
                for ms in query_addon_tracks(&src, query).await {
                    if seen.insert(ms.id.clone()) {
                        out.push(crate::library::Track {
                            id: ms.id,
                            title: ms.title,
                            channel: Some(ms.artist),
                        });
                    }
                }
            }
        }
    }
    out
}

pub async fn find_yt_video_id_for_track(title: &str, artist: &str) -> Option<String> {
    let query = format!("{} {}", artist.trim(), title.trim()).trim().to_string();
    if query.is_empty() {
        return None;
    }
    let body = serde_json::json!({
        "context": {
            "client": {
                "clientName": "WEB_REMIX",
                "clientVersion": "1.20260401.01.00",
                "hl": "en",
                "gl": "US"
            }
        },
        "query": query,
        "params": "EgWKAQIIAWoKEAoQAxAEEAkQBQ%3D%3D"
    });
    let val: Value = HTTP
        .post("https://music.youtube.com/youtubei/v1/search?prettyPrint=false")
        .header("Origin", "https://music.youtube.com")
        .header("Referer", "https://music.youtube.com/")
        .json(&body)
        .timeout(Duration::from_secs(7))
        .send()
        .await
        .ok()?
        .json()
        .await
        .ok()?;
    fn find_first_vid(v: &Value) -> Option<String> {
        match v {
            Value::Object(map) => {
                if let Some(vid) = map.get("videoId").and_then(Value::as_str) {
                    if is_yt_video_id(vid) {
                        return Some(vid.to_string());
                    }
                }
                for child in map.values() {
                    if let Some(found) = find_first_vid(child) {
                        return Some(found);
                    }
                }
                None
            }
            Value::Array(arr) => {
                for item in arr {
                    if let Some(found) = find_first_vid(item) {
                        return Some(found);
                    }
                }
                None
            }
            _ => None,
        }
    }
    find_first_vid(&val)
}

// ── Tauri Commands ──────────────────────────────────────────────────────────

#[tauri::command]
pub fn list_audio_sources(store: tauri::State<Store>) -> Result<Vec<AudioSourceConfig>, String> {
    let db = store.0.lock().map_err(|e| e.to_string())?;
    list_sources(&db)
}

#[tauri::command]
pub fn add_addon_source(
    label: String,
    base_url: String,
    picked_quality: Option<String>,
    kind: Option<String>,
    username: Option<String>,
    secret: Option<String>,
    store: tauri::State<Store>,
) -> Result<AudioSourceConfig, String> {
    let db = store.0.lock().map_err(|e| e.to_string())?;
    add_server_source_db(
        &db,
        &label,
        &base_url,
        picked_quality,
        kind.as_deref(),
        username.as_deref(),
        secret.as_deref(),
    )
}

#[tauri::command]
pub fn toggle_audio_source(
    id: String,
    enabled: bool,
    store: tauri::State<Store>,
) -> Result<Vec<AudioSourceConfig>, String> {
    let db = store.0.lock().map_err(|e| e.to_string())?;
    toggle_source_db(&db, &id, enabled)
}

#[tauri::command]
pub fn remove_audio_source(
    id: String,
    store: tauri::State<Store>,
) -> Result<Vec<AudioSourceConfig>, String> {
    let db = store.0.lock().map_err(|e| e.to_string())?;
    remove_source_db(&db, &id)
}

#[tauri::command]
pub async fn test_audio_source(
    base_url: String,
    kind: Option<String>,
    username: Option<String>,
    secret: Option<String>,
) -> Result<SourceHealthResult, String> {
    test_source_health(
        &base_url,
        kind.as_deref(),
        username.as_deref(),
        secret.as_deref(),
    )
    .await
}

#[tauri::command]
pub async fn resolve_lossless_stream(
    title: String,
    artist: String,
    duration_sec: Option<u32>,
    quality_tier: Option<String>,
    store: tauri::State<'_, Store>,
) -> Result<Option<ResolvedAudioStream>, String> {
    resolve_best_upgrade_core(
        title,
        artist,
        duration_sec,
        quality_tier.unwrap_or_else(|| "lossless".into()),
        &store,
    )
    .await
}

#[tauri::command]
pub async fn source_home_feed(
    source_filter: String,
    store: tauri::State<'_, Store>,
) -> Result<Vec<MultiSourceShelf>, String> {
    source_home_feed_core(&source_filter, &store).await
}

#[tauri::command]
pub async fn search_multi_source(
    query: String,
    source_filter: String,
    store: tauri::State<'_, Store>,
) -> Result<Vec<MultiSourceTrack>, String> {
    search_multi_source_core(&query, &source_filter, &store).await
}

#[tauri::command]
pub async fn list_track_stream_options(
    title: String,
    artist: String,
    duration_sec: Option<u32>,
    video_id: Option<String>,
    store: tauri::State<'_, Store>,
) -> Result<Vec<StreamOption>, String> {
    list_track_stream_options_core(
        &title,
        &artist,
        duration_sec,
        video_id.as_deref(),
        &store,
    )
    .await
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn initializes_all_builtin_sources_in_strict_priority_order() {
        let db = Connection::open_in_memory().unwrap();
        initialize(&db).unwrap();
        let list = list_sources(&db).unwrap();
        let ids: Vec<&str> = list.iter().map(|s| s.id.as_str()).collect();
        assert_eq!(
            ids,
            vec![
                "builtin_archive",
                "builtin_jiosaavn",
                "builtin_audius",
                "builtin_youtube"
            ]
        );
    }

    #[test]
    fn stores_subsonic_and_jellyfin_servers_with_private_auth_and_top_priority() {
        let db = Connection::open_in_memory().unwrap();
        initialize(&db).unwrap();
        let sub = add_server_source_db(
            &db,
            "My Navidrome",
            "https://music.example.com/",
            None,
            Some("subsonic"),
            Some("ferdy"),
            Some("s3cr3t"),
        )
        .unwrap();
        assert_eq!(sub.kind, "subsonic");
        assert_eq!(sub.priority, 5);
        let auth = read_source_auth(&db, &sub.id);
        assert_eq!(auth.username, "ferdy");
        assert_eq!(auth.secret, "s3cr3t");

        let jf = add_server_source_db(
            &db,
            "",
            "http://192.168.1.10:8096",
            None,
            Some("jellyfin"),
            None,
            Some("jf-api-key"),
        )
        .unwrap();
        assert_eq!(jf.kind, "jellyfin");
        assert!(jf.label.starts_with("Jellyfin"));
        let list = list_sources(&db).unwrap();
        assert!(matches!(list[0].kind.as_str(), "subsonic" | "jellyfin"));
    }
}
