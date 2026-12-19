//! Optional YouTube Music account login & library sync (Desktop).
//! Opens a dedicated WebView sign-in window, captures `.youtube.com` cookies once
//! redirected to `music.youtube.com`, authenticates InnerTube with `SAPISIDHASH`,
//! and syncs Liked Songs & Playlists into Sela's local SQLite library.

use crate::{library::Track, Store};
use rusqlite::{params, Connection, OptionalExtension};
use serde::Serialize;
use serde_json::{json, Value};
#[cfg(not(target_os = "android"))]
use std::collections::BTreeMap;
use std::sync::OnceLock;
use std::time::{Duration, SystemTime, UNIX_EPOCH};
use tauri::{AppHandle, Emitter, Manager};
#[cfg(not(target_os = "android"))]
use tauri::{WebviewUrl, WebviewWindowBuilder};

#[cfg(not(target_os = "android"))]
const LOGIN_LABEL: &str = "sela-ytm-login";
#[cfg(not(target_os = "android"))]
const LOGIN_URL: &str =
    "https://accounts.google.com/ServiceLogin?service=youtube&passive=false&continue=https://music.youtube.com/";
const YTM_ORIGIN: &str = "https://music.youtube.com";
const YTM_UA: &str = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Safari/537.36";

#[derive(Clone, Debug, Serialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct YtmAccountStatus {
    pub connected: bool,
    pub name: Option<String>,
    pub handle: Option<String>,
    pub avatar: Option<String>,
    pub synced_at: Option<i64>,
}

#[derive(Clone, Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct YtmSyncSummary {
    pub liked_synced: usize,
    pub playlists_synced: usize,
    pub tracks_synced: usize,
}

#[derive(Clone, Default)]
pub struct YtmHomeFeed {
    pub quick_picks: Vec<Track>,
    pub listen_again: Vec<Track>,
    pub shelves: Vec<(String, Vec<Track>)>,
}

pub fn initialize(db: &Connection) -> rusqlite::Result<()> {
    db.execute_batch(
        "CREATE TABLE IF NOT EXISTS ytm_account (
            id INTEGER PRIMARY KEY CHECK(id=1),
            name TEXT,
            handle TEXT,
            avatar TEXT,
            cookie TEXT NOT NULL,
            synced_at INTEGER,
            authuser TEXT NOT NULL DEFAULT '0'
        );",
    )?;
    let _ = db.execute(
        "ALTER TABLE ytm_account ADD COLUMN authuser TEXT NOT NULL DEFAULT '0'",
        [],
    );
    Ok(())
}

fn http_client() -> &'static reqwest::Client {
    static CLIENT: OnceLock<reqwest::Client> = OnceLock::new();
    CLIENT.get_or_init(|| {
        reqwest::Client::builder()
            .timeout(Duration::from_secs(20))
            .user_agent(YTM_UA)
            .build()
            .unwrap_or_else(|_| reqwest::Client::new())
    })
}

