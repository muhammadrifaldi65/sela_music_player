//! Listen Together (Real-Time Room Sync + Discord Party) & Wi-Fi Mobile Remote Control for Sela Desktop.
//! Pure Rust tokio/std HTTP servers — zero heavy dependencies, PIN/Room-Code protected.

use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::{
    collections::HashMap,
    io::{Read, Write},
    net::{IpAddr, TcpListener, UdpSocket},
    sync::{
        atomic::{AtomicBool, Ordering},
        Arc, LazyLock, Mutex,
    },
    time::{Duration, Instant, SystemTime, UNIX_EPOCH},
};

#[derive(Clone, Debug, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct TogetherMessage {
    pub sender: String,
    pub text: String,
    pub ts_ms: u64,
}

#[derive(Clone, Debug, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct TogetherRoomState {
    pub role: String, // "host" | "guest" | "idle"
    pub room_code: String,
    pub address: String,
    pub share_uri: String,
    pub invite_text: String,
    pub host_name: String,
    pub listeners: Vec<String>,
    pub messages: Vec<TogetherMessage>,
    pub track: Option<Value>,
    pub position: f64,
    pub duration: Option<f64>,
    pub paused: bool,
    pub updated_at_ms: u64,
}

#[derive(Clone, Debug, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RemoteHostInfo {
    pub url: String,
    pub address: String,
    pub pin: String,
}

const CLOUD_RELAY_ORIGIN: &str = "https://sela-party.rifaldi0823666.workers.dev";
const PUBLIC_JOIN_ORIGIN: &str = "https://sela-party.rifaldi0823666.workers.dev/join";

struct HostRoom {
    room_code: String,
    address: String,
    host_name: String,
    host_secret: String,
    stop: Arc<AtomicBool>,
    listeners: Arc<Mutex<HashMap<String, Instant>>>,
    cloud_listeners: Arc<Mutex<Vec<String>>>,
    messages: Arc<Mutex<Vec<TogetherMessage>>>,
}

struct GuestSession {
    base_url: String,
    address: String,
    room_code: String,
    display_name: String,
    last_listeners: usize,
}

enum TogetherMode {
    Idle,
    Host(HostRoom),
    Guest(GuestSession),
}

struct ActiveRemote {
    info: RemoteHostInfo,
    stop: Arc<AtomicBool>,
}

static TOGETHER: LazyLock<Mutex<TogetherMode>> = LazyLock::new(|| Mutex::new(TogetherMode::Idle));
static REMOTE: LazyLock<Mutex<Option<ActiveRemote>>> = LazyLock::new(|| Mutex::new(None));

fn now_ms() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as u64)
        .unwrap_or(0)
}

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

fn generate_room_code() -> String {
    const CHARS: &[u8] = b"ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    let mut seed = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_nanos() as u64)
        .unwrap_or(987654321)
        ^ ((std::process::id() as u64) << 19);
    let mut code = String::from("SELA-");
    for _ in 0..4 {
        seed = seed.wrapping_mul(6364136223846793005).wrapping_add(1442695040888963407);
        let idx = ((seed >> 32) as usize) % CHARS.len();
        code.push(CHARS[idx] as char);
    }
    code
}

fn generate_pin() -> String {
    let nanos = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_nanos())
        .unwrap_or(123456);
    let mixed = (nanos ^ ((std::process::id() as u128) << 15)) % 900_000 + 100_000;
    format!("{mixed:06}")
}

/// Used by `discord.rs` to show live Listen Together party status on Discord Rich Presence!
pub fn active_discord_party() -> Option<(String, usize)> {
    let guard = TOGETHER.lock().ok()?;
    match &*guard {
        TogetherMode::Host(h) => {
            let count = h
                .listeners
                .lock()
                .map(|m| m.values().filter(|at| at.elapsed() < Duration::from_secs(22)).count())
                .unwrap_or(0)
                + 1;
            Some((h.room_code.clone(), count))
        }
        TogetherMode::Guest(g) => Some((g.room_code.clone(), g.last_listeners.max(2))),
        TogetherMode::Idle => None,
    }
}

fn query_param(path: &str, key: &str) -> Option<String> {
    let (_, query) = path.split_once('?')?;
    for pair in query.split('&') {
        if let Some((k, v)) = pair.split_once('=') {
            if k == key {
                return Some(urlencoding_decode(v));
            }
        }
    }
    None
}

fn urlencoding_decode(input: &str) -> String {
    let bytes = input.as_bytes();
    let mut out = Vec::with_capacity(bytes.len());
    let mut i = 0;
    while i < bytes.len() {
        match bytes[i] {
            b'+' => {
                out.push(b' ');
                i += 1;
            }
            b'%' if i + 2 < bytes.len() => {
                if let (Some(hi), Some(lo)) = (hex_nibble(bytes[i + 1]), hex_nibble(bytes[i + 2])) {
                    out.push((hi << 4) | lo);
                    i += 3;
                } else {
                    out.push(b'%');
                    i += 1;
                }
            }
            b => {
                out.push(b);
                i += 1;
            }
        }
    }
    String::from_utf8_lossy(&out).into_owned()
}

