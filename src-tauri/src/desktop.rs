use crate::{
    audio_fx, discord, extractor,
    library::{Entry, Track},
    offline, player, queue, smtc, sources, video_surface, youtube, Store,
};
use std::{
    sync::Mutex,
    time::{Duration, Instant},
};
use tauri::Manager;

#[derive(Clone)]
struct Source {
    video: String,
    audio: Option<String>,
    user_agent: Option<String>,
    manifest: Option<String>,
    headers: Vec<(String, String)>,
}

impl Source {
    fn simple(video: String) -> Self {
        Self {
            video,
            audio: None,
            user_agent: None,
            manifest: None,
            headers: Vec::new(),
        }
    }
}
struct Prepared {
    id: String,
    mode: String,
    source: Source,
    at: Instant,
}
struct Playback {
    generation: u64,
    active_id: Option<i64>,
    track: Option<Track>,
    entry_id: Option<i64>,
    loading: bool,
    paused: bool,
    ended: bool,
    error: Option<String>,
    repeat: String,
    autoplay: bool,
    mode: String,
    failures: u8,
    position: f64,
    duration: Option<f64>,
    source: Option<Source>,
    local: bool,
    local_queue: Vec<String>,
    local_index: usize,
    prepared: Option<Prepared>,
    preparing: Option<(u64, String, String)>,
    recorded: bool,
    rollback: Option<(String, Source, f64)>,
    consume_once: bool,
    history_revision: u64,
    listening_session: u64,
    audio_info: Option<serde_json::Value>,
    pending_seek: Option<f64>,
}
impl Default for Playback {
    fn default() -> Self {
        Self {
            generation: 0,
            active_id: None,
            track: None,
            entry_id: None,
            loading: false,
            paused: true,
            ended: false,
            error: None,
            repeat: "off".into(),
            autoplay: true,
            mode: "audio".into(),
            failures: 0,
            position: 0.0,
            duration: None,
            source: None,
            local: false,
            local_queue: Vec::new(),
            local_index: 0,
            prepared: None,
            preparing: None,
            recorded: false,
            rollback: None,
            consume_once: false,
            history_revision: 0,
            listening_session: 0,
            audio_info: None,
            pending_seek: None,
        }
    }
}
impl Playback {
    fn accept_end(&mut self, id: i64) -> bool {
        if self.active_id != Some(id) {
            return false;
        }
        self.active_id = None;
        true
    }
    fn retry_allowed(&self) -> bool {
        !self.paused && !self.local && self.failures < 2
    }
}
struct Engine {
    player: player::Player,
    state: Playback,
    surface: isize,
    bounds: (f64, f64, f64, f64, bool),
}
fn lock(app: &tauri::AppHandle) -> Result<tauri::State<'_, Mutex<Engine>>, String> {
    Ok(app.state::<Mutex<Engine>>())
}
fn premature_end(position: f64, duration: Option<f64>) -> bool {
    duration.is_some_and(|duration| duration - position > 2.0)
}
fn restart_previous(position: f64) -> bool {
    position > 3.0
}
fn valid_id(id: &str) -> bool {
    id.len() == 11
        && id
            .bytes()
            .all(|b| b.is_ascii_alphanumeric() || b == b'_' || b == b'-')
}

static STREAM_CACHE: std::sync::LazyLock<
    Mutex<std::collections::HashMap<(String, String, String), (Instant, Source, serde_json::Value)>>,
> = std::sync::LazyLock::new(|| Mutex::new(std::collections::HashMap::new()));

static INNERTUBE_FAILED: std::sync::LazyLock<Mutex<std::collections::HashMap<String, Instant>>> =
    std::sync::LazyLock::new(|| Mutex::new(std::collections::HashMap::new()));

static INNERTUBE_VISITOR: std::sync::LazyLock<Mutex<Option<String>>> =
    std::sync::LazyLock::new(|| Mutex::new(None));

/// YouTube refuses the anonymous player call without a visitor identity; one per process is enough.
async fn innertube_visitor() -> Option<String> {
    if let Ok(cache) = INNERTUBE_VISITOR.lock() {
        if let Some(visitor) = cache.as_ref() {
            return Some(visitor.clone());
        }
    }
    let visitor = crate::http_client()
        .post("https://youtubei.googleapis.com/youtubei/v1/visitor_id?prettyPrint=false")
        .json(&serde_json::json!({
            "context": { "client": { "clientName": "WEB", "clientVersion": "2.20241202.00.00", "hl": "en", "gl": "US" } }
        }))
        .timeout(Duration::from_secs(3))
        .send()
        .await
        .ok()?
        .json::<serde_json::Value>()
        .await
        .ok()?
        .pointer("/responseContext/visitorData")?
        .as_str()?
        .to_string();
    if let Ok(mut cache) = INNERTUBE_VISITOR.lock() {
        *cache = Some(visitor.clone());
    }
    Some(visitor)
}

fn cache_evict_stream(id: &str) {
    if let Ok(mut map) = STREAM_CACHE.lock() {
        map.retain(|(k_id, _, _), _| k_id != id);
    }
}

fn mark_innertube_failed(id: &str) {
    if let Ok(mut map) = INNERTUBE_FAILED.lock() {
        map.insert(id.to_string(), Instant::now());
        if map.len() > 128 {
            map.retain(|_, at| at.elapsed() < Duration::from_secs(15 * 60));
        }
    }
}

fn is_innertube_failed(id: &str) -> bool {
    if let Ok(mut map) = INNERTUBE_FAILED.lock() {
        if let Some(at) = map.get(id) {
            if at.elapsed() < Duration::from_secs(15 * 60) {
                return true;
            }
            map.remove(id);
        }
    }
    false
}

fn cache_get_stream(id: &str, mode: &str, quality: &str) -> Option<(Source, serde_json::Value)> {
    let mut map = STREAM_CACHE.lock().ok()?;
    let key = (id.to_string(), mode.to_string(), quality.to_string());
    if let Some((at, src, info)) = map.get(&key) {
        if at.elapsed() < Duration::from_secs(15 * 60) {
            return Some((src.clone(), info.clone()));
        }
        map.remove(&key);
    }
    None
}

fn cache_put_stream(id: &str, mode: &str, quality: &str, src: &Source, info: &serde_json::Value) {
    if let Ok(mut map) = STREAM_CACHE.lock() {
        if map.len() >= 64 {
            map.retain(|_, (at, _, _)| at.elapsed() < Duration::from_secs(15 * 60));
            if map.len() >= 64 {
                if let Some(oldest_key) = map
                    .iter()
                    .min_by_key(|(_, (at, _, _))| *at)
                    .map(|(k, _)| k.clone())
                {
                    map.remove(&oldest_key);
                }
            }
        }
        map.insert(
            (id.to_string(), mode.to_string(), quality.to_string()),
            (Instant::now(), src.clone(), info.clone()),
        );
    }
}

async fn search_ytm_fast(query: &str) -> Option<serde_json::Value> {
    let q = query.trim();
    if q.is_empty() || q.len() > 200 {
        return None;
    }
    let body = serde_json::json!({
        "context": {
            "client": {
                "clientName": "WEB_REMIX",
                "clientVersion": "1.20260401.01.00",
                "hl": "en",
                "gl": "ID"
            }
        },
        "query": q
    });
    let val: serde_json::Value = crate::http_client()
        .post("https://music.youtube.com/youtubei/v1/search?prettyPrint=false")
        .header("Origin", "https://music.youtube.com")
        .header("Referer", "https://music.youtube.com/")
        .json(&body)
        .timeout(Duration::from_secs(5))
        .send()
        .await
        .ok()?
        .json()
        .await
        .ok()?;
    let mut entries: Vec<serde_json::Value> = Vec::new();
    let mut seen = std::collections::HashSet::new();
    fn collect_renderers(
        v: &serde_json::Value,
        entries: &mut Vec<serde_json::Value>,
        seen: &mut std::collections::HashSet<String>,
    ) {
        if entries.len() >= 20 {
            return;
        }
        match v {
            serde_json::Value::Object(map) => {
                if let Some(item) = map.get("musicResponsiveListItemRenderer") {
                    let vid = item
                        .pointer("/playlistItemData/videoId")
                        .or_else(|| item.pointer("/overlay/musicItemThumbnailOverlayRenderer/content/musicPlayButtonRenderer/playNavigationEndpoint/watchEndpoint/videoId"))
                        .and_then(|x| x.as_str());
                    if let Some(id) = vid.filter(|s| valid_id(s)) {
                        if seen.insert(id.to_string()) {
                            let title = item
                                .pointer("/flexColumns/0/musicResponsiveListItemFlexColumnRenderer/text/runs/0/text")
                                .and_then(|x| x.as_str())
                                .unwrap_or("")
                                .trim();
                            let channel = item
                                .pointer("/flexColumns/1/musicResponsiveListItemFlexColumnRenderer/text/runs")
                                .and_then(|x| x.as_array())
                                .and_then(|runs| {
                                    runs.iter()
                                        .filter_map(|r| r["text"].as_str())
                                        .find(|t| {
                                            let tr = t.trim();
                                            !tr.is_empty()
                                                && tr != "•"
                                                && tr != "·"
                                                && !matches!(
                                                    tr.to_lowercase().as_str(),
                                                    "song" | "video" | "lagu" | "single" | "album"
                                                )
                                                && !tr.contains(':')
                                        })
                                })
                                .map(str::trim);
                            if !title.is_empty() {
                                entries.push(serde_json::json!({
                                    "id": id,
                                    "title": title,
                                    "channel": channel,
                                }));
                            }
                        }
                    }
                }
                for child in map.values() {
                    collect_renderers(child, entries, seen);
                }
            }
            serde_json::Value::Array(arr) => {
                for child in arr {
                    collect_renderers(child, entries, seen);
                }
            }
            _ => {}
        }
    }
    collect_renderers(&val, &mut entries, &mut seen);
    if entries.is_empty() {
        return None;
    }
    Some(serde_json::json!({ "entries": entries }))
}

#[tauri::command]
pub async fn search(query: String, app: tauri::AppHandle) -> Result<serde_json::Value, String> {
    if let Some(fast) = search_ytm_fast(&query).await {
        return Ok(fast);
    }
    let argument = youtube::search_argument(&query)?;
    let executable = app
        .path()
        .resource_dir()
        .map_err(|e| e.to_string())?
        .join("yt-dlp.exe");
    let mut command = tokio::process::Command::new(executable);
    command.args([
        "--ignore-config",
        "--flat-playlist",
        "--dump-single-json",
        "--socket-timeout",
        "15",
        "--retries",
        "0",
        "--playlist-end",
        "20",
        "--",
        &argument,
    ]);
    command.kill_on_drop(true);
    #[cfg(windows)]
    command.creation_flags(0x08000000);
    let output = extractor::run(&mut command, 4 * 1024 * 1024, 40).await?;
    serde_json::from_slice(&output).map_err(|_| "Respons YouTube tidak valid".into())
}

struct InnertubeClient {
    name: &'static str,
    version: &'static str,
    client_id: &'static str,
    user_agent: &'static str,
    device_make: &'static str,
    device_model: &'static str,
    os_name: &'static str,
    os_version: &'static str,
    android_sdk: Option<u32>,
}

const FAST_INNERTUBE_CLIENTS: [InnertubeClient; 4] = [
    // Same first client selected by InnerTubeX on device: direct audio URLs, no watch page or
    // JavaScript decipher pass. The older clients remain fallbacks for videos VISIONOS refuses.
    InnertubeClient {
        name: "VISIONOS",
        version: "0.1",
        client_id: "101",
        user_agent: "Mozilla/5.0 (Macintosh; Intel Mac OS X 14_6) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.5 Safari/605.1.15",
        device_make: "Apple",
        device_model: "RealityDevice14,1",
        os_name: "VISION_OS",
        os_version: "1.3",
        android_sdk: None,
    },
    InnertubeClient {
        name: "ANDROID_VR",
        version: "1.65.10",
        client_id: "28",
        user_agent: "com.google.android.apps.youtube.vr.oculus/1.65.10 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
        device_make: "Oculus",
        device_model: "Quest 3",
        os_name: "Android",
        os_version: "12L",
        android_sdk: Some(32),
    },
    InnertubeClient {
        name: "IOS",
        version: "21.29.1",
        client_id: "5",
        user_agent: "com.google.ios.youtube/21.29.1 (iPhone16,2; U; CPU iOS 18_5 like Mac OS X;)",
        device_make: "Apple",
        device_model: "iPhone16,2",
        os_name: "iPhone",
        os_version: "18.5.0.22F76",
        android_sdk: None,
    },
    InnertubeClient {
        name: "ANDROID",
        version: "21.26.364",
        client_id: "3",
        user_agent: "com.google.android.youtube/21.26.364 (Linux; U; Android 15; en_US; Pixel 9 Pro; Build/AP4A.250205.002; Cronet/132.0.6834.79) gzip",
        device_make: "Google",
        device_model: "Pixel 9 Pro",
        os_name: "Android",
        os_version: "15",
        android_sdk: Some(35),
    },
];