/// Pure-Rust SHA-1 (FIPS 180-4) solely for YouTube InnerTube `SAPISIDHASH` header.
fn sha1_hex(input: &[u8]) -> String {
    let mut h: [u32; 5] = [0x67452301, 0xEFCDAB89, 0x98BADCFE, 0x10325476, 0xC3D2E1F0];
    let bit_len = (input.len() as u64).wrapping_mul(8);
    let mut msg = Vec::with_capacity(input.len() + 72);
    msg.extend_from_slice(input);
    msg.push(0x80);
    while msg.len() % 64 != 56 {
        msg.push(0);
    }
    msg.extend_from_slice(&bit_len.to_be_bytes());

    for chunk in msg.chunks_exact(64) {
        let mut w = [0u32; 80];
        for i in 0..16 {
            w[i] = u32::from_be_bytes([
                chunk[i * 4],
                chunk[i * 4 + 1],
                chunk[i * 4 + 2],
                chunk[i * 4 + 3],
            ]);
        }
        for i in 16..80 {
            w[i] = (w[i - 3] ^ w[i - 8] ^ w[i - 14] ^ w[i - 16]).rotate_left(1);
        }
        let [mut a, mut b, mut c, mut d, mut e] = h;
        for (i, &wi) in w.iter().enumerate() {
            let (f, k) = match i {
                0..=19 => ((b & c) | ((!b) & d), 0x5A827999u32),
                20..=39 => (b ^ c ^ d, 0x6ED9EBA1u32),
                40..=59 => ((b & c) | (b & d) | (c & d), 0x8F1BBCDCu32),
                _ => (b ^ c ^ d, 0xCA62C1D6u32),
            };
            let temp = a
                .rotate_left(5)
                .wrapping_add(f)
                .wrapping_add(e)
                .wrapping_add(k)
                .wrapping_add(wi);
            e = d;
            d = c;
            c = b.rotate_left(30);
            b = a;
            a = temp;
        }
        h[0] = h[0].wrapping_add(a);
        h[1] = h[1].wrapping_add(b);
        h[2] = h[2].wrapping_add(c);
        h[3] = h[3].wrapping_add(d);
        h[4] = h[4].wrapping_add(e);
    }
    format!(
        "{:08x}{:08x}{:08x}{:08x}{:08x}",
        h[0], h[1], h[2], h[3], h[4]
    )
}

pub fn cookie_sapisid(cookie: &str) -> Option<&str> {
    let mut fallback = None;
    for part in cookie.split(';') {
        let Some((k, v)) = part.trim().split_once('=') else {
            continue;
        };
        let k = k.trim();
        let v = v.trim();
        if v.is_empty() {
            continue;
        }
        if k == "__Secure-3PAPISID" || k == "SAPISID" {
            return Some(v);
        }
        if k == "__Secure-1PAPISID" {
            fallback = Some(v);
        }
    }
    fallback
}

pub fn sapisidhash_header(cookie: &str) -> Option<String> {
    let sapisid = cookie_sapisid(cookie)?;
    let epoch = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .ok()?
        .as_secs();
    let raw = format!("{epoch} {sapisid} {YTM_ORIGIN}");
    let digest = sha1_hex(raw.as_bytes());
    Some(format!("SAPISIDHASH {epoch}_{digest}"))
}

pub fn active_cookie(db: &Connection) -> Option<String> {
    read_cookie(db)
}

pub fn active_account_name(db: &Connection) -> Option<String> {
    db.query_row("SELECT name FROM ytm_account WHERE id=1", [], |row| {
        row.get::<_, Option<String>>(0)
    })
    .optional()
    .ok()
    .flatten()
    .flatten()
}

async fn ytm_post_with_authuser(
    endpoint: &str,
    cookie: &str,
    region: &str,
    authuser: &str,
    mut body: Value,
) -> Result<Value, String> {
    let auth = sapisidhash_header(cookie).ok_or("Sesi YouTube Music tidak valid. Silakan masuk ulang.")?;
    let authuser_clean = if authuser.chars().all(|c| c.is_ascii_digit()) && !authuser.is_empty() {
        authuser
    } else {
        "0"
    };
    if let Some(obj) = body.as_object_mut() {
        obj.insert(
            "context".into(),
            json!({
                "client": {
                    "clientName": "WEB_REMIX",
                    "clientVersion": "1.20250310.01.00",
                    "hl": "en",
                    "gl": region
                }
            }),
        );
    }
    let resp = http_client()
        .post(format!("{YTM_ORIGIN}/youtubei/v1/{endpoint}?prettyPrint=false"))
        .header("Cookie", cookie)
        .header("Authorization", auth)
        .header("Origin", YTM_ORIGIN)
        .header("Referer", format!("{YTM_ORIGIN}/"))
        .header("X-Origin", YTM_ORIGIN)
        .header("X-Goog-AuthUser", authuser_clean)
        .json(&body)
        .send()
        .await
        .map_err(|_| "Gagal menghubungi server YouTube Music.".to_string())?;
    if resp.status().as_u16() == 401 || resp.status().as_u16() == 403 {
        return Err("Sesi YouTube Music kedaluwarsa. Silakan masuk ulang.".into());
    }
    if !resp.status().is_success() {
        return Err(format!("YouTube Music menolak permintaan ({}).", resp.status()));
    }
    resp.json::<Value>()
        .await
        .map_err(|_| "Respons YouTube Music tidak valid.".to_string())
}