fn hex_nibble(b: u8) -> Option<u8> {
    match b {
        b'0'..=b'9' => Some(b - b'0'),
        b'a'..=b'f' => Some(b - b'a' + 10),
        b'A'..=b'F' => Some(b - b'A' + 10),
        _ => None,
    }
}

fn write_http(mut stream: std::net::TcpStream, status: &str, content_type: &str, body: &str) {
    let resp = format!(
        "HTTP/1.1 {status}\r\nContent-Type: {content_type}; charset=utf-8\r\nContent-Length: {}\r\nCache-Control: no-store\r\nAccess-Control-Allow-Origin: *\r\nConnection: close\r\n\r\n{body}",
        body.len()
    );
    let _ = stream.write_all(resp.as_bytes());
    let _ = stream.flush();
}

fn read_http_request(stream: &mut std::net::TcpStream) -> Option<(String, String, String)> {
    let _ = stream.set_read_timeout(Some(Duration::from_secs(3)));
    let mut buf = [0u8; 8192];
    let n = stream.read(&mut buf).ok()?;
    if n == 0 {
        return None;
    }
    let raw = String::from_utf8_lossy(&buf[..n]);
    let (head, body) = raw.split_once("\r\n\r\n").unwrap_or((&raw, ""));
    let first = head.lines().next()?;
    let mut parts = first.split_whitespace();
    let method = parts.next()?.to_string();
    let path = parts.next()?.to_string();
    Some((method, path, body.to_string()))
}

fn format_share_uri(room_code: &str, address: &str) -> String {
    if address.contains("workers.dev") || address.contains("rifaldi.my.id") || address.starts_with("https://") {
        format!("{PUBLIC_JOIN_ORIGIN}/{room_code}")
    } else {
        format!("sela-together://{address}/{room_code}")
    }
}

fn build_invite_text(room_code: &str, address: &str, track_title: Option<&str>) -> String {
    let share_uri = format_share_uri(room_code, address);
    match track_title {
        Some(t) if !t.is_empty() => format!(
            "Sela Listen Together\nSedang memutar: {t}\nKode Room: {room_code}\nLink Gabung: {share_uri}"
        ),
        _ => format!(
            "Sela Listen Together\nKode Room: {room_code}\nLink Gabung: {share_uri}"
        ),
    }
}

fn normalize_guest_target(raw_address: &str, raw_code: &str) -> Result<(String, String, String), String> {
    let trimmed = raw_address.trim();
    // 1. Public web join link: https://selamusic.rifaldi.my.id/join/SELA-XXXX
    if let Some(pos) = trimmed.find("/join/") {
        let code_part = &trimmed[pos + 6..];
        let code = code_part
            .split(['/', '?', '#'])
            .next()
            .unwrap_or("")
            .trim()
            .to_uppercase();
        if !code.is_empty() {
            return Ok((CLOUD_RELAY_ORIGIN.to_string(), CLOUD_RELAY_ORIGIN.to_string(), code));
        }
    }
    // 2. Deep link: sela-together://<host>/<CODE>
    if let Some(rest) = trimmed.strip_prefix("sela-together://") {
        let (addr, code) = rest
            .rsplit_once('/')
            .ok_or("Format link Sela Listen Together tidak valid.")?;
        let base = if addr.starts_with("http://") || addr.starts_with("https://") {
            addr.trim_end_matches('/').to_string()
        } else if addr.contains("workers.dev") || addr.contains("rifaldi.my.id") {
            format!("https://{}", addr.trim_end_matches('/'))
        } else {
            format!("http://{}", addr.trim_end_matches('/'))
        };
        return Ok((base, addr.to_string(), code.trim().to_uppercase()));
    }
    // 3. Bare room code -> connect directly to Cloudflare Worker relay
    let code = raw_code.trim().to_uppercase();
    if trimmed.is_empty() && !code.is_empty() {
        return Ok((CLOUD_RELAY_ORIGIN.to_string(), CLOUD_RELAY_ORIGIN.to_string(), code));
    }
    if code.is_empty() {
        return Err("Masukkan kode room terlebih dahulu.".into());
    }
    let base = if trimmed.starts_with("http://") || trimmed.starts_with("https://") {
        trimmed.trim_end_matches('/').to_string()
    } else if trimmed.contains("workers.dev") || trimmed.contains("rifaldi.my.id") {
        format!("https://{}", trimmed.trim_end_matches('/'))
    } else {
        format!("http://{}", trimmed.trim_end_matches('/'))
    };
    let parsed = url::Url::parse(&base).map_err(|_| "Alamat host tidak valid.".to_string())?;
    if !matches!(parsed.scheme(), "http" | "https") {
        return Err("Alamat host harus http:// atau https://.".into());
    }
    Ok((base, trimmed.to_string(), code))
}