async fn extract_yt_innertube_fast(
    id: &str,
    audio_quality: &str,
) -> Option<(Source, serde_json::Value)> {
    if !valid_id(id) || is_innertube_failed(id) {
        return None;
    }
    let visitor = innertube_visitor().await;
    for client in FAST_INNERTUBE_CLIENTS.iter() {
        let mut client_ctx = serde_json::json!({
            "clientName": client.name,
            "clientVersion": client.version,
            "hl": "en",
            "gl": "US"
        });
        if !client.device_make.is_empty() {
            client_ctx["deviceMake"] = serde_json::json!(client.device_make);
            client_ctx["deviceModel"] = serde_json::json!(client.device_model);
            client_ctx["osName"] = serde_json::json!(client.os_name);
            client_ctx["osVersion"] = serde_json::json!(client.os_version);
        }
        if let Some(sdk) = client.android_sdk {
            client_ctx["androidSdkVersion"] = serde_json::json!(sdk);
        }
        if let Some(visitor) = visitor.as_deref() {
            client_ctx["visitorData"] = serde_json::json!(visitor);
        }
        let body = serde_json::json!({
            "context": { "client": client_ctx },
            "videoId": id,
            "contentCheckOk": true,
            "racyCheckOk": true
        });
        let mut request = crate::http_client()
            .post("https://youtubei.googleapis.com/youtubei/v1/player?prettyPrint=false")
            .header("User-Agent", client.user_agent)
            .header("X-YouTube-Client-Name", client.client_id)
            .header("X-YouTube-Client-Version", client.version)
            .header("X-Goog-Api-Format-Version", "2")
            .json(&body);
        if let Some(visitor) = visitor.as_deref() {
            request = request.header("X-Goog-Visitor-Id", visitor);
        }
        let resp = request
            .timeout(Duration::from_secs(4))
            .send()
            .await
            .ok();
        let Some(resp) = resp else { continue };
        let Ok(val) = resp.json::<serde_json::Value>().await else { continue };
        if val["playabilityStatus"]["status"].as_str() != Some("OK") {
            continue;
        }
        let Some(formats) = val["streamingData"]["adaptiveFormats"].as_array() else {
            continue;
        };
        let mut candidates: Vec<(String, String, u32, Option<u32>, bool)> = Vec::new();
        for f in formats {
            let mime = f["mimeType"].as_str().unwrap_or("");
            if !mime.starts_with("audio/") {
                continue;
            }
            let Some(url) = f["url"].as_str().map(str::trim) else {
                continue;
            };
            if !url.starts_with("https://") || url.chars().any(char::is_control) {
                continue;
            }
            let bitrate = f["averageBitrate"]
                .as_u64()
                .or_else(|| f["bitrate"].as_u64())
                .unwrap_or(0) as u32;
            let sample_rate = f["audioSampleRate"]
                .as_str()
                .and_then(|s| s.parse::<u32>().ok())
                .or_else(|| f["audioSampleRate"].as_u64().map(|v| v as u32));
            let is_opus = mime.to_lowercase().contains("opus");
            candidates.push((url.to_string(), mime.to_string(), bitrate, sample_rate, is_opus));
        }
        if candidates.is_empty() {
            continue;
        }
        let Some(chosen) = (match audio_quality {
            "saver" => candidates
                .iter()
                .filter(|c| c.2 > 0 && c.2 <= 96_000)
                .max_by_key(|c| c.2)
                .or_else(|| candidates.iter().min_by_key(|c| c.2)),
            "standard" => candidates
                .iter()
                .filter(|c| c.2 > 0 && c.2 <= 165_000)
                .max_by_key(|c| (c.4, c.2))
                .or_else(|| candidates.iter().max_by_key(|c| (c.4, c.2))),
            _ => candidates.iter().max_by_key(|c| (c.4, c.2)),
        }) else {
            continue;
        };
        // BitChord strategy: ANDROID_VR googlevideo URLs return HTTP 403 on unbounded GET
        // (causing libmpv to fail and fall back to 3-4s yt-dlp.exe), but serve bounded
        // &range=start-end chunks at ~1.8-5 MB/s. Registering with stream_proxy probes +
        // pre-buffers the first 128 KiB (~8s of Opus) in ONE ~150ms round-trip!
        let (final_url, final_ua) = if let Some(proxied) =
            crate::stream_proxy::register_ranged_stream(&chosen.0, client.user_agent, &chosen.1)
                .await
        {
            (proxied, None)
        } else {
            let probe_ok = crate::http_client()
                .get(&chosen.0)
                .header("User-Agent", client.user_agent)
                .header("Range", "bytes=0-1")
                .timeout(Duration::from_secs(2))
                .send()
                .await
                .map(|r| r.status().is_success() || r.status().as_u16() == 206)
                .unwrap_or(false);
            if !probe_ok {
                continue;
            }
            (chosen.0.clone(), Some(client.user_agent.to_string()))
        };
        let codec = if chosen.4 { "OPUS" } else { "AAC" };
        let kbps = if chosen.2 > 0 {
            Some((chosen.2 as f64 / 1000.0).round() as u32)
        } else {
            None
        };
        let info = serde_json::json!({
            "codec": codec,
            "bitrateKbps": kbps,
            "sampleRate": chosen.3.unwrap_or(48_000),
            "lossless": false,
            "sourceId": "builtin_youtube",
            "sourceName": "YouTube Music",
            "sourceKind": "youtube",
            "qualityLabel": match kbps {
                Some(k) => format!("{codec} · {k} kbps"),
                None => format!("YouTube Music · {codec}"),
            },
        });
        return Some((
            Source {
                video: final_url,
                audio: None,
                user_agent: final_ua,
                manifest: None,
                headers: Vec::new(),
            },
            info,
        ));
    }
    mark_innertube_failed(id);
    None
}

async fn extract_yt_only(app: &tauri::AppHandle, id: &str, mode: &str, audio_quality: &str) -> Result<Source, String> {
    if mode != "video" && valid_id(id) {
        if let Some((src, _info)) = extract_yt_innertube_fast(id, audio_quality).await {
            return Ok(src);
        }
    }
    let format_selector = if mode == "video" {
        "bestvideo[height<=1080][protocol*=m3u8]+bestaudio[protocol*=m3u8]/bestvideo[height<=1080]+bestaudio/best[height<=1080]"
    } else {
        match audio_quality {
            "saver" => "worstaudio[protocol*=m3u8]/bestaudio[abr<=96]/bestaudio",
            "standard" => "bestaudio[protocol*=m3u8]/bestaudio[abr<=160]/bestaudio",
            _ => "bestaudio[protocol*=m3u8]/bestaudio[acodec*=opus]/bestaudio",
        }
    };
    let dir = app.path().resource_dir().map_err(|e| e.to_string())?;
    let mut command = tokio::process::Command::new(dir.join("yt-dlp.exe"));
    let target = if valid_id(id) {
        format!("https://www.youtube.com/watch?v={id}")
    } else {
        id.to_string()
    };
    command.args([
        "--js-runtimes",
        &format!("node:{}", dir.join("node.exe").display()),
        "--ignore-config",
        "--no-playlist",
        "--get-url",
        "-f",
        format_selector,
        "--socket-timeout",
        "15",
        "--retries",
        "0",
        "--",
        &target,
    ]);
    command.kill_on_drop(true);
    #[cfg(windows)]
    command.creation_flags(0x08000000);
    let bytes = extractor::run(&mut command, 64 * 1024, 45).await?;
    let text = String::from_utf8(bytes).map_err(|_| "URL media tidak valid")?;
    let urls: Vec<_> = text.lines().filter(|line| !line.is_empty()).collect();
    if urls.is_empty()
        || urls.len() > 2
        || urls
            .iter()
            .any(|url| !url.starts_with("https://") || url.chars().any(char::is_control))
    {
        return Err("URL media tidak aman".into());
    }
    Ok(Source {
        video: urls[0].into(),
        audio: urls.get(1).map(|s| (*s).into()),
        user_agent: None,
        manifest: None,
        headers: Vec::new(),
    })
}

fn set_engine_audio_info(app: &tauri::AppHandle, info: serde_json::Value) {
    if let Some(managed) = app.try_state::<Mutex<Engine>>() {
        if let Ok(mut engine) = managed.lock() {
            engine.state.audio_info = Some(info);
        }
    }
}

async fn extract(app: &tauri::AppHandle, id: &str, mode: &str) -> Result<Source, String> {
    if id.starts_with("saavn:") {
        let stream = sources::resolve_saavn_by_id(id)
            .await
            .ok_or_else(|| "Gagal memuat stream JioSaavn untuk lagu ini.".to_string())?;
        set_engine_audio_info(
            app,
            serde_json::json!({
                "codec": stream.codec,
                "bitrateKbps": stream.kbps,
                "sampleRate": stream.sample_rate,
                "bitDepth": stream.bit_depth,
                "lossless": stream.is_lossless,
                "sourceId": stream.source_id,
                "sourceName": stream.source_name,
                "sourceKind": stream.source_kind,
                "qualityLabel": stream.quality_label,
                "artworkUrl": stream.thumbnail,
            }),
        );
        return Ok(Source {
            video: stream.url,
            audio: None,
            user_agent: None,
            manifest: stream.manifest,
            headers: stream.headers.into_iter().collect(),
        });
    }
    if id.starts_with("addon:") {
        let store = app
            .try_state::<Store>()
            .ok_or_else(|| "Store tidak tersedia.".to_string())?;
        let stream = sources::resolve_addon_by_id(&store, id)
            .await
            .ok_or_else(|| "Gagal memuat stream dari server addon.".to_string())?;
        set_engine_audio_info(
            app,
            serde_json::json!({
                "codec": stream.codec,
                "bitrateKbps": stream.kbps,
                "sampleRate": stream.sample_rate,
                "bitDepth": stream.bit_depth,
                "lossless": stream.is_lossless,
                "sourceId": stream.source_id,
                "sourceName": stream.source_name,
                "sourceKind": stream.source_kind,
                "qualityLabel": stream.quality_label,
                "artworkUrl": stream.thumbnail,
            }),
        );
        return Ok(Source {
            video: stream.url,
            audio: None,
            user_agent: None,
            manifest: stream.manifest,
            headers: stream.headers.into_iter().collect(),
        });
    }
    if mode != "video" {
        if let Some(store) = app.try_state::<Store>() {
            if let Ok(db) = store.0.lock() {
                if let Some(path) = offline::local_path(&db, id) {
                    set_engine_audio_info(
                        app,
                        serde_json::json!({
                            "sourceId": "offline",
                            "sourceName": "Offline Cache",
                            "sourceKind": "offline",
                        }),
                    );
                    return Ok(Source::simple(path.to_string_lossy().into()));
                }
            }
        }
    }
    let audio_quality = app
        .try_state::<Store>()
        .and_then(|s| s.0.lock().ok().map(|db| audio_fx::read(&db).audio_quality))
        .unwrap_or_else(|| "lossless".into());

    // Instant 0ms hit from 15-minute stream cache
    if let Some((cached_src, cached_info)) = cache_get_stream(id, mode, &audio_quality) {
        set_engine_audio_info(app, cached_info);
        return Ok(cached_src);
    }

    // Lossless-first with minimal loading: for "lossless", "highest", and "high",
    // check Lossless Addons / Hi-Fi AND pre-buffer YouTube Opus (ANDROID_VR + chunked proxy)
    // IN PARALLEL from t = 0ms. If Lossless exists, play Lossless immediately; if not,
    // pre-buffered YouTube Opus starts instantly with zero extra delay!
    if mode != "video" && matches!(audio_quality.as_str(), "lossless" | "highest" | "high") {
        let (mut track_meta, active_gen) = app
            .try_state::<Mutex<Engine>>()
            .and_then(|m| {
                m.lock()
                    .ok()
                    .map(|e| (e.state.track.clone().filter(|t| t.id == id), e.state.generation))
            })
            .unwrap_or((None, 0));
        if track_meta.is_none() {
            if let Some(store) = app.try_state::<Store>() {
                if let Ok(db) = store.0.lock() {
                    track_meta = db
                        .query_row(
                            "SELECT video_id, title, channel FROM queue_entries WHERE video_id = ?1 ORDER BY id DESC LIMIT 1",
                            [id],
                            |r| {
                                Ok(Track {
                                    id: r.get(0)?,
                                    title: r.get(1)?,
                                    channel: r.get(2)?,
                                })
                            },
                        )
                        .ok();
                }
            }
        }

        // Race YouTube fast Innertube extraction AND Lossless/Hi-Fi upgrade IN PARALLEL!
        let app_yt = app.clone();
        let id_yt = id.to_string();
        let mode_yt = mode.to_string();
        let q_yt = audio_quality.clone();
        let yt_task = tokio::spawn(async move {
            if let Some((src, info)) = extract_yt_innertube_fast(&id_yt, &q_yt).await {
                return Ok((src, info));
            }
            let src = extract_yt_only(&app_yt, &id_yt, &mode_yt, &q_yt).await?;
            let info = serde_json::json!({
                "sourceId": "builtin_youtube",
                "sourceName": "YouTube Music",
                "sourceKind": "youtube",
                "lossless": false,
                "qualityLabel": "Standard · YouTube Music",
            });
            Ok::<(Source, serde_json::Value), String>((src, info))
        });

        if let Some(tr) = track_meta {
            let tier = if audio_quality == "lossless" || audio_quality == "highest" {
                "lossless".to_string()
            } else {
                "high".to_string()
            };
            let app_up = app.clone();
            let tr_title = tr.title.clone();
            let tr_artist = tr.channel.clone().unwrap_or_default();
            let up_task = tokio::spawn(async move {
                let store = app_up.try_state::<Store>()?;
                sources::resolve_best_upgrade_core(tr_title, tr_artist, None, tier, &store)
                    .await
                    .ok()
                    .flatten()
            });

            // Prioritize Lossless/Hi-Fi check first (up to 550ms while YouTube Opus pre-buffers in parallel):
            // - Lossless/Hi-Fi found <= 550ms -> play immediately!
            // - No Lossless (None) -> pre-buffered YouTube Opus plays instantly!
            // - Slow server (> 550ms) -> start pre-buffered Opus immediately & hot-swap to Lossless in background!
            let mut up_handle = up_task;
            match tokio::time::timeout(Duration::from_millis(550), &mut up_handle).await {
                Ok(Ok(Some(upgraded))) => {
                    yt_task.abort();
                    let info = serde_json::json!({
                        "codec": upgraded.codec,
                        "bitrateKbps": upgraded.kbps,
                        "sampleRate": upgraded.sample_rate,
                        "bitDepth": upgraded.bit_depth,
                        "lossless": upgraded.is_lossless,
                        "sourceId": upgraded.source_id,
                        "sourceName": upgraded.source_name,
                        "sourceKind": upgraded.source_kind,
                        "qualityLabel": upgraded.quality_label,
                    });
                    let src = Source {
                        video: upgraded.url,
                        audio: None,
                        user_agent: None,
                        manifest: upgraded.manifest,
                        headers: upgraded.headers.into_iter().collect(),
                    };
                    cache_put_stream(id, mode, &audio_quality, &src, &info);
                    set_engine_audio_info(app, info);
                    return Ok(src);
                }
                Ok(_) => {
                    // Upgrade returned None quickly — YouTube task already finished in parallel!
                    let (src, info) = yt_task
                        .await
                        .map_err(|e| e.to_string())??;
                    cache_put_stream(id, mode, &audio_quality, &src, &info);
                    set_engine_audio_info(app, info);
                    return Ok(src);
                }
                Err(_) => {
                    // Upgrade is taking >500ms: start YouTube Opus IMMEDIATELY and hot-swap mid-song if Lossless arrives!
                    let (src, info) = yt_task
                        .await
                        .map_err(|e| e.to_string())??;
                    cache_put_stream(id, mode, &audio_quality, &src, &info);
                    set_engine_audio_info(app, info);

                    let app_bg = app.clone();
                    let id_bg = id.to_string();
                    let mode_bg = mode.to_string();
                    let q_bg = audio_quality.clone();
                    tokio::spawn(async move {
                        if let Ok(Some(upgraded)) = up_handle.await {
                            let info_up = serde_json::json!({
                                "codec": upgraded.codec,
                                "bitrateKbps": upgraded.kbps,
                                "sampleRate": upgraded.sample_rate,
                                "bitDepth": upgraded.bit_depth,
                                "lossless": upgraded.is_lossless,
                                "sourceId": upgraded.source_id,
                                "sourceName": upgraded.source_name,
                                "sourceKind": upgraded.source_kind,
                                "qualityLabel": upgraded.quality_label,
                            });
                            let src_up = Source {
                                video: upgraded.url,
                                audio: None,
                                user_agent: None,
                                manifest: upgraded.manifest,
                                headers: upgraded.headers.into_iter().collect(),
                            };
                            cache_put_stream(&id_bg, &mode_bg, &q_bg, &src_up, &info_up);
                            if let Ok(managed) = lock(&app_bg) {
                                if let Ok(mut engine) = managed.lock() {
                                    if engine.state.generation == active_gen
                                        && engine.state.mode != "video"
                                        && engine.state.track.as_ref().is_some_and(|t| t.id == id_bg)
                                    {
                                        let pos = engine.state.position.max(0.0);
                                        engine.state.audio_info = Some(info_up);
                                        let _ = load(&mut engine, &src_up, pos);
                                    }
                                }
                            }
                        }
                    });
                    return Ok(src);
                }
            }
        }

        let (src, info) = yt_task.await.map_err(|e| e.to_string())??;
        cache_put_stream(id, mode, &audio_quality, &src, &info);
        set_engine_audio_info(app, info);
        return Ok(src);
    }

    if mode != "video" && valid_id(id) {
        if let Some((src, info)) = extract_yt_innertube_fast(id, &audio_quality).await {
            cache_put_stream(id, mode, &audio_quality, &src, &info);
            set_engine_audio_info(app, info);
            return Ok(src);
        }
    }
    let source = extract_yt_only(app, id, mode, &audio_quality).await?;
    let info = serde_json::json!({
        "sourceId": "builtin_youtube",
        "sourceName": "YouTube Music",
        "sourceKind": "youtube",
        "lossless": false,
        "qualityLabel": if mode == "video" { "YouTube Video" } else { "Standard · YouTube Music" },
    });
    cache_put_stream(id, mode, &audio_quality, &source, &info);
    set_engine_audio_info(app, info);
    Ok(source)
}