async fn ytm_post_region(endpoint: &str, cookie: &str, region: &str, body: Value) -> Result<Value, String> {
    ytm_post_with_authuser(endpoint, cookie, region, "0", body).await
}

async fn ytm_post(endpoint: &str, cookie: &str, body: Value) -> Result<Value, String> {
    ytm_post_region(endpoint, cookie, "ID", body).await
}

pub async fn push_feedback(cookie: &str, video_id: &str, signal: i8) {
    let endpoint = match signal {
        1 => "like/like",
        -1 => "like/dislike",
        _ => "like/removelike",
    };
    let _ = ytm_post(endpoint, cookie, json!({ "target": { "videoId": video_id } })).await;
}

pub async fn fetch_personalized_home(cookie: &str, region: &str) -> Result<YtmHomeFeed, String> {
    let body = ytm_post_region("browse", cookie, region, json!({ "browseId": "FEmusic_home" })).await?;
    let mut feed = YtmHomeFeed::default();
    let Some(sections) = body
        .pointer("/contents/singleColumnBrowseResultsRenderer/tabs/0/tabRenderer/content/sectionListRenderer/contents")
        .and_then(Value::as_array)
    else {
        return Ok(feed);
    };

    for section in sections {
        let Some(shelf) = section.get("musicCarouselShelfRenderer") else {
            continue;
        };
        let title = shelf
            .pointer("/header/musicCarouselShelfBasicHeaderRenderer/title/runs/0/text")
            .and_then(Value::as_str)
            .unwrap_or("")
            .trim()
            .to_string();
        let Some(contents) = shelf.get("contents").and_then(Value::as_array) else {
            continue;
        };
        let mut tracks = Vec::new();
        crate::home::append_tracks_into(contents, &mut tracks, 24);
        if tracks.is_empty() {
            continue;
        }
        let lower = title.to_ascii_lowercase();
        if lower.contains("quick pick") || lower.contains("pilihan cepat") {
            if feed.quick_picks.is_empty() {
                feed.quick_picks = tracks;
                continue;
            }
        } else if lower.contains("listen again") || lower.contains("dengarkan lagi") {
            if feed.listen_again.is_empty() {
                feed.listen_again = tracks;
                continue;
            }
        }
        if !title.is_empty() && feed.shelves.len() < 4 {
            feed.shelves.push((title, tracks));
        }
    }
    Ok(feed)
}

fn parse_account_profile(value: &Value) -> (Option<String>, Option<String>, Option<String>) {
    fn find_header<'a>(v: &'a Value) -> Option<&'a Value> {
        if let Some(h) = v.get("activeAccountHeaderRenderer") {
            return Some(h);
        }
        match v {
            Value::Object(map) => map.values().find_map(find_header),
            Value::Array(arr) => arr.iter().find_map(find_header),
            _ => None,
        }
    }
    let Some(header) = find_header(value) else {
        return (None, None, None);
    };
    let name = header
        .pointer("/accountName/runs/0/text")
        .or_else(|| header.pointer("/accountName/simpleText"))
        .and_then(Value::as_str)
        .map(|s| s.trim().to_string())
        .filter(|s| !s.is_empty());
    let handle = header
        .pointer("/channelHandle/runs/0/text")
        .or_else(|| header.pointer("/channelHandle/simpleText"))
        .or_else(|| header.pointer("/email/runs/0/text"))
        .or_else(|| header.pointer("/email/simpleText"))
        .and_then(Value::as_str)
        .map(|s| s.trim().to_string())
        .filter(|s| !s.is_empty());
    let avatar = header
        .pointer("/accountPhoto/thumbnails")
        .and_then(Value::as_array)
        .and_then(|arr| arr.last().or_else(|| arr.first()))
        .and_then(|t| t.get("url"))
        .and_then(Value::as_str)
        .map(|url| {
            let trimmed = url.trim();
            if trimmed.starts_with("//") {
                format!("https:{trimmed}")
            } else {
                trimmed.to_string()
            }
        })
        .filter(|s| s.starts_with("https://"));
    (name, handle, avatar)
}