#[tauri::command]
pub fn together_start_host(
    display_name: Option<String>,
    app: tauri::AppHandle,
) -> Result<TogetherRoomState, String> {
    together_stop()?;
    let listener = TcpListener::bind("0.0.0.0:0")
        .map_err(|e| format!("Gagal membuka port Listen Together: {e}"))?;
    let port = listener
        .local_addr()
        .map_err(|e| e.to_string())?
        .port();
    listener
        .set_nonblocking(true)
        .map_err(|e| e.to_string())?;

    let ip = detect_lan_ip();
    let _lan_address = format!("{ip}:{port}");
    let address = CLOUD_RELAY_ORIGIN.to_string();
    let room_code = generate_room_code();
    let host_secret = format!("{}-{}", generate_pin(), now_ms());
    let host_name = display_name
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .unwrap_or("Host Sela")
        .chars()
        .take(32)
        .collect::<String>();

    let stop = Arc::new(AtomicBool::new(false));
    let listeners: Arc<Mutex<HashMap<String, Instant>>> = Arc::new(Mutex::new(HashMap::new()));
    let cloud_listeners: Arc<Mutex<Vec<String>>> = Arc::new(Mutex::new(Vec::new()));
    let messages: Arc<Mutex<Vec<TogetherMessage>>> = Arc::new(Mutex::new(Vec::new()));

    let stop_srv = Arc::clone(&stop);
    let listeners_srv = Arc::clone(&listeners);
    let messages_srv = Arc::clone(&messages);
    let code_srv = room_code.clone();
    let host_srv = host_name.clone();
    let addr_srv = address.clone();
    let app_srv = app.clone();

    std::thread::spawn(move || {
        while !stop_srv.load(Ordering::Relaxed) {
            match listener.accept() {
                Ok((mut stream, _)) => {
                    if let Some((method, path, body)) = read_http_request(&mut stream) {
                        if method == "OPTIONS" {
                            write_http(stream, "204 No Content", "text/plain", "");
                            continue;
                        }
                        let req_code = query_param(&path, "code").unwrap_or_default();
                        if !req_code.eq_ignore_ascii_case(&code_srv) {
                            write_http(stream, "403 Forbidden", "application/json", r#"{"error":"Kode room salah"}"#);
                            continue;
                        }
                        if path.starts_with("/api/together/state") {
                            if let Some(name) = query_param(&path, "name") {
                                let clean: String = name.trim().chars().take(32).collect();
                                if !clean.is_empty() && clean != host_srv {
                                    if let Ok(mut map) = listeners_srv.lock() {
                                        map.retain(|_, at| at.elapsed() < Duration::from_secs(22));
                                        map.insert(clean, Instant::now());
                                    }
                                }
                            }
                            let snap = crate::desktop::snapshot_for_together(&app_srv);
                            let mut names = vec![format!("{host_srv} (Host)")];
                            if let Ok(mut map) = listeners_srv.lock() {
                                map.retain(|_, at| at.elapsed() < Duration::from_secs(22));
                                for k in map.keys() {
                                    names.push(k.clone());
                                }
                            }
                            let msgs = messages_srv.lock().map(|m| m.clone()).unwrap_or_default();
                            let payload = json!({
                                "roomCode": code_srv,
                                "address": addr_srv,
                                "hostName": host_srv,
                                "listeners": names,
                                "messages": msgs,
                                "track": snap["track"],
                                "position": snap["position"],
                                "duration": snap["duration"],
                                "paused": snap["paused"],
                                "updatedAtMs": now_ms(),
                            });
                            write_http(stream, "200 OK", "application/json", &payload.to_string());
                        } else if method == "POST" && path.starts_with("/api/together/chat") {
                            if let Ok(v) = serde_json::from_str::<Value>(&body) {
                                let sender: String = v["sender"]
                                    .as_str()
                                    .unwrap_or("Tamu")
                                    .trim()
                                    .chars()
                                    .take(32)
                                    .collect();
                                let text: String = v["text"]
                                    .as_str()
                                    .unwrap_or("")
                                    .trim()
                                    .chars()
                                    .take(180)
                                    .collect();
                                if !text.is_empty() {
                                    if let Ok(mut msgs) = messages_srv.lock() {
                                        msgs.push(TogetherMessage {
                                            sender: if sender.is_empty() { "Tamu".into() } else { sender },
                                            text,
                                            ts_ms: now_ms(),
                                        });
                                        if msgs.len() > 30 {
                                            let drain = msgs.len() - 30;
                                            msgs.drain(0..drain);
                                        }
                                    }
                                }
                            }
                            write_http(stream, "200 OK", "application/json", r#"{"ok":true}"#);
                        } else {
                            write_http(stream, "404 Not Found", "application/json", r#"{"error":"Not found"}"#);
                        }
                    }
                }
                Err(ref e) if e.kind() == std::io::ErrorKind::WouldBlock => {
                    std::thread::sleep(Duration::from_millis(35));
                }
                Err(_) => break,
            }
        }
    });

    // Background cloud relay push task (Cloudflare Workers + Durable Objects)
    {
        let stop_cloud = Arc::clone(&stop);
        let cloud_listeners_bg = Arc::clone(&cloud_listeners);
        let messages_cloud = Arc::clone(&messages);
        let code_cloud = room_code.clone();
        let host_cloud = host_name.clone();
        let secret_cloud = host_secret.clone();
        let app_cloud = app.clone();
        tauri::async_runtime::spawn(async move {
            let client = crate::http_client();
            let url = format!("{CLOUD_RELAY_ORIGIN}/api/together/host?code={code_cloud}");
            while !stop_cloud.load(Ordering::Relaxed) {
                let snap = crate::desktop::snapshot_for_together(&app_cloud);
                let payload = json!({
                    "hostName": host_cloud,
                    "hostSecret": secret_cloud,
                    "track": snap["track"],
                    "position": snap["position"],
                    "duration": snap["duration"],
                    "paused": snap["paused"],
                });
                if let Ok(resp) = client
                    .post(&url)
                    .json(&payload)
                    .timeout(Duration::from_secs(5))
                    .send()
                    .await
                {
                    if let Ok(val) = resp.json::<Value>().await {
                        if let Some(arr) = val["listeners"].as_array() {
                            let names: Vec<String> = arr
                                .iter()
                                .filter_map(|v| v.as_str().map(str::to_string))
                                .collect();
                            if let Ok(mut cl) = cloud_listeners_bg.lock() {
                                *cl = names;
                            }
                        }
                        if let Ok(mut remote_msgs) = serde_json::from_value::<Vec<TogetherMessage>>(val["messages"].clone()) {
                            if let Ok(mut local_msgs) = messages_cloud.lock() {
                                for m in remote_msgs.drain(..) {
                                    if !local_msgs.iter().any(|lm| lm.ts_ms == m.ts_ms && lm.sender == m.sender && lm.text == m.text) {
                                        local_msgs.push(m);
                                    }
                                }
                                local_msgs.sort_by_key(|m| m.ts_ms);
                                if local_msgs.len() > 30 {
                                    let drain = local_msgs.len() - 30;
                                    local_msgs.drain(0..drain);
                                }
                            }
                        }
                    }
                }
                for _ in 0..15 {
                    if stop_cloud.load(Ordering::Relaxed) {
                        break;
                    }
                    tokio::time::sleep(Duration::from_millis(100)).await;
                }
            }
            let leave_url = format!("{CLOUD_RELAY_ORIGIN}/api/together/leave?code={code_cloud}");
            let _ = client
                .post(&leave_url)
                .json(&json!({ "hostSecret": secret_cloud }))
                .timeout(Duration::from_secs(4))
                .send()
                .await;
        });
    }

    let snap = crate::desktop::snapshot_for_together(&app);
    let title = snap["track"]["title"].as_str();
    let share_uri = format_share_uri(&room_code, &address);
    let invite_text = build_invite_text(&room_code, &address, title);

    let room = HostRoom {
        room_code: room_code.clone(),
        address: address.clone(),
        host_name: host_name.clone(),
        host_secret,
        stop,
        listeners,
        cloud_listeners,
        messages,
    };
    if let Ok(mut guard) = TOGETHER.lock() {
        *guard = TogetherMode::Host(room);
    }

    Ok(TogetherRoomState {
        role: "host".into(),
        room_code,
        address,
        share_uri,
        invite_text,
        host_name: host_name.clone(),
        listeners: vec![format!("{host_name} (Host)")],
        messages: Vec::new(),
        track: snap.get("track").cloned().filter(|v| !v.is_null()),
        position: snap["position"].as_f64().unwrap_or(0.0),
        duration: snap["duration"].as_f64(),
        paused: snap["paused"].as_bool().unwrap_or(true),
        updated_at_ms: now_ms(),
    })
}

#[tauri::command]
pub async fn together_join_room(
    address: String,
    room_code: String,
    display_name: Option<String>,
) -> Result<TogetherRoomState, String> {
    let (base_url, clean_addr, code) = normalize_guest_target(&address, &room_code)?;
    let name: String = display_name
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .unwrap_or("Teman Sela")
        .chars()
        .take(32)
        .collect();

    let url = format!(
        "{base_url}/api/together/state?code={}&name={}",
        code,
        url::form_urlencoded::byte_serialize(name.as_bytes()).collect::<String>()
    );
    let resp = crate::http_client()
        .get(&url)
        .timeout(Duration::from_secs(6))
        .send()
        .await
        .map_err(|e| format!("Gagal terhubung ke room host: {e}"))?;
    if !resp.status().is_success() {
        return Err(format!("Room menolak koneksi (HTTP {}). Periksa kode room.", resp.status().as_u16()));
    }
    let val: Value = resp
        .json()
        .await
        .map_err(|_| "Respons room tidak valid.".to_string())?;

    let listeners: Vec<String> = val["listeners"]
        .as_array()
        .map(|a| a.iter().filter_map(|v| v.as_str().map(str::to_string)).collect())
        .unwrap_or_default();
    let messages: Vec<TogetherMessage> = serde_json::from_value(val["messages"].clone()).unwrap_or_default();
    let host_name = val["hostName"].as_str().unwrap_or("Host Sela").to_string();

    together_stop()?;
    if let Ok(mut guard) = TOGETHER.lock() {
        *guard = TogetherMode::Guest(GuestSession {
            base_url,
            address: clean_addr.clone(),
            room_code: code.clone(),
            display_name: name,
            last_listeners: listeners.len().max(2),
        });
    }

    let share_uri = format_share_uri(&code, &clean_addr);
    let invite_text = build_invite_text(&code, &clean_addr, val["track"]["title"].as_str());
    Ok(TogetherRoomState {
        role: "guest".into(),
        room_code: code,
        address: clean_addr,
        share_uri,
        invite_text,
        host_name,
        listeners,
        messages,
        track: val.get("track").cloned().filter(|v| !v.is_null()),
        position: val["position"].as_f64().unwrap_or(0.0),
        duration: val["duration"].as_f64(),
        paused: val["paused"].as_bool().unwrap_or(true),
        updated_at_ms: val["updatedAtMs"].as_u64().unwrap_or_else(now_ms),
    })
}

#[tauri::command]
pub async fn together_state(app: tauri::AppHandle) -> Result<Option<TogetherRoomState>, String> {
    let guest_req = {
        let guard = TOGETHER.lock().map_err(|e| e.to_string())?;
        match &*guard {
            TogetherMode::Idle => return Ok(None),
            TogetherMode::Host(h) => {
                let snap = crate::desktop::snapshot_for_together(&app);
                let mut names = vec![format!("{} (Host)", h.host_name)];
                if let Ok(mut map) = h.listeners.lock() {
                    map.retain(|_, at| at.elapsed() < Duration::from_secs(22));
                    for k in map.keys() {
                        if !names.contains(k) {
                            names.push(k.clone());
                        }
                    }
                }
                if let Ok(cl) = h.cloud_listeners.lock() {
                    for k in cl.iter() {
                        if !names.contains(k) {
                            names.push(k.clone());
                        }
                    }
                }
                let msgs = h.messages.lock().map(|m| m.clone()).unwrap_or_default();
                let share_uri = format_share_uri(&h.room_code, &h.address);
                let invite_text = build_invite_text(&h.room_code, &h.address, snap["track"]["title"].as_str());
                return Ok(Some(TogetherRoomState {
                    role: "host".into(),
                    room_code: h.room_code.clone(),
                    address: h.address.clone(),
                    share_uri,
                    invite_text,
                    host_name: h.host_name.clone(),
                    listeners: names,
                    messages: msgs,
                    track: snap.get("track").cloned().filter(|v| !v.is_null()),
                    position: snap["position"].as_f64().unwrap_or(0.0),
                    duration: snap["duration"].as_f64(),
                    paused: snap["paused"].as_bool().unwrap_or(true),
                    updated_at_ms: now_ms(),
                }));
            }
            TogetherMode::Guest(g) => (
                g.base_url.clone(),
                g.address.clone(),
                g.room_code.clone(),
                g.display_name.clone(),
            ),
        }
    };

    let (base_url, clean_addr, code, name) = guest_req;
    let url = format!(
        "{base_url}/api/together/state?code={}&name={}",
        code,
        url::form_urlencoded::byte_serialize(name.as_bytes()).collect::<String>()
    );
    let val: Value = crate::http_client()
        .get(&url)
        .timeout(Duration::from_secs(5))
        .send()
        .await
        .map_err(|e| format!("Koneksi ke host terputus: {e}"))?
        .json()
        .await
        .map_err(|_| "Respons host tidak valid.".to_string())?;

    let listeners: Vec<String> = val["listeners"]
        .as_array()
        .map(|a| a.iter().filter_map(|v| v.as_str().map(str::to_string)).collect())
        .unwrap_or_default();
    if let Ok(mut guard) = TOGETHER.lock() {
        if let TogetherMode::Guest(ref mut g) = *guard {
            g.last_listeners = listeners.len().max(2);
        }
    }
    let messages: Vec<TogetherMessage> = serde_json::from_value(val["messages"].clone()).unwrap_or_default();
    let host_name = val["hostName"].as_str().unwrap_or("Host Sela").to_string();
    let share_uri = format_share_uri(&code, &clean_addr);
    let invite_text = build_invite_text(&code, &clean_addr, val["track"]["title"].as_str());

    Ok(Some(TogetherRoomState {
        role: "guest".into(),
        room_code: code,
        address: clean_addr,
        share_uri,
        invite_text,
        host_name,
        listeners,
        messages,
        track: val.get("track").cloned().filter(|v| !v.is_null()),
        position: val["position"].as_f64().unwrap_or(0.0),
        duration: val["duration"].as_f64(),
        paused: val["paused"].as_bool().unwrap_or(true),
        updated_at_ms: val["updatedAtMs"].as_u64().unwrap_or_else(now_ms),
    }))
}

#[tauri::command]
pub async fn together_send_chat(text: String) -> Result<(), String> {
    let clean: String = text.trim().chars().take(180).collect();
    if clean.is_empty() {
        return Ok(());
    }
    let (base_url, code, sender) = match {
        let guard = TOGETHER.lock().map_err(|e| e.to_string())?;
        match &*guard {
            TogetherMode::Idle => return Err("Belum tergabung di room Listen Together.".into()),
            TogetherMode::Host(h) => {
                let host_sender = format!("{} (Host)", h.host_name);
                if let Ok(mut msgs) = h.messages.lock() {
                    msgs.push(TogetherMessage {
                        sender: host_sender.clone(),
                        text: clean.clone(),
                        ts_ms: now_ms(),
                    });
                    if msgs.len() > 30 {
                        let drain = msgs.len() - 30;
                        msgs.drain(0..drain);
                    }
                }
                (CLOUD_RELAY_ORIGIN.to_string(), h.room_code.clone(), host_sender)
            }
            TogetherMode::Guest(g) => (g.base_url.clone(), g.room_code.clone(), g.display_name.clone()),
        }
    } {
        tuple => tuple,
    };
    let url = format!("{base_url}/api/together/chat?code={code}");
    let _ = crate::http_client()
        .post(&url)
        .json(&json!({ "sender": sender, "text": clean }))
        .timeout(Duration::from_secs(4))
        .send()
        .await;
    Ok(())
}

#[tauri::command]
pub fn together_stop() -> Result<(), String> {
    let mut guard = TOGETHER.lock().map_err(|e| e.to_string())?;
    if let TogetherMode::Host(ref h) = *guard {
        h.stop.store(true, Ordering::Relaxed);
    }
    *guard = TogetherMode::Idle;
    Ok(())
}

// ── Wi-Fi Phone Remote Control ──────────────────────────────────────────────

const REMOTE_HTML: &str = r#"<!doctype html>
<html lang="id">
<head>
<meta charset="utf-8"/>
<meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no"/>
<title>Sela Remote</title>
<style>
  :root{--bg:#0e1015;--card:#181b23;--txt:#f3f4f6;--muted:#9ca3af;--acc:#a8c9f5;}
  *{box-sizing:border-box;-webkit-tap-highlight-color:transparent;}
  body{margin:0;min-height:100vh;background:radial-gradient(circle at top,#1d2333,var(--bg) 60%);color:var(--txt);font-family:system-ui,-apple-system,sans-serif;display:flex;justify-content:center;padding:20px 16px;}
  .wrap{width:100%;max-width:420px;display:flex;flex-direction:column;gap:16px;}
  .head{display:flex;align-items:center;justify-content:space-between;}
  .head h1{margin:0;font-size:18px;letter-spacing:-.02em;}
  .badge{font-size:11px;font-weight:700;padding:4px 10px;border-radius:999px;background:rgba(168,201,245,.16);color:var(--acc);border:1px solid rgba(168,201,245,.3);}
  .card{background:rgba(24,27,35,.88);border:1px solid rgba(255,255,255,.1);border-radius:22px;padding:18px;display:flex;flex-direction:column;gap:14px;backdrop-filter:blur(18px);}
  .art{width:100%;aspect-ratio:1;border-radius:16px;object-fit:cover;background:#11131a;}
  .meta strong{display:block;font-size:19px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis;}
  .meta span{display:block;font-size:13.5px;color:var(--muted);margin-top:3px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis;}
  .seek-row{display:flex;align-items:center;gap:10px;font-size:11.5px;color:var(--muted);}
  input[type=range]{flex:1;accent-color:var(--acc);height:6px;}
  .controls{display:flex;align-items:center;justify-content:center;gap:18px;padding:4px 0;}
  .btn{border:0;border-radius:999px;width:54px;height:54px;background:rgba(255,255,255,.08);color:var(--txt);font-size:20px;cursor:pointer;display:grid;place-items:center;}
  .btn.play{width:68px;height:68px;background:var(--acc);color:#09192b;font-size:26px;font-weight:700;}
  .btn:active{transform:scale(.93);}
  .vol-row{display:flex;align-items:center;gap:10px;font-size:13px;color:var(--muted);}
</style>
</head>
<body>
<div class="wrap">
  <div class="head"><h1>Sela Remote</h1><span id="qual" class="badge">Connected</span></div>
  <div class="card">
    <img id="art" class="art" alt=""/>
    <div class="meta"><strong id="title">Tidak ada lagu</strong><span id="artist">Putar lagu di Sela Desktop</span></div>
    <div class="seek-row"><span id="pos">0:00</span><input id="seek" type="range" min="0" max="100" value="0"/><span id="dur">0:00</span></div>
    <div class="controls">
      <button class="btn" aria-label="Previous" onclick="cmd('prev')"><svg width="22" height="22" viewBox="0 0 24 24" fill="currentColor"><path d="M6 6h2v12H6zm3.5 6 8.5 6V6z"/></svg></button>
      <button id="playBtn" class="btn play" aria-label="Play or Pause" onclick="cmd('toggle')"><svg width="26" height="26" viewBox="0 0 24 24" fill="currentColor"><path d="M8 5v14l11-7z"/></svg></button>
      <button class="btn" aria-label="Next" onclick="cmd('next')"><svg width="22" height="22" viewBox="0 0 24 24" fill="currentColor"><path d="m6 18 8.5-6L6 6v12zM16 6v12h2V6h-2z"/></svg></button>
    </div>
    <div class="vol-row"><svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><polygon points="11 5 6 9 2 9 2 15 6 15 11 19 11 5"/><path d="M15.54 8.46a5 5 0 0 1 0 7.07"/><path d="M19.07 4.93a10 10 0 0 1 0 14.14"/></svg><input id="vol" type="range" min="0" max="100" value="80"/><span id="volTxt">80%</span></div>
  </div>
</div>
<script>
const pin = new URLSearchParams(location.search).get('pin') || '';
const fmt = s => { s = Math.max(0, Math.floor(s||0)); return Math.floor(s/60)+':'+String(s%60).padStart(2,'0'); };
let seeking = false, volDrag = false;
async function cmd(action, value){
  const q = value !== undefined ? `&value=${encodeURIComponent(value)}` : '';
  await fetch(`/api/remote/cmd?pin=${encodeURIComponent(pin)}&action=${action}${q}`, {method:'POST'});
  setTimeout(poll, 160);
}
document.getElementById('seek').addEventListener('pointerdown', ()=> seeking = true);
document.getElementById('seek').addEventListener('change', e => { seeking = false; cmd('seek', e.target.value); });
document.getElementById('vol').addEventListener('pointerdown', ()=> volDrag = true);
document.getElementById('vol').addEventListener('input', e => { document.getElementById('volTxt').textContent = e.target.value + '%'; });
document.getElementById('vol').addEventListener('change', e => { volDrag = false; cmd('volume', e.target.value); });
async function poll(){
  try{
    const r = await fetch(`/api/remote/state?pin=${encodeURIComponent(pin)}`);
    if(!r.ok) return;
    const s = await r.json();
    const t = s.track;
    document.getElementById('title').textContent = t ? t.title : 'Sela Siap';
    document.getElementById('artist').textContent = t ? (t.channel || 'Sela') : 'Pilih lagu di Desktop';
    const art = document.getElementById('art');
    if(t && t.id && t.id.length === 11){ art.src = `https://i.ytimg.com/vi/${t.id}/hqdefault.jpg`; }
    else if(s.audioInfo && s.audioInfo.artworkUrl){ art.src = s.audioInfo.artworkUrl; }
    document.getElementById('playBtn').innerHTML = s.paused
      ? '<svg width="26" height="26" viewBox="0 0 24 24" fill="currentColor"><path d="M8 5v14l11-7z"/></svg>'
      : '<svg width="26" height="26" viewBox="0 0 24 24" fill="currentColor"><rect x="6" y="5" width="4" height="14" rx="1.2"/><rect x="14" y="5" width="4" height="14" rx="1.2"/></svg>';
    const dur = s.duration || 0;
    const pos = s.position || 0;
    document.getElementById('pos').textContent = fmt(pos);
    document.getElementById('dur').textContent = fmt(dur);
    if(!seeking){ const el = document.getElementById('seek'); el.max = Math.max(1, Math.round(dur)); el.value = Math.round(pos); }
    if(!volDrag && typeof s.volume === 'number'){ document.getElementById('vol').value = Math.round(s.volume); document.getElementById('volTxt').textContent = Math.round(s.volume)+'%'; }
    const q = s.audioInfo;
    document.getElementById('qual').textContent = q ? (q.lossless ? 'LOSSLESS' : (q.sourceName || q.codec || 'Audio')) : 'Connected';
  }catch{}
}
poll();
setInterval(poll, 1000);
</script>
</body>
</html>"#;

#[tauri::command]
pub fn remote_start(app: tauri::AppHandle) -> Result<RemoteHostInfo, String> {
    remote_stop()?;
    let listener = TcpListener::bind("0.0.0.0:0")
        .map_err(|e| format!("Gagal membuka port Wi-Fi Remote: {e}"))?;
    let port = listener
        .local_addr()
        .map_err(|e| e.to_string())?
        .port();
    listener
        .set_nonblocking(true)
        .map_err(|e| e.to_string())?;

    let ip = detect_lan_ip();
    let pin = generate_pin();
    let address = format!("{ip}:{port}");
    let url = format!("http://{address}/?pin={pin}");
    let info = RemoteHostInfo {
        url,
        address,
        pin: pin.clone(),
    };
    let stop = Arc::new(AtomicBool::new(false));
    let stop_srv = Arc::clone(&stop);
    let pin_srv = pin;
    let app_srv = app;

    std::thread::spawn(move || {
        while !stop_srv.load(Ordering::Relaxed) {
            match listener.accept() {
                Ok((mut stream, _)) => {
                    if let Some((method, path, _body)) = read_http_request(&mut stream) {
                        let req_pin = query_param(&path, "pin").unwrap_or_default();
                        if req_pin != pin_srv {
                            write_http(stream, "403 Forbidden", "text/plain", "PIN Remote tidak valid.");
                            continue;
                        }
                        if path.starts_with("/api/remote/state") {
                            let snap = crate::desktop::snapshot_for_together(&app_srv);
                            write_http(stream, "200 OK", "application/json", &snap.to_string());
                        } else if method == "POST" && path.starts_with("/api/remote/cmd") {
                            let action = query_param(&path, "action").unwrap_or_default();
                            let value = query_param(&path, "value").and_then(|v| v.parse::<f64>().ok());
                            match crate::desktop::execute_remote_action(&app_srv, &action, value) {
                                Ok(()) => write_http(stream, "200 OK", "application/json", r#"{"ok":true}"#),
                                Err(err) => write_http(
                                    stream,
                                    "400 Bad Request",
                                    "application/json",
                                    &json!({ "error": err }).to_string(),
                                ),
                            }
                        } else if path == "/" || path.starts_with("/?") {
                            write_http(stream, "200 OK", "text/html", REMOTE_HTML);
                        } else {
                            write_http(stream, "404 Not Found", "text/plain", "Not Found");
                        }
                    }
                }
                Err(ref e) if e.kind() == std::io::ErrorKind::WouldBlock => {
                    std::thread::sleep(Duration::from_millis(35));
                }
                Err(_) => break,
            }
        }
    });

    if let Ok(mut guard) = REMOTE.lock() {
        *guard = Some(ActiveRemote {
            info: info.clone(),
            stop,
        });
    }
    Ok(info)
}

#[tauri::command]
pub fn remote_status() -> Result<Option<RemoteHostInfo>, String> {
    let guard = REMOTE.lock().map_err(|e| e.to_string())?;
    Ok(guard.as_ref().map(|r| r.info.clone()))
}

#[tauri::command]
pub fn remote_stop() -> Result<(), String> {
    let mut guard = REMOTE.lock().map_err(|e| e.to_string())?;
    if let Some(active) = guard.take() {
        active.stop.store(true, Ordering::Relaxed);
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_sela_together_share_uri_and_manual_address() {
        let (base, addr, code) =
            normalize_guest_target("sela-together://192.168.1.25:51234/sela-ab12", "").unwrap();
        assert_eq!(base, "http://192.168.1.25:51234");
        assert_eq!(addr, "192.168.1.25:51234");
        assert_eq!(code, "SELA-AB12");

        let (base2, addr2, code2) =
            normalize_guest_target("https://demo.trycloudflare.com/", "sela-99zz").unwrap();
        assert_eq!(base2, "https://demo.trycloudflare.com");
        assert_eq!(addr2, "https://demo.trycloudflare.com/");
        assert_eq!(code2, "SELA-99ZZ");

        assert!(normalize_guest_target("192.168.1.10:8080", "").is_err());
    }

    #[test]
    fn builds_clean_discord_invite_text() {
        let invite = build_invite_text("SELA-7K2M", "192.168.1.8:48210", Some("Always"));
        assert!(invite.contains("SELA-7K2M"));
        assert!(invite.contains("sela-together://192.168.1.8:48210/SELA-7K2M"));
        assert!(invite.contains("Always"));
    }
}