#[tauri::command]
pub async fn save_offline_track(
    track: Track,
    app: tauri::AppHandle,
    store: tauri::State<'_, Store>,
) -> Result<offline::OfflineTrack, String> {
    if !offline::valid_id(&track.id) {
        return Err("ID lagu tidak valid untuk disimpan offline.".into());
    }
    if let Ok(db) = store.0.lock() {
        if let Some(existing) = offline::list(&db)
            .ok()
            .and_then(|lib| lib.items.into_iter().find(|item| item.id == track.id))
        {
            if offline::local_path(&db, &track.id).is_some() {
                return Ok(existing);
            }
        }
    }
    let offline_dir = app
        .path()
        .app_data_dir()
        .map_err(|e| e.to_string())?
        .join("offline");
    std::fs::create_dir_all(&offline_dir).map_err(|e| e.to_string())?;
    let template = offline_dir.join(format!("{}.%(ext)s", track.id));
    let resource_dir = app.path().resource_dir().map_err(|e| e.to_string())?;
    let mut command = tokio::process::Command::new(resource_dir.join("yt-dlp.exe"));
    command.args([
        "--js-runtimes",
        &format!("node:{}", resource_dir.join("node.exe").display()),
        "--ignore-config",
        "--no-playlist",
        "--no-part",
        "-f",
        "bestaudio[ext=m4a]/bestaudio[ext=webm]/bestaudio",
        "--socket-timeout",
        "20",
        "--retries",
        "1",
        "-o",
        &template.to_string_lossy(),
        "--",
        &format!("https://www.youtube.com/watch?v={}", track.id),
    ]);
    command.kill_on_drop(true);
    #[cfg(windows)]
    command.creation_flags(0x08000000);
    let _ = extractor::run(&mut command, 256 * 1024, 180).await?;

    let prefix = format!("{}.", track.id);
    let saved = std::fs::read_dir(&offline_dir)
        .map_err(|e| e.to_string())?
        .filter_map(|e| e.ok())
        .map(|e| e.path())
        .find(|path| {
            path.is_file()
                && path
                    .file_name()
                    .and_then(|n| n.to_str())
                    .is_some_and(|n| n.starts_with(&prefix) && !n.ends_with(".part"))
        })
        .ok_or_else(|| "File audio offline tidak ditemukan setelah unduhan.".to_string())?;

    let size_bytes = std::fs::metadata(&saved).map(|m| m.len()).unwrap_or(0);
    if size_bytes == 0 {
        let _ = std::fs::remove_file(&saved);
        return Err("File audio offline kosong.".into());
    }
    let db = store.0.lock().map_err(|e| e.to_string())?;
    offline::record(&db, &track, &saved, size_bytes)
}
fn load(engine: &mut Engine, source: &Source, position: f64) -> Result<(), String> {
    engine.player.command(&["stop"])?;
    while engine.player.event()?.is_some() {}
    engine.state.active_id = None;
    // Never hijack the headset in WASAPI Exclusive mode while a voice call (Discord/etc.) is active;
    // otherwise Windows invalidates the voice endpoint and reroutes voice audio to fallback Speakers.
    if crate::win_native::is_voice_capture_active() {
        let _ = engine.player.command(&["set", "audio-exclusive", "no"]);
    }
    // Use a browser-compatible default User-Agent so CDNs (JioSaavn, Audius R2, Archive)
    // never reject or silence requests that carry bare "libmpv".
    let ua = source.user_agent.as_deref().unwrap_or(
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/141.0.0.0 Safari/537.36",
    );
    let _ = engine.player.command(&["set", "user-agent", ua]);
    // Forward custom stream headers (e.g. Addon/Jellyfin/Subsonic auth/Referer) cleanly
    // and clear stale headers when absent so they never leak to the next track.
    if source.headers.is_empty() {
        let _ = engine.player.command(&["set", "http-header-fields", ""]);
    } else {
        let joined = source
            .headers
            .iter()
            .filter(|(k, v)| !k.chars().any(char::is_control) && !v.chars().any(char::is_control))
            .map(|(k, v)| format!("{k}: {v}"))
            .collect::<Vec<_>>()
            .join(",");
        let _ = engine.player.command(&["set", "http-header-fields", &joined]);
    }
    engine.player.command(&[
        "set",
        "vid",
        if engine.state.mode == "video" {
            "auto"
        } else {
            "no"
        },
    ])?;
    engine.player.command(&[
        "set",
        "pause",
        if engine.state.paused { "yes" } else { "no" },
    ])?;
    // CRITICAL libmpv + FLAC HTTP fix:
    // Passing a non-zero `start=<pos>` to `loadfile` on HTTP FLAC streams causes FFmpeg's
    // flac demuxer to byte-seek before frame 0, leaving libmpv stuck at `ao=null` (total silence).
    // Always open HTTP streams at `start=0` so WASAPI opens cleanly, then seek right after audio starts.
    let defer_seek = position > 0.5 && source.video.starts_with("http");
    let start_pos = if defer_seek { 0.0 } else { position };
    engine.state.pending_seek = if defer_seek { Some(position) } else { None };
    let mut opt_parts = vec![format!("start={start_pos}")];
    if source.manifest.as_deref() == Some("dash") {
        opt_parts.push("demuxer-lavf-format=dash".to_string());
    }
    // audio-files is a per-file option; it cannot leak into the next audio-only load.
    if let Some(audio) = &source.audio {
        opt_parts.push(format!("audio-files=%{}%{}", audio.len(), audio));
    }
    let options = opt_parts.join(",");
    engine
        .player
        .command(&["loadfile", &source.video, "replace", "-1", &options])?;
    engine.state.active_id = engine.player.number("playlist/0/id")?.map(|id| id as i64);
    engine.state.source = Some(source.clone());
    engine.state.loading = true;
    engine.state.ended = false;
    Ok(())
}
fn select(
    app: &tauri::AppHandle,
    track: Track,
    entry_id: Option<i64>,
    unpause: bool,
    expected: Option<u64>,
) -> Result<(u64, String, Option<Source>), String> {
    let managed = lock(app)?;
    let mut engine = managed.lock().map_err(|e| e.to_string())?;
    if expected.is_some_and(|generation| generation != engine.state.generation)
        || expected.is_some() && !unpause && engine.state.paused
    {
        return Err("Pilihan lagu sudah berubah".into());
    }
    let store = app.state::<Store>();
    let db = store.0.lock().map_err(|e| e.to_string())?;
    if let Some(id) = entry_id {
        let exists: bool = db
            .query_row(
                "SELECT EXISTS(SELECT 1 FROM queue_entries WHERE id=?1 AND video_id=?2)",
                rusqlite::params![id, track.id],
                |r| r.get(0),
            )
            .map_err(|e| e.to_string())?;
        if !exists {
            return Err("Lagu tidak lagi ada di antrean".into());
        }
    }
    db.execute(
        "UPDATE queue_state SET current_entry=?1 WHERE id=1",
        [entry_id],
    )
    .map_err(|e| e.to_string())?;
    engine.player.command(&["stop"])?;
    let state = &mut engine.state;
    state.generation += 1;
    state.active_id = None;
    state.loading = true;
    state.error = None;
    state.ended = false;
    state.failures = 0;
    state.position = 0.0;
    state.duration = None;
    state.local = false;
    state.local_queue.clear();
    state.local_index = 0;
    state.source = None;
    state.audio_info = None;
    state.pending_seek = None;
    state.listening_session += 1;
    state.recorded = false;
    state.rollback = None;
    state.consume_once = false;
    if unpause {
        state.paused = false;
    }
    let cached = state
        .prepared
        .take()
        .filter(|p| {
            p.id == track.id && p.mode == state.mode && p.at.elapsed() < Duration::from_secs(120)
        })
        .map(|p| p.source);
    crate::lyrics::prepare(
        &track.id,
        &track.title,
        track.channel.as_deref().unwrap_or(""),
    );
    state.track = Some(track);
    state.entry_id = entry_id;
    state.preparing = None;
    Ok((state.generation, state.mode.clone(), cached))
}
async fn finish_load(
    app: &tauri::AppHandle,
    generation: u64,
    id: String,
    mode: String,
    cached: Option<Source>,
    position: f64,
) -> Result<(), String> {
    let mut cached = cached;
    for attempt in 0..3 {
        if attempt > 0 {
            tokio::time::sleep(Duration::from_secs(attempt * 2)).await;
        }
        {
            let managed = lock(app)?;
            let engine = managed.lock().map_err(|e| e.to_string())?;
            if engine.state.generation != generation {
                return Ok(());
            }
            if attempt > 0 && engine.state.paused {
                return Err(engine
                    .state
                    .error
                    .clone()
                    .unwrap_or_else(|| "Pemulihan dibatalkan saat jeda".into()));
            }
        }
        let result = match cached.take() {
            Some(source) => Ok(source),
            None => extract(app, &id, &mode).await,
        };
        let managed = lock(app)?;
        let mut engine = managed.lock().map_err(|e| e.to_string())?;
        if engine.state.generation != generation {
            return Ok(());
        }
        let result = result.and_then(|source| load(&mut engine, &source, position));
        match result {
            Ok(()) => {
                engine.state.error = None;
                return Ok(());
            }
            Err(error) => {
                engine.state.loading = false;
                engine.state.error = Some(error.clone());
                engine.state.prepared = None;
                if attempt == 2 || engine.state.paused {
                    return Err(error);
                }
            }
        }
    }
    unreachable!()
}
#[tauri::command]
pub async fn play(
    video_id: String,
    entry_id: Option<i64>,
    track: Option<Track>,
    app: tauri::AppHandle,
) -> Result<(), String> {
    if !sources::valid_track_id(&video_id) {
        return Err("ID video tidak valid".into());
    }
    let track = track.unwrap_or(Track {
        id: video_id.clone(),
        title: video_id.clone(),
        channel: None,
    });
    if track.id != video_id
        || track.title.trim().is_empty()
        || track.title.len() > 4096
        || track.channel.as_ref().is_some_and(|c| c.len() > 4096)
    {
        return Err("Metadata lagu tidak valid".into());
    }
    let (generation, mode, cached) = select(&app, track.clone(), entry_id, true, None)?;
    sync_smtc(&app, Some(&track), false);
    finish_load(&app, generation, video_id, mode, cached, 0.0).await
}

#[tauri::command]
pub async fn play_direct_stream(
    track: Track,
    entry_id: Option<i64>,
    stream_url: String,
    audio_info: Option<serde_json::Value>,
    app: tauri::AppHandle,
) -> Result<(), String> {
    if !sources::valid_track_id(&track.id) {
        return Err("ID lagu tidak valid.".into());
    }
    let clean_url = stream_url.trim();
    if !(clean_url.starts_with("https://") || clean_url.starts_with("http://"))
        || clean_url.chars().any(char::is_control)
    {
        return Err("URL stream tidak valid.".into());
    }
    let (generation, _mode, _cached) = select(&app, track.clone(), entry_id, true, None)?;
    sync_smtc(&app, Some(&track), false);
    let managed = lock(&app)?;
    let mut engine = managed.lock().map_err(|e| e.to_string())?;
    if engine.state.generation != generation {
        return Ok(());
    }
    if let Some(info) = audio_info {
        engine.state.audio_info = Some(info);
    }
    let source = Source::simple(clean_url.to_string());
    load(&mut engine, &source, 0.0)?;
    engine.state.error = None;
    Ok(())
}

#[tauri::command]
pub async fn switch_active_stream(
    source_kind: String,
    source_id: String,
    source_name: String,
    stream_url: Option<String>,
    audio_info: Option<serde_json::Value>,
    app: tauri::AppHandle,
) -> Result<(), String> {
    let (track, current_pos, mode, generation) = {
        let managed = lock(&app)?;
        let mut engine = managed.lock().map_err(|e| e.to_string())?;
        let track = engine
            .state
            .track
            .clone()
            .ok_or_else(|| "Tidak ada lagu yang sedang diputar.".to_string())?;
        let pos = engine.state.position.max(0.0);
        let mode = engine.state.mode.clone();
        engine.state.generation += 1;
        engine.state.loading = true;
        engine.state.error = None;
        (track, pos, mode, engine.state.generation)
    };

    let (source, next_info) = if source_kind == "youtube" {
        let audio_quality = app
            .try_state::<Store>()
            .and_then(|s| s.0.lock().ok().map(|db| audio_fx::read(&db).audio_quality))
            .unwrap_or_else(|| "high".into());
        let yt_target = if valid_id(&track.id) {
            track.id.clone()
        } else {
            let query = format!(
                "{} {}",
                track.channel.as_deref().unwrap_or(""),
                track.title
            );
            format!("ytsearch1:{}", query.trim())
        };
        let src = extract_yt_only(&app, &yt_target, &mode, &audio_quality).await?;
        let info = audio_info.unwrap_or_else(|| {
            serde_json::json!({
                "sourceId": "builtin_youtube",
                "sourceName": "YouTube Music",
                "sourceKind": "youtube",
                "lossless": false,
                "qualityLabel": "Standard · YouTube Music",
            })
        });
        (src, info)
    } else {
        let url_str = stream_url
            .as_deref()
            .map(str::trim)
            .filter(|u| (u.starts_with("https://") || u.starts_with("http://")) && !u.chars().any(char::is_control))
            .ok_or_else(|| "URL stream tidak tersedia untuk sumber ini.".to_string())?
            .to_string();
        let info = audio_info.unwrap_or_else(|| {
            serde_json::json!({
                "sourceId": source_id,
                "sourceName": source_name,
                "sourceKind": source_kind,
            })
        });
        let inferred_manifest = if url_str.to_ascii_lowercase().contains(".mpd")
            || info["qualityLabel"]
                .as_str()
                .is_some_and(|q| q.to_ascii_lowercase().contains("dash"))
        {
            Some("dash".to_string())
        } else {
            None
        };
        (
            Source {
                video: url_str,
                audio: None,
                user_agent: None,
                manifest: inferred_manifest,
                headers: Vec::new(),
            },
            info,
        )
    };

    let audio_quality = app
        .try_state::<Store>()
        .and_then(|s| s.0.lock().ok().map(|db| audio_fx::read(&db).audio_quality))
        .unwrap_or_else(|| "lossless".into());
    cache_put_stream(&track.id, &mode, &audio_quality, &source, &next_info);
    let managed = lock(&app)?;
    let mut engine = managed.lock().map_err(|e| e.to_string())?;
    if engine.state.generation != generation {
        return Ok(());
    }
    engine.state.audio_info = Some(next_info);
    engine.state.paused = false;
    engine.state.ended = false;
    // Clamp seek position slightly inside current playback so switching to a slightly shorter
    // master (e.g. YouTube music video with intro -> clean studio JioSaavn/Audius/FLAC) never
    // starts past EOF with silence.
    let safe_pos = if current_pos > 1.5 { current_pos } else { 0.0 };
    load(&mut engine, &source, safe_pos)?;
    engine.state.error = None;
    Ok(())
}
const MINI_FULL: (f64, f64) = (560.0, 184.0);
const MINI_COMPACT: (f64, f64) = (336.0, 92.0);
const MINI_MARGIN: f64 = 24.0;