fn collect_tracks(v: &Value, out: &mut Vec<Track>) {
    if let Some(renderer) = v.get("musicResponsiveListItemRenderer") {
        let video_id = renderer
            .pointer("/playlistItemData/videoId")
            .or_else(|| renderer.pointer("/overlay/musicItemThumbnailOverlayRenderer/content/musicPlayButtonRenderer/playNavigationEndpoint/watchEndpoint/videoId"))
            .and_then(Value::as_str);
        if let Some(id) = video_id.filter(|s| s.len() == 11) {
            let title = renderer
                .pointer("/flexColumns/0/musicResponsiveListItemFlexColumnRenderer/text/runs/0/text")
                .and_then(Value::as_str)
                .unwrap_or("")
                .trim();
            let artist = renderer
                .pointer("/flexColumns/1/musicResponsiveListItemFlexColumnRenderer/text/runs/0/text")
                .and_then(Value::as_str)
                .map(|s| s.trim().to_string())
                .filter(|s| !s.is_empty());
            if !title.is_empty() && !out.iter().any(|t| t.id == id) {
                out.push(Track {
                    id: id.to_string(),
                    title: title.to_string(),
                    channel: artist,
                });
            }
        }
    }
    match v {
        Value::Object(map) => {
            for val in map.values() {
                collect_tracks(val, out);
            }
        }
        Value::Array(arr) => {
            for val in arr {
                collect_tracks(val, out);
            }
        }
        _ => {}
    }
}

fn collect_user_playlists(v: &Value, out: &mut Vec<(String, String)>) {
    if let Some(item) = v.get("musicTwoRowItemRenderer") {
        let browse_id = item
            .pointer("/navigationEndpoint/browseEndpoint/browseId")
            .and_then(Value::as_str)
            .unwrap_or_default();
        let title = item
            .pointer("/title/runs/0/text")
            .and_then(Value::as_str)
            .unwrap_or_default()
            .trim();
        if browse_id.starts_with("VL")
            && browse_id != "VLLM"
            && browse_id != "VLSE"
            && !title.is_empty()
            && !out.iter().any(|(id, _)| id == browse_id)
        {
            out.push((browse_id.to_string(), title.to_string()));
        }
    }
    match v {
        Value::Object(map) => {
            for val in map.values() {
                collect_user_playlists(val, out);
            }
        }
        Value::Array(arr) => {
            for val in arr {
                collect_user_playlists(val, out);
            }
        }
        _ => {}
    }
}

fn read_status(db: &Connection) -> YtmAccountStatus {
    db.query_row(
        "SELECT name, handle, avatar, synced_at FROM ytm_account WHERE id=1",
        [],
        |row| {
            Ok(YtmAccountStatus {
                connected: true,
                name: row.get(0)?,
                handle: row.get(1)?,
                avatar: row.get(2)?,
                synced_at: row.get(3)?,
            })
        },
    )
    .optional()
    .ok()
    .flatten()
    .unwrap_or_default()
}

fn read_cookie(db: &Connection) -> Option<String> {
    db.query_row("SELECT cookie FROM ytm_account WHERE id=1", [], |row| {
        row.get::<_, String>(0)
    })
    .optional()
    .ok()
    .flatten()
}

#[cfg(not(target_os = "android"))]
fn clear_google_youtube_cookies(wv: &tauri::WebviewWindow) {
    if let Ok(cookies) = wv.cookies() {
        for c in cookies {
            let domain = c.domain().unwrap_or_default().trim_start_matches('.');
            let is_google_or_yt = domain == "youtube.com"
                || domain.ends_with(".youtube.com")
                || domain == "google.com"
                || domain.ends_with(".google.com")
                || domain == "googleapis.com"
                || domain.ends_with(".googleapis.com")
                || domain == "googleusercontent.com"
                || domain.ends_with(".googleusercontent.com");
            if is_google_or_yt {
                let _ = wv.delete_cookie(c);
            }
        }
    }
}

#[cfg(not(target_os = "android"))]
fn extract_authuser(url: &tauri::Url) -> String {
    for (k, v) in url.query_pairs() {
        if k == "authuser" && !v.is_empty() && v.chars().all(|c| c.is_ascii_digit()) {
            return v.into_owned();
        }
    }
    "0".to_string()
}

#[cfg(not(target_os = "android"))]
async fn read_login_cookies(app: &AppHandle) -> String {
    let (tx, rx) = tokio::sync::oneshot::channel();
    let handle = app.clone();
    if app
        .run_on_main_thread(move || {
            let header = handle
                .get_webview_window(LOGIN_LABEL)
                .and_then(|wv| wv.cookies().ok())
                .map(|mut cookies| {
                    cookies.sort_by_key(|c| c.domain().unwrap_or_default().len());
                    let mut jar = BTreeMap::new();
                    for c in cookies {
                        let domain = c.domain().unwrap_or_default().trim_start_matches('.');
                        if domain == "youtube.com" || domain.ends_with(".youtube.com") {
                            jar.insert(c.name().to_string(), c.value().to_string());
                        }
                    }
                    jar.into_iter()
                        .map(|(k, v)| format!("{k}={v}"))
                        .collect::<Vec<_>>()
                        .join("; ")
                })
                .unwrap_or_default();
            let _ = tx.send(header);
        })
        .is_err()
    {
        return String::new();
    }
    rx.await.unwrap_or_default()
}

#[cfg(not(target_os = "android"))]
fn close_login_window(app: &AppHandle) {
    let handle = app.clone();
    let _ = app.run_on_main_thread(move || {
        if let Some(w) = handle.get_webview_window(LOGIN_LABEL) {
            let _ = w.destroy();
        }
    });
}

#[tauri::command]
pub fn ytm_status(store: tauri::State<Store>) -> Result<YtmAccountStatus, String> {
    ytm_status_core(&store)
}

pub(crate) fn ytm_status_core(store: &Store) -> Result<YtmAccountStatus, String> {
    let db = store.0.lock().map_err(|e| e.to_string())?;
    Ok(read_status(&db))
}

#[cfg(not(target_os = "android"))]
#[tauri::command]
pub async fn ytm_open_login(app: AppHandle) -> Result<(), String> {
    let (tx, mut rx) = tokio::sync::mpsc::unbounded_channel::<String>();

    {
        let app_bg = app.clone();
        tauri::async_runtime::spawn(async move {
            while let Some(authuser) = rx.recv().await {
                for _ in 0..8 {
                    let cookie = read_login_cookies(&app_bg).await;
                    if cookie_sapisid(&cookie).is_some() {
                        let (name, handle, avatar) = match ytm_post_with_authuser(
                            "account/account_menu",
                            &cookie,
                            "ID",
                            &authuser,
                            json!({}),
                        )
                        .await
                        {
                            Ok(val) => parse_account_profile(&val),
                            Err(_) => (Some("Akun YouTube Music".into()), None, None),
                        };
                        if let Some(store) = app_bg.try_state::<Store>() {
                            if let Ok(db) = store.0.lock() {
                                let _ = db.execute(
                                    "INSERT INTO ytm_account(id, name, handle, avatar, cookie, synced_at, authuser)
                                     VALUES(1, ?1, ?2, ?3, ?4, NULL, ?5)
                                     ON CONFLICT(id) DO UPDATE SET
                                       name=excluded.name,
                                       handle=excluded.handle,
                                       avatar=excluded.avatar,
                                       cookie=excluded.cookie,
                                       synced_at=NULL,
                                       authuser=excluded.authuser",
                                    params![name, handle, avatar, cookie, authuser],
                                );
                            }
                        }
                        let _ = app_bg.emit("ytm-auth-changed", true);
                        close_login_window(&app_bg);
                        trigger_auto_sync(app_bg.clone());
                        return;
                    }
                    tokio::time::sleep(Duration::from_millis(500)).await;
                }
            }
        });
    }

    let app_main = app.clone();
    app.run_on_main_thread(move || {
        if let Some(main_wv) = app_main.get_webview_window("main") {
            clear_google_youtube_cookies(&main_wv);
        }
        if let Some(w) = app_main.get_webview_window(LOGIN_LABEL) {
            clear_google_youtube_cookies(&w);
            let _ = w.destroy();
        }
        let Ok(url) = tauri::Url::parse(LOGIN_URL) else {
            return;
        };
        let _ = WebviewWindowBuilder::new(&app_main, LOGIN_LABEL, WebviewUrl::External(url))
            .title("Masuk ke YouTube Music — Sela")
            .inner_size(480.0, 720.0)
            .center()
            .incognito(true)
            .on_page_load(move |_w, payload| {
                if matches!(payload.event(), tauri::webview::PageLoadEvent::Finished)
                    && payload.url().host_str() == Some("music.youtube.com")
                {
                    let authuser = extract_authuser(payload.url());
                    let _ = tx.send(authuser);
                }
            })
            .build();
    })
    .map_err(|e| e.to_string())
}