struct MiniWindowState {
    active: bool,
    compact: bool,
    was_maximized: bool,
    previous_size: Option<(f64, f64)>,
    previous_pos: Option<(i32, i32)>,
    mini_pos: Option<(i32, i32)>,
}

fn mini_anchored_pos(
    pos: tauri::PhysicalPosition<i32>,
    old: tauri::PhysicalSize<u32>,
    new: tauri::PhysicalSize<u32>,
    origin: tauri::PhysicalPosition<i32>,
    display: tauri::PhysicalSize<u32>,
) -> tauri::PhysicalPosition<i32> {
    let axis = |p: i32, old_len: u32, new_len: u32, start: i32, len: u32| {
        let far_half = 2 * p + old_len as i32 > 2 * start + len as i32;
        if far_half {
            p + old_len as i32 - new_len as i32
        } else {
            p
        }
    };
    tauri::PhysicalPosition::new(
        axis(pos.x, old.width, new.width, origin.x, display.width),
        axis(pos.y, old.height, new.height, origin.y, display.height),
    )
}

fn mini_bottom_right(window: &tauri::WebviewWindow, (w, h): (f64, f64)) -> Option<tauri::PhysicalPosition<i32>> {
    let monitor = window
        .current_monitor()
        .ok()
        .flatten()
        .or_else(|| window.primary_monitor().ok().flatten())?;
    let area = monitor.work_area();
    let scale = monitor.scale_factor();
    let px = |logical: f64| (logical * scale).round() as i32;
    Some(tauri::PhysicalPosition::new(
        area.position.x + area.size.width as i32 - px(w + MINI_MARGIN),
        area.position.y + area.size.height as i32 - px(h + MINI_MARGIN),
    ))
}

fn sync_smtc(app: &tauri::AppHandle, track: Option<&Track>, paused: bool) {
    if let Some(state) = app.try_state::<smtc::SmtcState>() {
        state.update(track, paused);
    }
    crate::win_native::sync_playback(app, track, track.is_some() && !paused);
}

pub fn is_currently_playing(app: &tauri::AppHandle) -> bool {
    app.try_state::<Mutex<Engine>>()
        .and_then(|m| m.lock().ok().map(|e| e.state.track.is_some() && !e.state.paused && !e.state.ended))
        .unwrap_or(false)
}

const VIZ_AF_FILTER: &str =
    "@sela_viz:lavfi=[astats=metadata=1:reset=1:length=0.04:measure_perchannel=RMS_level+Peak_level+RMS_difference:measure_overall=RMS_level+Peak_level+RMS_difference]";

#[derive(serde::Serialize)]
pub struct AudioVizLevel {
    pub energy: f32,
    pub bass: f32,
    pub treble: f32,
    pub left: f32,
    pub right: f32,
    pub peak: f32,
}

fn db_to_norm(db: f64, floor: f64, ceil: f64) -> f32 {
    if !db.is_finite() {
        return 0.0;
    }
    (((db - floor) / (ceil - floor)).clamp(0.0, 1.0)) as f32
}

fn parse_meta_f64(map: &serde_json::Map<String, serde_json::Value>, key: &str) -> f64 {
    map.get(key)
        .and_then(|v| v.as_str())
        .and_then(|s| s.parse::<f64>().ok())
        .unwrap_or(f64::NEG_INFINITY)
}

#[tauri::command]
pub fn audio_visualizer_level(app: tauri::AppHandle) -> AudioVizLevel {
    let zero = AudioVizLevel {
        energy: 0.0,
        bass: 0.0,
        treble: 0.0,
        left: 0.0,
        right: 0.0,
        peak: 0.0,
    };
    let Ok(managed) = lock(&app) else {
        return zero;
    };
    let Ok(engine) = managed.lock() else {
        return zero;
    };
    if engine.state.paused || engine.state.track.is_none() {
        return zero;
    }
    let Some(raw) = engine.player.string("af-metadata/sela_viz") else {
        return zero;
    };
    let Ok(serde_json::Value::Object(map)) = serde_json::from_str::<serde_json::Value>(&raw) else {
        return zero;
    };
    let rms_all = parse_meta_f64(&map, "lavfi.astats.Overall.RMS_level");
    let peak_all = parse_meta_f64(&map, "lavfi.astats.Overall.Peak_level");
    let diff_all = parse_meta_f64(&map, "lavfi.astats.Overall.RMS_difference");
    let rms_l = parse_meta_f64(&map, "lavfi.astats.1.RMS_level");
    let rms_r = parse_meta_f64(&map, "lavfi.astats.2.RMS_level");

    let energy = db_to_norm(rms_all, -46.0, -5.0);
    let peak = db_to_norm(peak_all, -38.0, -0.5);
    let left = db_to_norm(rms_l, -46.0, -5.0);
    let right = db_to_norm(rms_r, -46.0, -5.0);
    // High-frequency activity correlates with sample-to-sample RMS difference;
    // low-end punch correlates with strong RMS/peak relative to sample difference.
    let treble = if diff_all.is_finite() {
        ((diff_all * 5.2).clamp(0.0, 1.0)) as f32
    } else {
        energy * 0.65
    };
    let bass = ((energy * 0.65 + peak * 0.55) - treble * 0.22).clamp(0.0, 1.0);

    AudioVizLevel {
        energy,
        bass,
        treble,
        left,
        right,
        peak,
    }
}

fn apply_audio_fx_to_player(player: &player::Player, fx: &audio_fx::AudioEffects) -> Result<(), String> {
    // Only engage WASAPI Exclusive when no voice capture/chat session (Discord, Teams, etc.) is active,
    // so Sela never locks the headset endpoint and pushes voice chat audio to Speakers.
    let allow_exclusive = fx.wasapi_exclusive && !crate::win_native::is_voice_capture_active();
    if allow_exclusive {
        let _ = player.command(&["set", "audio-exclusive", "yes"]);
        let _ = player.command(&["set", "af", ""]);
    } else {
        let _ = player.command(&["set", "audio-exclusive", "no"]);
        let base_af = audio_fx::build_af_string(fx);
        let full_af = if base_af.is_empty() {
            VIZ_AF_FILTER.to_string()
        } else {
            format!("{base_af},{VIZ_AF_FILTER}")
        };
        if player.command(&["set", "af", &full_af]).is_err() {
            player.command(&["set", "af", &base_af])?;
        }
    }
    player.command(&["set", "speed", &format!("{:.2}", fx.speed)])?;
    Ok(())
}

#[tauri::command]
pub fn get_audio_effects(app: tauri::AppHandle) -> Result<audio_fx::AudioEffects, String> {
    let store = app.state::<Store>();
    let db = store.0.lock().map_err(|e| e.to_string())?;
    Ok(audio_fx::read(&db))
}

#[tauri::command]
pub async fn set_audio_effects(
    effects: audio_fx::AudioEffects,
    app: tauri::AppHandle,
) -> Result<audio_fx::AudioEffects, String> {
    audio_fx::validate(&effects)?;
    {
        let managed = lock(&app)?;
        let engine = managed.lock().map_err(|e| e.to_string())?;
        apply_audio_fx_to_player(&engine.player, &effects)?;
    }
    let store = app.state::<Store>();
    let db = store.0.lock().map_err(|e| e.to_string())?;
    audio_fx::persist(&db, &effects)?;
    Ok(effects)
}

const ISLAND_COMPACT_HIT: (f64, f64) = (324.0, 46.0);
const ISLAND_EXPANDED: (f64, f64) = (596.0, 176.0);
const ISLAND_TOP_MARGIN: f64 = 0.0;
static ISLAND_PINNED: std::sync::atomic::AtomicBool = std::sync::atomic::AtomicBool::new(false);
static ISLAND_EXPANDED_STATE: std::sync::atomic::AtomicBool =
    std::sync::atomic::AtomicBool::new(false);
static ISLAND_HIT_LOOP_STARTED: std::sync::atomic::AtomicBool =
    std::sync::atomic::AtomicBool::new(false);
static ISLAND_VISIBLE_STATE: std::sync::atomic::AtomicBool =
    std::sync::atomic::AtomicBool::new(false);
static ISLAND_SHUTDOWN: std::sync::atomic::AtomicBool =
    std::sync::atomic::AtomicBool::new(false);

fn position_island_canvas(window: &tauri::WebviewWindow) {
    let Some(monitor) = window
        .current_monitor()
        .ok()
        .flatten()
        .or_else(|| window.primary_monitor().ok().flatten())
    else {
        return;
    };
    let pos = monitor.position();
    let size = monitor.size();
    let scale = monitor.scale_factor();
    let pw = (ISLAND_EXPANDED.0 * scale).round() as i32;
    let ph = (ISLAND_EXPANDED.1 * scale).round() as i32;
    let x = pos.x + (size.width as i32 - pw) / 2;
    let y = pos.y + (ISLAND_TOP_MARGIN * scale).round() as i32;

    #[cfg(target_os = "windows")]
    {
        use windows::Win32::UI::WindowsAndMessaging::{
            SetWindowPos, SWP_NOACTIVATE, SWP_NOZORDER,
        };
        let w = window.clone();
        let _ = window.run_on_main_thread(move || {
            if let Ok(hwnd) = w.hwnd() {
                unsafe {
                    let _ = SetWindowPos(
                        hwnd,
                        None,
                        x,
                        y,
                        pw,
                        ph,
                        SWP_NOZORDER | SWP_NOACTIVATE,
                    );
                }
            }
        });
    }
    #[cfg(not(target_os = "windows"))]
    {
        let _ = window.set_size(tauri::LogicalSize::new(
            ISLAND_EXPANDED.0,
            ISLAND_EXPANDED.1,
        ));
        let _ = window.set_position(tauri::PhysicalPosition::new(x, y));
    }
}

/// Pure DWM-alpha-safe click-through controller for the fixed 596x176 Dynamic Island window.
/// Never calls SetWindowRgn (which breaks WebView2 per-pixel transparency on Windows and paints
/// white background artifacts) and never resizes the HWND (zero swap-chain flicker).
/// Instead, it toggles WS_EX_TRANSPARENT via `set_ignore_cursor_events` only when the pointer
/// enters/leaves the active compact or expanded notch bounds.
fn start_island_hit_loop(app: &tauri::AppHandle) {
    #[cfg(target_os = "windows")]
    {
        use std::sync::atomic::Ordering;
        if ISLAND_SHUTDOWN.load(Ordering::Relaxed)
            || ISLAND_HIT_LOOP_STARTED.swap(true, Ordering::SeqCst)
        {
            return;
        }
        let handle = app.clone();
        std::thread::spawn(move || {
            use windows::Win32::Foundation::{POINT, RECT};
            use windows::Win32::UI::WindowsAndMessaging::{
                GetCursorPos, GetWindowRect, IsWindow, IsWindowVisible,
            };

            let mut last_ignore: Option<bool> = None;
            loop {
                if ISLAND_SHUTDOWN.load(Ordering::Relaxed) {
                    ISLAND_HIT_LOOP_STARTED.store(false, Ordering::SeqCst);
                    break;
                }
                if !ISLAND_VISIBLE_STATE.load(Ordering::Relaxed) {
                    last_ignore = None;
                    std::thread::sleep(std::time::Duration::from_millis(240));
                    continue;
                }
                let Some(win) = handle.get_webview_window("island") else {
                    ISLAND_HIT_LOOP_STARTED.store(false, Ordering::SeqCst);
                    break;
                };
                let Ok(hwnd) = win.hwnd() else {
                    std::thread::sleep(std::time::Duration::from_millis(240));
                    continue;
                };
                let visible = unsafe { IsWindow(Some(hwnd)).as_bool() && IsWindowVisible(hwnd).as_bool() };
                if !visible {
                    last_ignore = None;
                    std::thread::sleep(std::time::Duration::from_millis(240));
                    continue;
                }

                let mut pt = POINT::default();
                let mut rect = RECT::default();
                let got = unsafe {
                    GetCursorPos(&mut pt).is_ok() && GetWindowRect(hwnd, &mut rect).is_ok()
                };

                if got {
                    let expanded = ISLAND_EXPANDED_STATE.load(Ordering::Relaxed)
                        || ISLAND_PINNED.load(Ordering::Relaxed);
                    let win_w = (rect.right - rect.left).max(1) as f64;
                    let scale = win_w / ISLAND_EXPANDED.0;
                    let (hit_w, hit_h) = if expanded {
                        (ISLAND_EXPANDED.0 * scale, ISLAND_EXPANDED.1 * scale)
                    } else {
                        (ISLAND_COMPACT_HIT.0 * scale, ISLAND_COMPACT_HIT.1 * scale)
                    };
                    let cx = rect.left as f64 + win_w * 0.5;
                    let left = (cx - hit_w * 0.5).floor() as i32;
                    let right = (cx + hit_w * 0.5).ceil() as i32;
                    let top = rect.top;
                    let bottom = rect.top + hit_h.ceil() as i32;

                    let inside =
                        pt.x >= left && pt.x <= right && pt.y >= top && pt.y <= bottom;
                    let should_ignore = !inside;
                    if last_ignore != Some(should_ignore) {
                        last_ignore = Some(should_ignore);
                        let w = win.clone();
                        let _ = handle.run_on_main_thread(move || {
                            if !ISLAND_SHUTDOWN.load(Ordering::Relaxed) {
                                let _ = w.set_ignore_cursor_events(should_ignore);
                            }
                        });
                    }
                }
                std::thread::sleep(std::time::Duration::from_millis(36));
            }
        });
    }
    #[cfg(not(target_os = "windows"))]
    {
        let _ = app;
    }
}