#[cfg(target_os = "android")]
#[tauri::command]
pub async fn ytm_open_login(
    app: AppHandle,
    store: tauri::State<'_, Store>,
) -> Result<(), String> {
    let Some(cookie) = crate::mobile::ytm_login(&app).await? else {
        return Ok(());
    };
    if cookie_sapisid(&cookie).is_none() {
        return Err("Sesi YouTube Music belum terdeteksi. Silakan coba masuk lagi.".into());
    }
    let (name, handle, avatar) = match ytm_post("account/account_menu", &cookie, json!({})).await {
        Ok(val) => parse_account_profile(&val),
        Err(_) => (Some("Akun YouTube Music".into()), None, None),
    };
    let final_name = name.or_else(|| Some("Akun YouTube Music".into()));
    {
        let db = store.0.lock().map_err(|e| e.to_string())?;
        db.execute(
            "INSERT INTO ytm_account(id, name, handle, avatar, cookie, synced_at)
             VALUES(1, ?1, ?2, ?3, ?4, NULL)
             ON CONFLICT(id) DO UPDATE SET
               name=excluded.name,
               handle=excluded.handle,
               avatar=excluded.avatar,
               cookie=excluded.cookie",
            params![final_name, handle, avatar, cookie],
        )
        .map_err(|e| e.to_string())?;
    }
    let _ = app.emit("ytm-auth-changed", true);
    trigger_auto_sync(app);
    Ok(())
}

#[tauri::command]
pub async fn ytm_sign_in_cookie(
    raw_cookie: String,
    app: AppHandle,
    store: tauri::State<'_, Store>,
) -> Result<YtmAccountStatus, String> {
    let status = ytm_sign_in_cookie_core(raw_cookie, &store).await?;
    let _ = app.emit("ytm-auth-changed", true);
    trigger_auto_sync(app);
    Ok(status)
}

pub(crate) async fn ytm_sign_in_cookie_core(
    raw_cookie: String,
    store: &Store,
) -> Result<YtmAccountStatus, String> {
    let trimmed = raw_cookie.trim();
    let cookie = trimmed
        .strip_prefix("Cookie:")
        .or_else(|| trimmed.strip_prefix("cookie:"))
        .unwrap_or(trimmed)
        .trim()
        .to_string();
    if cookie.is_empty() || cookie.len() > 32_768 || cookie.contains('\n') || cookie.contains('\r') {
        return Err("Format header Cookie tidak valid.".into());
    }
    if cookie_sapisid(&cookie).is_none() {
        return Err("Cookie YouTube Music belum lengkap (SAPISID tidak ditemukan). Pastikan sudah login di music.youtube.com.".into());
    }
    let menu = ytm_post("account/account_menu", &cookie, json!({})).await?;
    let (name, handle, avatar) = parse_account_profile(&menu);
    let final_name = name.or_else(|| Some("Akun YouTube Music".into()));
    let status = {
        let db = store.0.lock().map_err(|e| e.to_string())?;
        db.execute(
            "INSERT INTO ytm_account(id, name, handle, avatar, cookie, synced_at)
             VALUES(1, ?1, ?2, ?3, ?4, NULL)
             ON CONFLICT(id) DO UPDATE SET
               name=excluded.name,
               handle=excluded.handle,
               avatar=excluded.avatar,
               cookie=excluded.cookie",
            params![final_name, handle, avatar, cookie],
        )
        .map_err(|e| e.to_string())?;
        read_status(&db)
    };
    Ok(status)
}

/// Trigger one-shot background sync for the currently signed-in YouTube Music account.
pub fn trigger_auto_sync(app: AppHandle) {
    tauri::async_runtime::spawn(async move {
        let Some(store) = app.try_state::<Store>() else {
            return;
        };
        if let Ok(summary) = sync_library_inner(&store).await {
            let _ = app.emit("ytm-library-synced", summary);
        }
    });
}

/// Start periodic background auto-sync on desktop startup (2s initial delay + every 15 min).
pub fn spawn_auto_sync_loop(app: AppHandle) {
    tauri::async_runtime::spawn(async move {
        tokio::time::sleep(Duration::from_secs(2)).await;
        loop {
            let has_account = app
                .try_state::<Store>()
                .and_then(|s| s.0.lock().ok().and_then(|db| read_cookie(&db)))
                .is_some();
            if has_account {
                if let Some(store) = app.try_state::<Store>() {
                    if let Ok(summary) = sync_library_inner(&store).await {
                        let _ = app.emit("ytm-library-synced", summary);
                    }
                }
            }
            tokio::time::sleep(Duration::from_secs(15 * 60)).await;
        }
    });
}

pub(crate) async fn sync_library_inner(store: &Store) -> Result<YtmSyncSummary, String> {
    let cookie = {
        let db = store.0.lock().map_err(|e| e.to_string())?;
        read_cookie(&db).ok_or("Belum terhubung ke akun YouTube Music.")?
    };

    // 1. Fetch Liked Music (VLLM)
    let liked_resp = ytm_post("browse", &cookie, json!({ "browseId": "VLLM" })).await?;
    let mut liked_tracks = Vec::new();
    collect_tracks(&liked_resp, &mut liked_tracks);

    // 2. Fetch User Library Playlists (FEmusic_liked_playlists)
    let playlists_resp = ytm_post(
        "browse",
        &cookie,
        json!({ "browseId": "FEmusic_liked_playlists" }),
    )
    .await
    .unwrap_or(Value::Null);
    let mut remote_playlists = Vec::new();
    collect_user_playlists(&playlists_resp, &mut remote_playlists);

    let mut fetched_playlists: Vec<(String, Vec<Track>)> = Vec::new();
    for (browse_id, title) in remote_playlists.into_iter().take(12) {
        if let Ok(pl_json) = ytm_post("browse", &cookie, json!({ "browseId": browse_id })).await {
            let mut pl_tracks = Vec::new();
            collect_tracks(&pl_json, &mut pl_tracks);
            if !pl_tracks.is_empty() {
                fetched_playlists.push((title, pl_tracks));
            }
        }
    }

    let now = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_secs() as i64)
        .unwrap_or(0);

    let mut liked_synced = 0usize;
    let mut playlists_synced = 0usize;
    let mut tracks_synced = 0usize;

    let mut db = store.0.lock().map_err(|e| e.to_string())?;
    let tx = db.transaction().map_err(|e| e.to_string())?;

    for track in &liked_tracks {
        let changed = tx
            .execute(
                "INSERT INTO track_feedback(video_id, title, artist, signal, updated_at)
                 VALUES(?1, ?2, ?3, 1, ?4)
                 ON CONFLICT(video_id) DO UPDATE SET
                   title=excluded.title,
                   artist=COALESCE(excluded.artist, track_feedback.artist),
                   signal=1,
                   updated_at=excluded.updated_at",
                params![track.id, track.title, track.channel, now],
            )
            .unwrap_or(0);
        if changed > 0 {
            liked_synced += 1;
        }
    }

    for (pl_name, tracks) in fetched_playlists {
        let clean_name: String = pl_name.trim().chars().take(120).collect();
        if clean_name.is_empty() {
            continue;
        }
        let existing_id: Option<i64> = tx
            .query_row(
                "SELECT id FROM playlists WHERE lower(name)=lower(?1) LIMIT 1",
                params![clean_name],
                |r| r.get(0),
            )
            .optional()
            .unwrap_or(None);
        let pl_id = match existing_id {
            Some(id) => id,
            None => {
                if tx
                    .execute("INSERT INTO playlists(name) VALUES(?1)", params![clean_name])
                    .is_err()
                {
                    continue;
                }
                tx.last_insert_rowid()
            }
        };
        let mut next_pos: i64 = tx
            .query_row(
                "SELECT COALESCE(MAX(position), -1) + 1 FROM playlist_entries WHERE playlist_id=?1",
                params![pl_id],
                |r| r.get(0),
            )
            .unwrap_or(0);
        let mut added_here = 0usize;
        for t in tracks {
            let exists: bool = tx
                .query_row(
                    "SELECT 1 FROM playlist_entries WHERE playlist_id=?1 AND video_id=?2 LIMIT 1",
                    params![pl_id, t.id],
                    |_| Ok(true),
                )
                .optional()
                .unwrap_or(None)
                .unwrap_or(false);
            if exists {
                continue;
            }
            if tx
                .execute(
                    "INSERT INTO playlist_entries(playlist_id, position, video_id, title, channel)
                     VALUES(?1, ?2, ?3, ?4, ?5)",
                    params![pl_id, next_pos, t.id, t.title, t.channel],
                )
                .is_ok()
            {
                next_pos += 1;
                added_here += 1;
                tracks_synced += 1;
            }
        }
        if added_here > 0 || existing_id.is_none() {
            playlists_synced += 1;
        }
    }

    let _ = tx.execute(
        "UPDATE ytm_account SET synced_at=?1 WHERE id=1",
        params![now],
    );
    tx.commit().map_err(|e| e.to_string())?;

    Ok(YtmSyncSummary {
        liked_synced,
        playlists_synced,
        tracks_synced,
    })
}