fn ensure_island_window(app: &tauri::AppHandle) -> Option<tauri::WebviewWindow> {
    if let Some(win) = app.get_webview_window("island") {
        return Some(win);
    }
    let builder = tauri::WebviewWindowBuilder::new(
        app,
        "island",
        tauri::WebviewUrl::App("index.html?view=island".into()),
    )
    .title("Sela Island")
    .inner_size(ISLAND_EXPANDED.0, ISLAND_EXPANDED.1)
    .decorations(false)
    .transparent(true)
    .shadow(false)
    .always_on_top(true)
    .skip_taskbar(true)
    .resizable(false)
    .visible(false)
    .focused(false);

    let win = builder.build().ok()?;
    let _ = win.set_background_color(Some(tauri::window::Color(0, 0, 0, 0)));
    position_island_canvas(&win);
    start_island_hit_loop(app);
    Some(win)
}

fn show_island(app: &tauri::AppHandle) {
    let handle = app.clone();
    let _ = app.run_on_main_thread(move || {
        if ISLAND_SHUTDOWN.load(std::sync::atomic::Ordering::Relaxed) {
            return;
        }
        if !crate::settings::dynamic_island_enabled(&handle) {
            hide_island(&handle);
            return;
        }
        // Do not overlap with Mini Player mode
        if let Some(mini) = handle.try_state::<Mutex<MiniWindowState>>() {
            if mini.lock().map(|m| m.active).unwrap_or(false) {
                return;
            }
        }
        if let Some(win) = ensure_island_window(&handle) {
            let pinned = ISLAND_PINNED.load(std::sync::atomic::Ordering::Relaxed);
            ISLAND_EXPANDED_STATE.store(pinned, std::sync::atomic::Ordering::Relaxed);
            ISLAND_VISIBLE_STATE.store(true, std::sync::atomic::Ordering::Relaxed);
            position_island_canvas(&win);
            start_island_hit_loop(&handle);
            let _ = win.set_always_on_top(true);
            let _ = win.show();
        }
    });
}

pub(crate) fn hide_island(app: &tauri::AppHandle) {
    ISLAND_VISIBLE_STATE.store(false, std::sync::atomic::Ordering::Relaxed);
    ISLAND_EXPANDED_STATE.store(
        ISLAND_PINNED.load(std::sync::atomic::Ordering::Relaxed),
        std::sync::atomic::Ordering::Relaxed,
    );
    let handle = app.clone();
    let _ = app.run_on_main_thread(move || {
        if let Some(win) = handle.get_webview_window("island") {
            let _ = win.hide();
        }
    });
}

#[tauri::command]
pub fn set_island_pinned(pinned: bool, app: tauri::AppHandle) -> Result<(), String> {
    ISLAND_PINNED.store(pinned, std::sync::atomic::Ordering::Relaxed);
    if pinned {
        ISLAND_EXPANDED_STATE.store(true, std::sync::atomic::Ordering::Relaxed);
        if let Some(win) = app.get_webview_window("island") {
            let _ = win.set_ignore_cursor_events(false);
        }
    }
    Ok(())
}

#[tauri::command]
pub fn set_island_expanded(expanded: bool, app: tauri::AppHandle) -> Result<(), String> {
    ISLAND_EXPANDED_STATE.store(expanded, std::sync::atomic::Ordering::Relaxed);
    if expanded {
        if let Some(win) = app.get_webview_window("island") {
            let _ = win.set_ignore_cursor_events(false);
        }
    }
    Ok(())
}

#[tauri::command]
pub fn restore_from_island(app: tauri::AppHandle) -> Result<(), String> {
    hide_island(&app);
    if let Some(main) = app.get_webview_window("main") {
        let _ = main.show();
        let _ = main.unminimize();
        let _ = main.set_focus();
    }
    Ok(())
}

#[tauri::command]
pub fn dismiss_island(app: tauri::AppHandle) -> Result<(), String> {
    hide_island(&app);
    Ok(())
}

/// True edge-to-edge fullscreen on Windows (overrides tao's WM_NCCALCSIZE work-area clamp
/// so borderless maximized windows cover 100% of the monitor including the taskbar strip).
#[tauri::command]
pub fn set_true_fullscreen(window: tauri::WebviewWindow, enabled: bool) -> Result<(), String> {
    use std::sync::atomic::{AtomicBool, Ordering};

    static WAS_FULLSCREEN: AtomicBool = AtomicBool::new(false);
    if enabled {
        let already = window.is_fullscreen().unwrap_or(false);
        WAS_FULLSCREEN.store(already, Ordering::Relaxed);
        if already {
            return Ok(());
        }
    } else if WAS_FULLSCREEN.swap(false, Ordering::Relaxed) {
        return Ok(());
    }

    #[cfg(not(target_os = "windows"))]
    {
        window.set_fullscreen(enabled).map_err(|e| e.to_string())
    }
    #[cfg(target_os = "windows")]
    {
        use std::sync::Mutex;
        use windows::Win32::Foundation::{HWND, LPARAM, LRESULT, RECT, WPARAM};
        use windows::Win32::UI::Shell::{DefSubclassProc, RemoveWindowSubclass, SetWindowSubclass};
        use windows::Win32::UI::WindowsAndMessaging::{
            GetWindowRect, IsZoomed, SetWindowPos, SWP_FRAMECHANGED, SWP_NOMOVE, SWP_NOSIZE,
            SWP_NOZORDER, WM_NCCALCSIZE,
        };

        const SUBCLASS_ID: usize = 0x53_45_46_53;

        unsafe extern "system" fn fullscreen_client(
            hwnd: HWND,
            msg: u32,
            wparam: WPARAM,
            lparam: LPARAM,
            _id: usize,
            _data: usize,
        ) -> LRESULT {
            std::panic::catch_unwind(|| {
                if msg == WM_NCCALCSIZE && wparam.0 != 0 {
                    return LRESULT(0);
                }
                unsafe { DefSubclassProc(hwnd, msg, wparam, lparam) }
            })
            .unwrap_or(LRESULT(0))
        }

        static MAXIMIZED_RECT: Mutex<Option<RECT>> = Mutex::new(None);

        let w = window.clone();
        window
            .run_on_main_thread(move || {
                let Ok(hwnd) = w.hwnd() else { return };
                if enabled {
                    let mut r = RECT::default();
                    let zoomed =
                        unsafe { IsZoomed(hwnd).as_bool() && GetWindowRect(hwnd, &mut r).is_ok() };
                    if let Ok(mut guard) = MAXIMIZED_RECT.lock() {
                        *guard = zoomed.then_some(r);
                    }
                    unsafe {
                        let _ = SetWindowSubclass(hwnd, Some(fullscreen_client), SUBCLASS_ID, 0);
                    }
                    let _ = w.set_fullscreen(true);
                    if let Ok(Some(m)) = w.current_monitor() {
                        let (p, s) = (m.position(), m.size());
                        unsafe {
                            let _ = SetWindowPos(
                                hwnd,
                                None,
                                p.x,
                                p.y,
                                s.width as i32,
                                s.height as i32,
                                SWP_FRAMECHANGED | SWP_NOZORDER,
                            );
                        }
                    }
                } else {
                    let _ = w.set_fullscreen(false);
                    unsafe {
                        let _ = RemoveWindowSubclass(hwnd, Some(fullscreen_client), SUBCLASS_ID);
                    }
                    let saved = MAXIMIZED_RECT.lock().ok().and_then(|mut g| g.take());
                    let (r, flags) = match saved {
                        Some(r) => (r, SWP_FRAMECHANGED | SWP_NOZORDER),
                        None => (
                            RECT::default(),
                            SWP_FRAMECHANGED | SWP_NOMOVE | SWP_NOSIZE | SWP_NOZORDER,
                        ),
                    };
                    unsafe {
                        let _ = SetWindowPos(
                            hwnd,
                            None,
                            r.left,
                            r.top,
                            r.right - r.left,
                            r.bottom - r.top,
                            flags,
                        );
                    }
                }
            })
            .map_err(|e| e.to_string())
    }
}

#[tauri::command]
pub fn set_mini_player(enabled: bool, app: tauri::AppHandle) -> Result<bool, String> {
    let Some(window) = app.get_webview_window("main") else {
        return Err("Jendela utama tidak ditemukan".into());
    };
    let mini_state = app.state::<Mutex<MiniWindowState>>();
    let mut mini = mini_state.lock().map_err(|e| e.to_string())?;
    if mini.active == enabled {
        return Ok(enabled);
    }
    if enabled {
        mini.was_maximized = window.is_maximized().unwrap_or(false);
        let scale = window.scale_factor().unwrap_or(1.0);
        if let Ok(size) = window.inner_size() {
            mini.previous_size = Some((size.width as f64 / scale, size.height as f64 / scale));
        }
        if let Ok(pos) = window.outer_position() {
            mini.previous_pos = Some((pos.x, pos.y));
        }
        let target = if mini.compact { MINI_COMPACT } else { MINI_FULL };
        let _ = window.unmaximize();
        let _ = window.set_min_size(Some(tauri::Size::Logical(tauri::LogicalSize::new(
            MINI_COMPACT.0,
            MINI_COMPACT.1,
        ))));
        let _ = window.set_size(tauri::Size::Logical(tauri::LogicalSize::new(
            target.0, target.1,
        )));
        let _ = window.set_resizable(false);
        let _ = window.set_always_on_top(true);
        if let Some((mx, my)) = mini.mini_pos {
            let _ = window.set_position(tauri::Position::Physical(
                tauri::PhysicalPosition::new(mx, my),
            ));
        } else if let Some(pos) = mini_bottom_right(&window, target) {
            let _ = window.set_position(tauri::Position::Physical(pos));
        }
        if let Ok(managed) = lock(&app) {
            if let Ok(mut engine) = managed.lock() {
                engine.bounds.4 = false;
                let _ = update_surface(&app, &engine);
            }
        }
    } else {
        if let Ok(pos) = window.outer_position() {
            mini.mini_pos = Some((pos.x, pos.y));
        }
        let _ = window.set_always_on_top(false);
        let _ = window.set_resizable(true);
        let _ = window.set_min_size(Some(tauri::Size::Logical(tauri::LogicalSize::new(
            600.0, 550.0,
        ))));
        if mini.was_maximized {
            let _ = window.maximize();
        } else {
            let (w, h) = mini.previous_size.unwrap_or((1200.0, 800.0));
            let _ = window.set_size(tauri::Size::Logical(tauri::LogicalSize::new(
                w.max(600.0),
                h.max(550.0),
            )));
            if let Some((x, y)) = mini.previous_pos {
                let _ = window.set_position(tauri::Position::Physical(
                    tauri::PhysicalPosition::new(x, y),
                ));
            }
        }
    }
    mini.active = enabled;
    Ok(enabled)
}

#[tauri::command]
pub fn set_mini_compact(compact: bool, app: tauri::AppHandle) -> Result<bool, String> {
    let Some(window) = app.get_webview_window("main") else {
        return Err("Jendela utama tidak ditemukan".into());
    };
    let mini_state = app.state::<Mutex<MiniWindowState>>();
    let mut mini = mini_state.lock().map_err(|e| e.to_string())?;
    mini.compact = compact;
    if !mini.active {
        return Ok(compact);
    }
    let (w, h) = if compact { MINI_COMPACT } else { MINI_FULL };
    let scale = window.scale_factor().unwrap_or(1.0);
    let new_phys = tauri::PhysicalSize::new((w * scale).round() as u32, (h * scale).round() as u32);
    let target_pos = match (
        window.outer_position(),
        window.outer_size(),
        window.current_monitor(),
    ) {
        (Ok(pos), Ok(old), Ok(Some(m))) => Some(mini_anchored_pos(
            pos,
            old,
            new_phys,
            *m.position(),
            *m.size(),
        )),
        _ => None,
    };
    let _ = window.set_size(tauri::Size::Physical(new_phys));
    if let Some(p) = target_pos {
        let _ = window.set_position(tauri::Position::Physical(p));
        mini.mini_pos = Some((p.x, p.y));
    }
    Ok(compact)
}

pub fn set_paused_sync(paused: bool, app: tauri::AppHandle) -> Result<(), String> {
    let track = {
        let managed = lock(&app)?;
        let mut engine = managed.lock().map_err(|e| e.to_string())?;
        engine
            .player
            .command(&["set", "pause", if paused { "yes" } else { "no" }])?;
        engine.state.paused = paused;
        engine.state.track.clone()
    };
    sync_smtc(&app, track.as_ref(), paused);
    Ok(())
}

#[tauri::command]
pub async fn set_paused(paused: bool, app: tauri::AppHandle) -> Result<(), String> {
    tauri::async_runtime::spawn_blocking(move || set_paused_sync(paused, app))
        .await
        .map_err(|e| e.to_string())?
}
fn is_lossless_codec(codec: &str) -> bool {
    let lower = codec.to_ascii_lowercase();
    matches!(
        lower.as_str(),
        "flac" | "alac" | "wavpack" | "ape" | "tta" | "mlp" | "truehd"
    ) || lower.starts_with("pcm_")
        || lower.starts_with("dsd_")
}

#[tauri::command]
pub async fn share_file(
    _filename: String,
    _mime_type: String,
    _base64_data: String,
) -> Result<bool, String> {
    // Desktop handles download/clipboard directly in WebView; Android overrides with native Share Sheet.
    Ok(false)
}

fn read_audio_info(player: &player::Player) -> Option<serde_json::Value> {
    let codec = player.string("audio-codec-name")?;
    let sample_rate = player
        .number("audio-params/samplerate")
        .ok()
        .flatten()
        .map(|v| v.round() as u32);
    let bitrate_kbps = player
        .number("audio-bitrate")
        .ok()
        .flatten()
        .map(|v| (v / 1000.0).round() as u32)
        .filter(|&v| v > 0);
    let lossless = is_lossless_codec(&codec);
    Some(serde_json::json!({
        "codec": codec.to_uppercase(),
        "sampleRate": sample_rate,
        "bitrateKbps": bitrate_kbps,
        "lossless": lossless,
    }))
}

fn merge_audio_info(
    existing: Option<&serde_json::Value>,
    probed: Option<serde_json::Value>,
    is_local: bool,
) -> Option<serde_json::Value> {
    let mut merged = match (existing, probed) {
        (Some(ex), Some(pr)) => {
            let mut obj = ex.as_object().cloned().unwrap_or_default();
            if let Some(p_obj) = pr.as_object() {
                if let Some(c) = p_obj.get("codec").filter(|v| !v.is_null()) {
                    obj.insert("codec".into(), c.clone());
                }
                if let Some(sr) = p_obj.get("sampleRate").filter(|v| !v.is_null()) {
                    obj.insert("sampleRate".into(), sr.clone());
                }
                if let Some(br) = p_obj.get("bitrateKbps").filter(|v| !v.is_null()) {
                    obj.insert("bitrateKbps".into(), br.clone());
                }
                let ex_lossless = obj
                    .get("lossless")
                    .and_then(|v| v.as_bool())
                    .unwrap_or(false);
                let pr_lossless = p_obj
                    .get("lossless")
                    .and_then(|v| v.as_bool())
                    .unwrap_or(false);
                obj.insert("lossless".into(), serde_json::json!(ex_lossless || pr_lossless));
            }
            obj
        }
        (Some(ex), None) => ex.as_object().cloned().unwrap_or_default(),
        (None, Some(pr)) => pr.as_object().cloned().unwrap_or_default(),
        (None, None) => return None,
    };
    if !merged.contains_key("sourceName") {
        if is_local {
            merged.insert("sourceName".into(), serde_json::json!("Local File"));
            merged.insert("sourceKind".into(), serde_json::json!("local"));
        } else {
            merged.insert("sourceName".into(), serde_json::json!("YouTube Music"));
            merged.insert("sourceKind".into(), serde_json::json!("youtube"));
        }
    }
    Some(serde_json::Value::Object(merged))
}

#[tauri::command]
pub async fn playback_state(app: tauri::AppHandle) -> Result<serde_json::Value, String> {
    tauri::async_runtime::spawn_blocking(move || {
        let managed = lock(&app)?;
        let engine = managed.lock().map_err(|e| e.to_string())?;
        let s = &engine.state;
        Ok(
            serde_json::json!({"position":s.position,"duration":s.duration,"volume":engine.player.number("volume")?,"paused":s.paused,"ended":s.ended,"track":s.track,"entryId":s.entry_id,"loading":s.loading,"error":s.error,"repeat":s.repeat,"autoplay":s.autoplay,"mode":s.mode,"generation":s.generation,"historyRevision":s.history_revision,"audioInfo":s.audio_info}),
        )
    })
    .await
    .map_err(|e| e.to_string())?
}
#[tauri::command]
pub async fn seek(seconds: f64, app: tauri::AppHandle) -> Result<(), String> {
    if !seconds.is_finite() || seconds < 0.0 {
        return Err("Posisi tidak valid".into());
    }
    tauri::async_runtime::spawn_blocking(move || {
        let managed = lock(&app)?;
        let mut engine = managed.lock().map_err(|e| e.to_string())?;
        let duration = engine
            .player
            .number("duration")?
            .ok_or("Durasi lagu belum tersedia")?;
        if seconds > duration {
            return Err("Posisi melebihi durasi lagu".into());
        }
        engine
            .player
            .command(&["seek", &seconds.to_string(), "absolute+exact"])?;
        engine.state.position = seconds;
        Ok(())
    })
    .await
    .map_err(|e| e.to_string())?
}
#[tauri::command]
pub async fn set_volume(volume: f64, app: tauri::AppHandle) -> Result<(), String> {
    if !volume.is_finite() || !(0.0..=100.0).contains(&volume) {
        return Err("Volume tidak valid".into());
    }
    tauri::async_runtime::spawn_blocking(move || {
        lock(&app)?
            .lock()
            .map_err(|e| e.to_string())?
            .player
            .command(&["set", "volume", &volume.to_string()])
    })
    .await
    .map_err(|e| e.to_string())?
}
#[tauri::command]
pub async fn set_playback_options(
    repeat: String,
    autoplay: bool,
    app: tauri::AppHandle,
) -> Result<(), String> {
    if !["off", "once", "song", "queue"].contains(&repeat.as_str()) {
        return Err("Mode repeat tidak valid".into());
    }
    let managed = lock(&app)?;
    let mut engine = managed.lock().map_err(|e| e.to_string())?;
    app.state::<Store>()
        .0
        .lock()
        .map_err(|e| e.to_string())?
        .execute(
            "UPDATE desktop_playback_options SET repeat=?1,autoplay=?2 WHERE id=1",
            rusqlite::params![repeat, autoplay],
        )
        .map_err(|e| e.to_string())?;
    engine.state.repeat = repeat;
    engine.state.autoplay = autoplay;
    Ok(())
}
async fn advance(
    app: &tauri::AppHandle,
    previous: bool,
    automatic: bool,
    expected: Option<u64>,
) -> Result<(), String> {
    let (generation, current, repeat, autoplay, seed, paused, local_active) = {
        let managed = lock(app)?;
        let mut engine = managed.lock().map_err(|e| e.to_string())?;
        if !automatic {
            engine.state.generation += 1;
            engine.state.loading = false;
            engine.state.preparing = None;
        }
        let s = &engine.state;
        (
            s.generation,
            s.entry_id,
            s.repeat.clone(),
            s.autoplay,
            s.track.clone(),
            s.paused,
            s.local && !s.local_queue.is_empty(),
        )
    };
    if expected.is_some_and(|expected| expected != generation) {
        return Ok(());
    }
    if automatic && paused {
        return Ok(());
    }
    if local_active {
        let managed = lock(app)?;
        let mut engine = managed.lock().map_err(|e| e.to_string())?;
        if engine.state.generation != generation || (automatic && engine.state.paused) {
            return Ok(());
        }
        let len = engine.state.local_queue.len();
        if len == 0 {
            return Ok(());
        }
        let current_idx = engine.state.local_index.min(len - 1);
        let mut consume_once = false;
        let next_idx = if automatic && (engine.state.repeat == "song" || engine.state.repeat == "once") {
            consume_once = engine.state.repeat == "once";
            Some(current_idx)
        } else if previous {
            if current_idx > 0 {
                Some(current_idx - 1)
            } else if engine.state.repeat == "queue" {
                Some(len - 1)
            } else {
                None
            }
        } else if current_idx + 1 < len {
            Some(current_idx + 1)
        } else if engine.state.repeat == "queue" {
            Some(0)
        } else {
            None
        };
        if let Some(idx) = next_idx {
            let path = engine.state.local_queue[idx].clone();
            engine.state.local_index = idx;
            let _ = load_local_path(&mut engine, app, std::path::Path::new(&path), consume_once)?;
        }
        return Ok(());
    }
    let rows = {
        let store = app.state::<Store>();
        let db = store.0.lock().map_err(|e| e.to_string())?;
        queue::entries(&db)?
    };
    let index = rows.iter().position(|e| Some(e.entry_id) == current);
    let chosen = if previous {
        index
            .and_then(|i| i.checked_sub(1))
            .and_then(|i| rows.get(i))
            .cloned()
    } else {
        queue::next_index(index, rows.len(), &repeat, autoplay, automatic)
            .and_then(|i| rows.get(i))
            .cloned()
    };
    let chosen = if let Some(entry) = chosen {
        Some(entry)
    } else if !previous && autoplay {
        if let Some(seed) = seed {
            let (region, ytm_cookie) = {
                let store = app.state::<Store>();
                store
                    .0
                    .lock()
                    .ok()
                    .map(|db| {
                        let r = crate::discovery::read_region_and_reset(&db)
                            .map(|(r, _)| r)
                            .unwrap_or_else(|_| crate::discovery::DEFAULT_REGION.to_string());
                        let c = crate::ytm_auth::active_cookie(&db);
                        (r, c)
                    })
                    .unwrap_or_else(|| (crate::discovery::DEFAULT_REGION.to_string(), None))
            };
            let ytm_auth = ytm_cookie
                .as_deref()
                .and_then(crate::ytm_auth::sapisidhash_header);
            let candidates = crate::recommendations::radio_for_track(
                &seed,
                &region,
                ytm_cookie.as_deref(),
                ytm_auth.as_deref(),
                &app.state::<Store>(),
            )
            .await?;
            let managed = lock(app)?;
            let engine = managed.lock().map_err(|e| e.to_string())?;
            if engine.state.generation != generation || automatic && engine.state.paused {
                return Ok(());
            }
            let store = app.state::<Store>();
            let db = store.0.lock().map_err(|e| e.to_string())?;
            // Queue edits during the radio request still take precedence over autoplay.
            let rows = queue::entries(&db)?;
            let index = rows
                .iter()
                .position(|entry| Some(entry.entry_id) == current);
            if let Some(entry) = queue::next_index(index, rows.len(), &repeat, autoplay, automatic)
                .and_then(|i| rows.get(i))
                .cloned()
            {
                Some(entry)
            } else {
                let mut statement=db.prepare("SELECT video_id,title,artist FROM history ORDER BY played_at DESC,id DESC LIMIT 50").map_err(|e|e.to_string())?;
                let recent = statement
                    .query_map([], |row| {
                        Ok(Track {
                            id: row.get(0)?,
                            title: row.get(1)?,
                            channel: row.get(2)?,
                        })
                    })
                    .map_err(|e| e.to_string())?
                    .collect::<Result<Vec<_>, _>>()
                    .map_err(|e| e.to_string())?;
                let excluded = rows
                    .into_iter()
                    .map(|entry| entry.track)
                    .collect::<Vec<_>>();
                let candidates = crate::blocked::filter_tracks(&db, candidates);
                let track = crate::recommendations::choose(&seed, candidates, &excluded, &recent)
                    .ok_or("Tidak ada rekomendasi baru yang tersedia")?;
                let id = queue::append(&db, track.clone())?;
                Some(Entry {
                    entry_id: id,
                    track,
                })
            }
        } else {
            None
        }
    } else {
        None
    };
    if let Some(entry) = chosen {
        {
            let managed = lock(app)?;
            let engine = managed.lock().map_err(|e| e.to_string())?;
            if engine.state.generation != generation || automatic && engine.state.paused {
                return Ok(());
            }
        }
        let id = entry.track.id.clone();
        let track_for_smtc = entry.track.clone();
        let (generation, mode, cached) = select(
            app,
            entry.track,
            Some(entry.entry_id),
            !automatic,
            Some(generation),
        )?;
        sync_smtc(app, Some(&track_for_smtc), false);
        if automatic && repeat == "once" {
            let managed = lock(app)?;
            let mut engine = managed.lock().map_err(|e| e.to_string())?;
            if engine.state.generation == generation {
                engine.state.consume_once = true;
            }
        }
        finish_load(app, generation, id, mode, cached, 0.0).await
    } else {
        let smtc_update = {
            let managed = lock(app)?;
            let mut engine = managed.lock().map_err(|e| e.to_string())?;
            if previous {
                engine.player.command(&["seek", "0", "absolute+exact"])?;
                None
            } else if automatic {
                engine.state.ended = true;
                engine.state.paused = true;
                Some(engine.state.track.clone())
            } else {
                None
            }
        };
        if let Some(track) = smtc_update {
            sync_smtc(app, track.as_ref(), true);
        }
        Ok(())
    }
}
#[tauri::command]
pub async fn playback_next(app: tauri::AppHandle) -> Result<(), String> {
    let gate = app.state::<tokio::sync::Mutex<()>>();
    let _guard = gate.lock().await;
    advance(&app, false, false, None).await
}
#[tauri::command]
pub async fn playback_previous(app: tauri::AppHandle) -> Result<(), String> {
    let gate = app.state::<tokio::sync::Mutex<()>>();
    let _guard = gate.lock().await;
    {
        let managed = lock(&app)?;
        let mut engine = managed.lock().map_err(|e| e.to_string())?;
        if restart_previous(
            engine
                .player
                .number("time-pos")?
                .unwrap_or(engine.state.position),
        ) {
            engine.state.generation += 1;
            engine.state.loading = false;
            engine.player.command(&["seek", "0", "absolute+exact"])?;
            engine.state.position = 0.0;
            return Ok(());
        }
    }
    advance(&app, true, false, None).await
}
#[tauri::command]
pub async fn set_video_mode(mode: String, app: tauri::AppHandle) -> Result<(), String> {
    if !["audio", "video"].contains(&mode.as_str()) {
        return Err("Mode media tidak valid".into());
    }
    let (generation, id, position, old_mode) = {
        let managed = lock(&app)?;
        let mut engine = managed.lock().map_err(|e| e.to_string())?;
        if mode == engine.state.mode {
            return Ok(());
        }
        if mode == "video" && engine.surface == 0 {
            return Err("Embedded video tidak tersedia".into());
        }
        if engine.state.loading {
            return Err("Tunggu sampai lagu selesai disiapkan".into());
        }
        if engine.state.local || engine.state.track.is_none() {
            engine
                .player
                .command(&["set", "vid", if mode == "video" { "auto" } else { "no" }])?;
            engine.state.mode = mode;
            return Ok(());
        }
        let position = engine
            .player
            .number("time-pos")?
            .unwrap_or(engine.state.position);
        let old = engine.state.mode.clone();
        engine.state.generation += 1;
        engine.state.loading = true;
        engine.state.error = None;
        engine.state.prepared = None;
        (
            engine.state.generation,
            engine.state.track.as_ref().unwrap().id.clone(),
            position,
            old,
        )
    };
    let result = extract(&app, &id, &mode).await;
    let managed = lock(&app)?;
    let mut engine = managed.lock().map_err(|e| e.to_string())?;
    if engine.state.generation != generation {
        return Ok(());
    }
    let position = engine.player.number("time-pos")?.unwrap_or(position);
    match result {
        Ok(source) => {
            engine.state.mode = mode;
            let old = engine.state.source.clone();
            engine.state.rollback = old
                .clone()
                .map(|source| (old_mode.clone(), source, position));
            if let Err(error) = load(&mut engine, &source, position) {
                engine.state.mode = old_mode;
                engine.state.rollback = None;
                if let Some(old) = old {
                    let _ = load(&mut engine, &old, position);
                }
                engine.state.error = Some(error.clone());
                return Err(error);
            }
            Ok(())
        }
        Err(error) => {
            engine.state.loading = false;
            engine.state.error = Some(error.clone());
            Err(error)
        }
    }
}
#[tauri::command]
pub async fn set_video_bounds(
    x: f64,
    y: f64,
    width: f64,
    height: f64,
    visible: bool,
    app: tauri::AppHandle,
) -> Result<(), String> {
    if [x, y, width, height]
        .iter()
        .any(|v| !v.is_finite() || v.abs() > 100_000.0)
        || width < 0.0
        || height < 0.0
    {
        return Err("Batas video tidak valid".into());
    }
    let managed = lock(&app)?;
    let mut engine = managed.lock().map_err(|e| e.to_string())?;
    engine.bounds = (x, y, width, height, visible);
    update_surface(&app, &engine)
}
fn update_surface(app: &tauri::AppHandle, engine: &Engine) -> Result<(), String> {
    if engine.surface == 0 {
        return Ok(());
    }
    let app_handle = app.clone();
    let surface = engine.surface;
    let (x, y, w, h, visible) = engine.bounds;
    let video = engine.state.mode == "video";
    app.run_on_main_thread(move || {
        let Some(window) = app_handle.get_webview_window("main") else {
            return;
        };
        let Ok(scale) = window.scale_factor() else {
            return;
        };
        if let Err(error) = video_surface::bounds(
            surface,
            (x * scale).round() as i32,
            (y * scale).round() as i32,
            (w * scale).round() as i32,
            (h * scale).round() as i32,
            visible && w > 0.0 && h > 0.0 && video && !window.is_minimized().unwrap_or(true),
        ) {
            eprintln!("Video surface: {error}");
        }
    })
    .map_err(|e| e.to_string())
}
#[tauri::command]
pub async fn open_local(app: tauri::AppHandle) -> Result<Option<String>, String> {
    let Some(file) = rfd::AsyncFileDialog::new()
        .add_filter(
            "Media",
            &[
                "mp3", "flac", "wav", "ogg", "opus", "m4a", "aac", "wma", "mp4", "mkv", "webm",
            ],
        )
        .pick_file()
        .await
    else {
        return Ok(None);
    };
    let path = file.path().canonicalize().map_err(|e| e.to_string())?;
    if !path.is_file() {
        return Err("Berkas tidak ditemukan".into());
    }
    let source = Source::simple(path.to_str().ok_or("Path tidak didukung")?.into());
    let file_name = file.file_name();
    let managed = lock(&app)?;
    let mut engine = managed.lock().map_err(|e| e.to_string())?;
    engine.state.generation += 1;
    engine.state.track = Some(Track {
        id: format!("local:{file_name}"),
        title: file_name.clone(),
        channel: Some("Audio Lokal".into()),
    });
    engine.state.entry_id = None;
    engine.state.local = true;
    engine.state.local_queue.clear();
    engine.state.local_index = 0;
    engine.state.paused = false;
    engine.state.error = None;
    engine.state.failures = 0;
    engine.state.prepared = None;
    engine.state.position = 0.0;
    engine.state.duration = None;
    engine.state.listening_session += 1;
    engine.state.rollback = None;
    engine.state.consume_once = false;
    engine.state.preparing = None;
    engine.state.audio_info = None;
    load(&mut engine, &source, 0.0)?;
    Ok(Some(file_name))
}