#[tauri::command]
pub async fn ytm_sync_library(
    store: tauri::State<'_, Store>,
) -> Result<YtmSyncSummary, String> {
    sync_library_inner(&store).await
}

pub(crate) fn ytm_logout_db(store: &Store) -> Result<(), String> {
    let db = store.0.lock().map_err(|e| e.to_string())?;
    db.execute("DELETE FROM ytm_account", [])
        .map_err(|e| e.to_string())?;
    Ok(())
}

#[tauri::command]
pub async fn ytm_logout(app: AppHandle, store: tauri::State<'_, Store>) -> Result<(), String> {
    ytm_logout_db(store.inner())?;
    #[cfg(not(target_os = "android"))]
    {
        let handle = app.clone();
        let _ = app.run_on_main_thread(move || {
            if let Some(wv) = handle.get_webview_window("main") {
                clear_google_youtube_cookies(&wv);
            }
            if let Some(login_wv) = handle.get_webview_window(LOGIN_LABEL) {
                clear_google_youtube_cookies(&login_wv);
                let _ = login_wv.destroy();
            }
        });
    }
    #[cfg(target_os = "android")]
    {
        crate::mobile::ytm_clear_cookies(&app).await;
    }
    let _ = app.emit("ytm-auth-changed", false);
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn sha1_matches_nist_vector_and_formats_sapisidhash() {
        assert_eq!(sha1_hex(b"abc"), "a9993e364706816aba3e25717850c26c9cd0d89d");
        let h = sapisidhash_header("SID=1; __Secure-3PAPISID=secret_token; HSID=2").unwrap();
        assert!(h.starts_with("SAPISIDHASH "));
        let (_, hash) = h["SAPISIDHASH ".len()..].split_once('_').unwrap();
        assert_eq!(hash.len(), 40);
    }
}