fn registered_local_roots(app: &tauri::AppHandle) -> Result<Vec<std::path::PathBuf>, String> {
    let store = app.state::<Store>();
    let db = store.0.lock().map_err(|e| e.to_string())?;
    let mut stmt = db
        .prepare("SELECT path FROM local_folders")
        .map_err(|e| e.to_string())?;
    let folders: Vec<String> = stmt
        .query_map([], |r| r.get(0))
        .map_err(|e| e.to_string())?
        .collect::<Result<Vec<_>, _>>()
        .map_err(|e| e.to_string())?;
    Ok(folders
        .into_iter()
        .filter_map(|folder| std::path::PathBuf::from(folder).canonicalize().ok())
        .collect())
}

fn load_local_path(
    engine: &mut Engine,
    app: &tauri::AppHandle,
    canonical: &std::path::Path,
    consume_once: bool,
) -> Result<String, String> {
    let file_name = canonical
        .file_stem()
        .and_then(|s| s.to_str())
        .unwrap_or("Audio Lokal")
        .to_string();
    let folder_name = canonical
        .parent()
        .and_then(|p| p.file_name())
        .and_then(|s| s.to_str())
        .unwrap_or("Audio Lokal")
        .to_string();
    let source = Source::simple(canonical.to_str().ok_or("Path tidak didukung")?.into());
    let track = Track {
        id: format!("local:{file_name}"),
        title: file_name.clone(),
        channel: Some(folder_name),
    };
    engine.state.generation += 1;
    engine.state.track = Some(track.clone());
    engine.state.entry_id = None;
    engine.state.local = true;
    engine.state.paused = false;
    engine.state.ended = false;
    engine.state.error = None;
    engine.state.failures = 0;
    engine.state.prepared = None;
    engine.state.position = 0.0;
    engine.state.duration = None;
    engine.state.listening_session += 1;
    engine.state.rollback = None;
    engine.state.consume_once = consume_once;
    engine.state.preparing = None;
    engine.state.audio_info = None;
    sync_smtc(app, Some(&track), false);
    load(engine, &source, 0.0)?;
    Ok(file_name)
}

#[tauri::command]
pub fn play_local_file(path: String, app: tauri::AppHandle) -> Result<String, String> {
    let canonical = std::path::PathBuf::from(&path)
        .canonicalize()
        .map_err(|_| "Berkas audio lokal tidak ditemukan.".to_string())?;
    if !canonical.is_file() {
        return Err("Berkas audio lokal tidak ditemukan.".into());
    }
    let roots = registered_local_roots(&app)?;
    if !roots.iter().any(|root| canonical.starts_with(root)) {
        return Err("Berkas berada di luar folder musik yang terdaftar.".into());
    }
    let managed = lock(&app)?;
    let mut engine = managed.lock().map_err(|e| e.to_string())?;
    engine.state.local_queue.clear();
    engine.state.local_index = 0;
    load_local_path(&mut engine, &app, &canonical, false)
}

#[tauri::command]
pub fn play_local_queue(
    paths: Vec<String>,
    start_index: usize,
    shuffle: Option<bool>,
    app: tauri::AppHandle,
) -> Result<String, String> {
    if paths.is_empty() {
        return Err("Daftar lagu lokal kosong.".into());
    }
    let roots = registered_local_roots(&app)?;
    let mut valid: Vec<String> = Vec::new();
    let mut target_path: Option<String> = None;
    for (idx, raw) in paths.into_iter().enumerate() {
        let Ok(canonical) = std::path::PathBuf::from(&raw).canonicalize() else {
            continue;
        };
        if !canonical.is_file() || !roots.iter().any(|root| canonical.starts_with(root)) {
            continue;
        }
        if let Some(s) = canonical.to_str() {
            let owned = s.to_string();
            if idx == start_index {
                target_path = Some(owned.clone());
            }
            valid.push(owned);
        }
    }
    if valid.is_empty() {
        return Err("Tidak ada berkas audio lokal valid untuk diputar.".into());
    }
    let mut index = if shuffle.unwrap_or(false) {
        let mut seed = std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .map(|d| d.as_nanos() as u64)
            .unwrap_or(0x9E37_79B9_7F4A_7C15);
        for i in (1..valid.len()).rev() {
            seed = seed
                .wrapping_mul(6364136223846793005)
                .wrapping_add(1442695040888963407);
            let j = (seed as usize) % (i + 1);
            valid.swap(i, j);
        }
        0
    } else if let Some(target) = target_path {
        valid.iter().position(|p| p == &target).unwrap_or(0)
    } else {
        start_index.min(valid.len() - 1)
    };
    index = index.min(valid.len() - 1);
    let chosen = valid[index].clone();
    let managed = lock(&app)?;
    let mut engine = managed.lock().map_err(|e| e.to_string())?;
    engine.state.local_queue = valid;
    engine.state.local_index = index;
    load_local_path(&mut engine, &app, std::path::Path::new(&chosen), false)
}

async fn worker(app: tauri::AppHandle) {
    let mut sleep_ms: u64 = 100;
    loop {
        tokio::time::sleep(Duration::from_millis(sleep_ms)).await;
        let mut next_sleep_ms: u64 = 100;
        let action = (|| -> Result<Option<(u64, bool, String, String, f64)>, String> {
            let managed = lock(&app)?;
            let mut engine = managed.lock().map_err(|e| e.to_string())?;
            if engine.state.paused && !engine.state.loading {
                next_sleep_ms = 250;
            }
            if !engine.state.paused || engine.state.loading {
                if let Some(position) = engine.player.number("time-pos")? {
                    engine.state.position = position;
                }
            }
            if !engine.state.recorded
                && !engine.state.local
                && !engine.state.paused
                && !engine.state.loading
                && engine.state.position > 0.0
            {
                if let Some(track) = &engine.state.track {
                    let session = format!(
                        "desktop-{}-{}-{}",
                        std::process::id(),
                        engine.state.generation,
                        std::time::SystemTime::now()
                            .duration_since(std::time::UNIX_EPOCH)
                            .map_err(|e| e.to_string())?
                            .as_nanos()
                    );
                    let record_history = crate::settings::record_history(&app);
                    if record_history {
                        app.state::<Store>().0.lock().map_err(|e|e.to_string())?.execute("INSERT OR IGNORE INTO history(session,video_id,title,artist) VALUES(?1,?2,?3,?4)",rusqlite::params![session,track.id,track.title,track.channel]).map_err(|e|e.to_string())?;
                    }
                    crate::settings::notify(
                        &app,
                        &track.title,
                        track.channel.as_deref().unwrap_or("Sela"),
                    );
                    if record_history {
                        engine.state.history_revision += 1;
                    }
                    engine.state.recorded = true;
                }
            }
            if let Some(duration) = engine.player.number("duration")? {
                engine.state.duration = Some(duration);
            }
            // Apply deferred post-load seek once WASAPI audio output is active (prevents FLAC `ao=null` silence).
            if !engine.state.loading
                && engine.state.active_id.is_some()
                && engine.state.position > 0.05
            {
                if let Some(target) = engine.state.pending_seek.take() {
                    let safe_target = match engine.state.duration {
                        Some(dur) if dur > 3.0 => target.min((dur - 2.0).max(0.0)),
                        _ => target,
                    };
                    if safe_target > 0.5 {
                        let _ = engine.player.command(&[
                            "seek",
                            &safe_target.to_string(),
                            "absolute+keyframes",
                        ]);
                        engine.state.position = safe_target;
                    }
                }
            }
            if !engine.state.loading && engine.state.active_id.is_some() {
                let needs_probe = engine
                    .state
                    .audio_info
                    .as_ref()
                    .and_then(|v| v.get("codec"))
                    .and_then(|v| v.as_str())
                    .is_none();
                if needs_probe {
                    let probed = read_audio_info(&engine.player);
                    engine.state.audio_info =
                        merge_audio_info(engine.state.audio_info.as_ref(), probed, engine.state.local);
                }
                if let (Some(track), Some(duration)) = (&engine.state.track, engine.state.duration)
                {
                    crate::lyrics::refine(&track.id, duration);
                }
            }
            crate::scrobbling::observe(
                &app,
                engine.state.listening_session,
                engine.state.track.as_ref(),
                engine.state.duration,
                engine.state.position,
                !engine.state.paused
                    && !engine.state.loading
                    && !engine.state.ended
                    && !engine.player.flag("paused-for-cache")?,
            );
            if engine.bounds.4 {
                let _ = update_surface(&app, &engine);
            }
            while let Some(event) = engine.player.event()? {
                match event {
                    player::Event::Start(id) => {
                        if engine.state.active_id != Some(id) {
                            continue;
                        }
                    }
                    player::Event::Loaded => {
                        if engine.state.active_id.is_some() {
                            engine.state.loading = false;
                            engine.state.rollback = None;
                            let probed = read_audio_info(&engine.player);
                            engine.state.audio_info =
                                merge_audio_info(engine.state.audio_info.as_ref(), probed, engine.state.local);
                            if engine.state.consume_once && engine.state.repeat == "once" {
                                app.state::<Store>().0.lock().map_err(|e|e.to_string())?.execute("UPDATE desktop_playback_options SET repeat='off' WHERE id=1",[]).map_err(|e|e.to_string())?;
                                engine.state.repeat = "off".into();
                            }
                            engine.state.consume_once = false;
                        }
                    }
                    player::Event::End { id, reason, error } => {
                        if !engine.state.accept_end(id) {
                            continue;
                        }
                        engine.state.loading = false;
                        let interrupted = reason == 0
                            && premature_end(engine.state.position, engine.state.duration);
                        if reason == 0 && !interrupted {
                            engine.state.ended = true;
                            if !engine.state.paused
                                && (!engine.state.local || !engine.state.local_queue.is_empty())
                            {
                                return Ok(Some((
                                    engine.state.generation,
                                    false,
                                    String::new(),
                                    String::new(),
                                    0.0,
                                )));
                            }
                        } else if reason == 4 || interrupted {
                            if let Some((mode, source, position)) = engine.state.rollback.take() {
                                engine.state.mode = mode;
                                let result = load(&mut engine, &source, position);
                                engine.state.error = Some(format!(
                                    "Video gagal dimuat ({error}); mode sebelumnya dipulihkan"
                                ));
                                result?;
                                continue;
                            }
                            engine.state.prepared = None;
                            if let Some(ref tr) = engine.state.track {
                                cache_evict_stream(&tr.id);
                                sources::mark_upgrade_failed(
                                    &tr.title,
                                    tr.channel.as_deref().unwrap_or(""),
                                );
                                // Only mark Innertube failed if the failing stream was actually YouTube;
                                // if an external FLAC/Addon/Archive failed, keep fast YouTube Innertube intact!
                                let was_yt = engine
                                    .state
                                    .audio_info
                                    .as_ref()
                                    .and_then(|v| v.get("sourceKind"))
                                    .and_then(|v| v.as_str())
                                    .map(|k| k == "youtube")
                                    .unwrap_or(true);
                                if was_yt {
                                    mark_innertube_failed(&tr.id);
                                }
                            }
                            if engine.state.retry_allowed() {
                                engine.state.failures += 1;
                                engine.state.generation += 1;
                                engine.state.loading = true;
                                return Ok(engine.state.track.as_ref().map(|track| {
                                    (
                                        engine.state.generation,
                                        true,
                                        track.id.clone(),
                                        engine.state.mode.clone(),
                                        engine.state.position,
                                    )
                                }));
                            }
                            engine.state.error =
                                Some(format!("Pemutaran gagal ({error}); coba putar lagu lagi"));
                        }
                    }
                }
            }
            Ok(None)
        })();
        sleep_ms = next_sleep_ms;
        match action {
            Ok(Some((generation, retry, id, mode, position))) => {
                let app = app.clone();
                tauri::async_runtime::spawn(async move {
                    if retry {
                        let _ = finish_load(&app, generation, id, mode, None, position).await;
                        return;
                    }
                    for attempt in 0..3 {
                        if attempt > 0 {
                            tokio::time::sleep(Duration::from_secs(attempt * 2)).await;
                        }
                        {
                            let managed = app.state::<Mutex<Engine>>();
                            let Ok(engine) = managed.lock() else { return };
                            if engine.state.generation != generation || engine.state.paused {
                                return;
                            }
                        }
                        match advance(&app, false, true, Some(generation)).await {
                            Ok(()) => return,
                            Err(error) => {
                                let managed = app.state::<Mutex<Engine>>();
                                let Ok(mut engine) = managed.lock() else {
                                    return;
                                };
                                if engine.state.generation != generation {
                                    return;
                                }
                                engine.state.error = Some(error);
                                engine.state.loading = false;
                            }
                        }
                    }
                });
            }
            Err(error) => {
                if let Ok(mut engine) = app.state::<Mutex<Engine>>().lock() {
                    engine.state.error = Some(error);
                }
            }
            _ => {}
        }
        prepare_next(&app);
    }
}
fn prepare_next(app: &tauri::AppHandle) {
    let candidate = (|| -> Result<Option<(u64, String, String)>, String> {
        let managed = lock(app)?;
        let mut engine = managed.lock().map_err(|e| e.to_string())?;
        if engine.state.loading || engine.state.local || engine.state.track.is_none() {
            return Ok(None);
        }
        let store = app.state::<Store>();
        let db = store.0.lock().map_err(|e| e.to_string())?;
        let rows = queue::entries(&db)?;
        let next = rows
            .iter()
            .position(|e| Some(e.entry_id) == engine.state.entry_id)
            .and_then(|i| rows.get(i + 1));
        let Some(next) = next else { return Ok(None) };
        let key = (
            engine.state.generation,
            next.track.id.clone(),
            engine.state.mode.clone(),
        );
        if engine.state.preparing.as_ref() == Some(&key)
            || engine.state.prepared.as_ref().is_some_and(|p| {
                p.id == key.1 && p.mode == key.2 && p.at.elapsed() < Duration::from_secs(120)
            })
        {
            return Ok(None);
        }
        engine.state.preparing = Some(key.clone());
        Ok(Some(key))
    })();
    if let Ok(Some((generation, id, mode))) = candidate {
        let app = app.clone();
        tauri::async_runtime::spawn(async move {
            let result = extract(&app, &id, &mode).await;
            if let Ok(mut engine) = app.state::<Mutex<Engine>>().lock() {
                if engine.state.generation == generation
                    && engine.state.preparing.as_ref()
                        == Some(&(generation, id.clone(), mode.clone()))
                {
                    if let Ok(source) = result {
                        engine.state.preparing = None;
                        engine.state.prepared = Some(Prepared {
                            id,
                            mode,
                            source,
                            at: Instant::now(),
                        });
                    }
                }
            };
        });
    }
}
pub(crate) fn system_indonesian() -> bool {
    #[cfg(windows)]
    {
        #[link(name = "kernel32")]
        extern "system" {
            fn GetUserDefaultUILanguage() -> u16;
        }
        unsafe { GetUserDefaultUILanguage() & 0x03ff == 0x21 }
    }
    #[cfg(not(windows))]
    {
        std::env::var("LANG").unwrap_or_default().starts_with("id")
    }
}
pub fn hotkey(app: &tauri::AppHandle, action: usize) {
    if action == 1 || action == 2 {
        let app = app.clone();
        tauri::async_runtime::spawn(async move {
            let result = if action == 1 {
                playback_next(app.clone()).await
            } else {
                playback_previous(app.clone()).await
            };
            if let Err(error) = result {
                if let Ok(mut engine) = app.state::<Mutex<Engine>>().lock() {
                    engine.state.error = Some(error);
                }
            }
        });
        return;
    }
    if let Ok(mut engine) = app.state::<Mutex<Engine>>().lock() {
        let result = if action == 0 {
            let paused = !engine.state.paused;
            engine
                .player
                .command(&["set", "pause", if paused { "yes" } else { "no" }])
                .map(|()| engine.state.paused = paused)
        } else {
            engine.player.number("volume").and_then(|volume| {
                engine.player.command(&[
                    "set",
                    "volume",
                    &(volume.unwrap_or(80.0) + if action == 3 { 5.0 } else { -5.0 })
                        .clamp(0.0, 100.0)
                        .to_string(),
                ])
            })
        };
        if let Err(error) = result {
            engine.state.error = Some(error);
        } else if action == 0 {
            let track = engine.state.track.clone();
            let paused = engine.state.paused;
            drop(engine);
            sync_smtc(app, track.as_ref(), paused);
        }
    }
}
struct TrayLabels {
    show: tauri::menu::MenuItem<tauri::Wry>,
    pause: tauri::menu::MenuItem<tauri::Wry>,
    exit: tauri::menu::MenuItem<tauri::Wry>,
}
pub(crate) fn snapshot_for_together(app: &tauri::AppHandle) -> serde_json::Value {
    let Ok(managed) = lock(app) else {
        return serde_json::json!({
            "track": serde_json::Value::Null,
            "position": 0.0,
            "duration": serde_json::Value::Null,
            "volume": 80.0,
            "paused": true,
            "repeat": "off",
            "autoplay": true,
            "audioInfo": serde_json::Value::Null
        });
    };
    let Ok(engine) = managed.lock() else {
        return serde_json::json!({
            "track": serde_json::Value::Null,
            "position": 0.0,
            "duration": serde_json::Value::Null,
            "volume": 80.0,
            "paused": true,
            "repeat": "off",
            "autoplay": true,
            "audioInfo": serde_json::Value::Null
        });
    };
    let volume = engine.player.number("volume").ok().flatten().unwrap_or(80.0);
    let pos = engine
        .player
        .number("time-pos")
        .ok()
        .flatten()
        .unwrap_or(engine.state.position);
    let dur = engine
        .player
        .number("duration")
        .ok()
        .flatten()
        .or(engine.state.duration);
    serde_json::json!({
        "track": engine.state.track,
        "position": pos,
        "duration": dur,
        "volume": volume,
        "paused": engine.state.paused,
        "repeat": engine.state.repeat,
        "autoplay": engine.state.autoplay,
        "audioInfo": engine.state.audio_info
    })
}

pub(crate) fn execute_remote_action(
    app: &tauri::AppHandle,
    action: &str,
    value: Option<f64>,
) -> Result<(), String> {
    match action {
        "toggle" | "play" | "pause" => {
            let managed = lock(app)?;
            let mut engine = managed.lock().map_err(|e| e.to_string())?;
            let next_paused = match action {
                "play" => false,
                "pause" => true,
                _ => !engine.state.paused,
            };
            engine
                .player
                .command(&["set", "pause", if next_paused { "yes" } else { "no" }])?;
            engine.state.paused = next_paused;
            let track = engine.state.track.clone();
            drop(engine);
            sync_smtc(app, track.as_ref(), next_paused);
            Ok(())
        }
        "seek" => {
            let secs = value.ok_or("Posisi seek diperlukan.")?.max(0.0);
            if !secs.is_finite() {
                return Err("Posisi seek tidak valid.".into());
            }
            let managed = lock(app)?;
            let mut engine = managed.lock().map_err(|e| e.to_string())?;
            engine
                .player
                .command(&["seek", &secs.to_string(), "absolute+exact"])?;
            engine.state.position = secs;
            Ok(())
        }
        "volume" => {
            let vol = value.ok_or("Nilai volume diperlukan.")?;
            if !vol.is_finite() {
                return Err("Nilai volume tidak valid.".into());
            }
            let clamped = vol.clamp(0.0, 100.0);
            let managed = lock(app)?;
            let engine = managed.lock().map_err(|e| e.to_string())?;
            engine
                .player
                .command(&["set", "volume", &clamped.to_string()])?;
            Ok(())
        }
        "next" => {
            let app_clone = app.clone();
            tauri::async_runtime::spawn(async move {
                let _ = playback_next(app_clone).await;
            });
            Ok(())
        }
        "prev" => {
            let app_clone = app.clone();
            tauri::async_runtime::spawn(async move {
                let _ = playback_previous(app_clone).await;
            });
            Ok(())
        }
        _ => Err(format!("Aksi remote tidak dikenal: {action}")),
    }
}

pub fn set_tray_language(app: &tauri::AppHandle, language: &str) -> Result<(), String> {
    let labels = app.state::<TrayLabels>();
    let english = language == "en" || language == "system" && !system_indonesian();
    labels
        .show
        .set_text(if english { "Open Sela" } else { "Buka Sela" })
        .map_err(|_| "SETTINGS_LANGUAGE")?;
    labels
        .pause
        .set_text(if english {
            "Play / pause"
        } else {
            "Putar / jeda"
        })
        .map_err(|_| "SETTINGS_LANGUAGE")?;
    labels
        .exit
        .set_text(if english { "Quit" } else { "Keluar" })
        .map_err(|_| "SETTINGS_LANGUAGE")?;
    Ok(())
}
pub fn setup(app: &mut tauri::App) -> Result<(), Box<dyn std::error::Error>> {
    let settings = app
        .state::<crate::settings::SettingsState>()
        .0
        .lock()
        .map_err(|e| e.to_string())?
        .clone();
    let mut state = Playback::default();
    state.mode = settings.initial_mode.clone();
    {
        let store = app.state::<Store>();
        let db = store.0.lock().map_err(|e| e.to_string())?;
        audio_fx::initialize(&db)?;
        db.execute_batch("CREATE TABLE IF NOT EXISTS desktop_playback_options(id INTEGER PRIMARY KEY CHECK(id=1),repeat TEXT NOT NULL DEFAULT 'off',autoplay INTEGER NOT NULL DEFAULT 1);INSERT OR IGNORE INTO desktop_playback_options(id) VALUES(1);")?;
        (state.repeat, state.autoplay) = db.query_row(
            "SELECT repeat,autoplay FROM desktop_playback_options WHERE id=1",
            [],
            |r| Ok((r.get(0)?, r.get(1)?)),
        )?;
    }
    #[cfg(windows)]
    let hwnd = app
        .get_webview_window("main")
        .ok_or("Main window missing")?
        .hwnd()?
        .0 as isize;
    #[cfg(not(windows))]
    let hwnd = 0isize;
    #[cfg(windows)]
    let surface = video_surface::create(hwnd)?;
    #[cfg(not(windows))]
    let surface = 0;
    let native = player::Player::with_surface(
        &app.path().resource_dir()?.join("libmpv-2.dll"),
        (surface != 0).then_some(surface),
    )?;
    native.command(&["set", "volume", &settings.initial_volume.to_string()])?;
    native.command(&[
        "set",
        "vid",
        if state.mode == "video" { "auto" } else { "no" },
    ])?;
    {
        let store = app.state::<Store>();
        let db = store.0.lock().map_err(|e| e.to_string())?;
        let fx = audio_fx::read(&db);
        let _ = apply_audio_fx_to_player(&native, &fx);
    }
    app.manage(smtc::SmtcState::new(hwnd, app.handle().clone()));
    app.manage(Mutex::new(MiniWindowState {
        active: false,
        compact: false,
        was_maximized: true,
        previous_size: None,
        previous_pos: None,
        mini_pos: None,
    }));
    app.manage(Mutex::new(Engine {
        player: native,
        state,
        surface,
        bounds: (0.0, 0.0, 0.0, 0.0, false),
    }));
    app.manage(tokio::sync::Mutex::new(()));
    app.manage(discord::Presence::new());
    let english =
        settings.language == "en" || settings.language == "system" && !system_indonesian();
    let show = tauri::menu::MenuItem::with_id(
        app,
        "show",
        if english { "Open Sela" } else { "Buka Sela" },
        true,
        None::<&str>,
    )?;
    let pause = tauri::menu::MenuItem::with_id(
        app,
        "pause",
        if english {
            "Play / pause"
        } else {
            "Putar / jeda"
        },
        true,
        None::<&str>,
    )?;
    let exit = tauri::menu::MenuItem::with_id(
        app,
        "exit",
        if english { "Quit" } else { "Keluar" },
        true,
        None::<&str>,
    )?;
    let menu = tauri::menu::Menu::with_items(app, &[&show, &pause, &exit])?;
    app.manage(TrayLabels { show, pause, exit });
    let mut tray = tauri::tray::TrayIconBuilder::new()
        .tooltip("Sela")
        .menu(&menu)
        .on_menu_event(|app, event| match event.id.as_ref() {
            "show" => {
                hide_island(app);
                if let Some(window) = app.get_webview_window("main") {
                    let _ = window.show();
                    let _ = window.unminimize();
                    let _ = window.set_focus();
                }
            }
            "pause" => {
                if let Ok(mut engine) = app.state::<Mutex<Engine>>().lock() {
                    let paused = !engine.state.paused;
                    if engine
                        .player
                        .command(&["set", "pause", if paused { "yes" } else { "no" }])
                        .is_ok()
                    {
                        engine.state.paused = paused;
                    }
                }
            }
            "exit" => app.exit(0),
            _ => {}
        });
    if let Some(icon) = app.default_window_icon() {
        tray = tray.icon(icon.clone());
    }
    tray.build(app)?;
    if let Some(window) = app.get_webview_window("main") {
        let _ = window.set_theme(Some(tauri::Theme::Dark));
        let _ = window.set_background_color(Some(tauri::window::Color(18, 19, 22, 255)));
        let _ = window.maximize();
        crate::win_native::init(app.handle());
        let _ = ensure_island_window(app.handle());
        let handle = app.handle().clone();
        window.on_window_event(move |event| match event {
            tauri::WindowEvent::Resized(_) => {
                if let Some(window) = handle.get_webview_window("main") {
                    let minimized = window.is_minimized().unwrap_or(false);
                    let visible = window.is_visible().unwrap_or(false);
                    let app_clone = handle.clone();
                    if minimized {
                        tauri::async_runtime::spawn(async move {
                            show_island(&app_clone);
                        });
                    } else if visible {
                        tauri::async_runtime::spawn(async move {
                            hide_island(&app_clone);
                        });
                    }
                }
            }
            tauri::WindowEvent::CloseRequested { api, .. } => {
                if handle
                    .state::<crate::settings::SettingsState>()
                    .0
                    .lock()
                    .map(|s| s.close_to_tray)
                    .unwrap_or(false)
                {
                    if let Some(window) = handle.get_webview_window("main") {
                        if window.hide().is_ok() {
                            api.prevent_close();
                            let app_clone = handle.clone();
                            tauri::async_runtime::spawn(async move {
                                show_island(&app_clone);
                            });
                        }
                    }
                } else {
                    ISLAND_SHUTDOWN.store(true, std::sync::atomic::Ordering::Relaxed);
                    hide_island(&handle);
                }
            }
            tauri::WindowEvent::Destroyed => {
                ISLAND_SHUTDOWN.store(true, std::sync::atomic::Ordering::Relaxed);
            }
            _ => {}
        });
    }
    tauri::async_runtime::spawn(worker(app.handle().clone()));
    crate::ytm_auth::spawn_auto_sync_loop(app.handle().clone());
    Ok(())
}
#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn eof_is_consumed_once_and_stale_events_are_ignored() {
        let mut state = Playback::default();
        state.active_id = Some(7);
        assert!(!state.accept_end(6));
        assert!(state.accept_end(7));
        assert!(!state.accept_end(7));
    }
    #[test]
    fn pause_blocks_recovery_and_retry_budget_is_bounded() {
        let mut state = Playback::default();
        state.paused = true;
        assert!(!state.retry_allowed());
        state.paused = false;
        assert!(state.retry_allowed());
        state.failures = 2;
        assert!(!state.retry_allowed());
    }
    #[test]
    fn previous_restarts_only_above_three_seconds() {
        assert!(!restart_previous(3.0));
        assert!(restart_previous(3.01));
    }
}

#[cfg(test)]
mod stream_tests {
    use super::*;
    #[test]
    fn early_eof_is_failure_but_short_tail_is_completion() {
        assert!(premature_end(20.0, Some(100.0)));
        assert!(!premature_end(99.0, Some(100.0)));
        assert!(!premature_end(20.0, None));
    }
}
