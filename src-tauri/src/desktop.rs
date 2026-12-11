use crate::{
    audio_fx, discord, extractor,
    library::{Entry, Track},
    offline, player, queue, smtc, video_surface, youtube, Store,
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

#[tauri::command]
pub async fn search(query: String, app: tauri::AppHandle) -> Result<serde_json::Value, String> {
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
async fn extract(app: &tauri::AppHandle, id: &str, mode: &str) -> Result<Source, String> {
    if mode != "video" {
        if let Some(store) = app.try_state::<Store>() {
            if let Ok(db) = store.0.lock() {
                if let Some(path) = offline::local_path(&db, id) {
                    return Ok(Source {
                        video: path.to_string_lossy().into(),
                        audio: None,
                    });
                }
            }
        }
    }
    let audio_quality = app
        .try_state::<Store>()
        .and_then(|s| s.0.lock().ok().map(|db| audio_fx::read(&db).audio_quality))
        .unwrap_or_else(|| "highest".into());
    let format_selector = if mode == "video" {
        "bestvideo[height<=1080][protocol*=m3u8]+bestaudio[protocol*=m3u8]/bestvideo[height<=1080]+bestaudio/best[height<=1080]"
    } else {
        match audio_quality.as_str() {
            "saver" => "worstaudio[protocol*=m3u8]/bestaudio[abr<=96]/bestaudio",
            "standard" => "bestaudio[protocol*=m3u8]/bestaudio[abr<=160]/bestaudio",
            _ => "bestaudio[protocol*=m3u8]/bestaudio[acodec*=opus]/bestaudio",
        }
    };
    let dir = app.path().resource_dir().map_err(|e| e.to_string())?;
    let mut command = tokio::process::Command::new(dir.join("yt-dlp.exe"));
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
        &format!("https://www.youtube.com/watch?v={id}"),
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
    })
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
    let start = format!("start={position}");
    // audio-files is a per-file option; it cannot leak into the next audio-only load.
    let options = if let Some(audio) = &source.audio {
        format!("{start},audio-files=%{}%{}", audio.len(), audio)
    } else {
        start
    };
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
    if !valid_id(&video_id) {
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
    let base_af = audio_fx::build_af_string(fx);
    let full_af = if base_af.is_empty() {
        VIZ_AF_FILTER.to_string()
    } else {
        format!("{base_af},{VIZ_AF_FILTER}")
    };
    if player.command(&["set", "af", &full_af]).is_err() {
        player.command(&["set", "af", &base_af])?;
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

const ISLAND_COMPACT: (f64, f64) = (324.0, 44.0);
const ISLAND_EXPANDED: (f64, f64) = (596.0, 176.0);
const ISLAND_TOP_MARGIN: f64 = 0.0;
static ISLAND_PINNED: std::sync::atomic::AtomicBool = std::sync::atomic::AtomicBool::new(false);

fn island_top_center(
    window: &tauri::WebviewWindow,
    (w, h): (f64, f64),
) -> Option<(tauri::PhysicalPosition<i32>, tauri::LogicalSize<f64>)> {
    let monitor = window
        .current_monitor()
        .ok()
        .flatten()
        .or_else(|| window.primary_monitor().ok().flatten())?;
    let pos = monitor.position();
    let size = monitor.size();
    let scale = monitor.scale_factor();
    let pw = (w * scale).round() as i32;
    let x = pos.x + (size.width as i32 - pw) / 2;
    let y = pos.y + (ISLAND_TOP_MARGIN * scale).round() as i32;
    Some((
        tauri::PhysicalPosition::new(x, y),
        tauri::LogicalSize::new(w, h),
    ))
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
    .inner_size(ISLAND_COMPACT.0, ISLAND_COMPACT.1)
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
    if let Some((pos, size)) = island_top_center(&win, ISLAND_COMPACT) {
        let _ = win.set_size(size);
        let _ = win.set_position(pos);
    }
    Some(win)
}

fn show_island(app: &tauri::AppHandle) {
    // Do not overlap with Mini Player mode
    if let Some(mini) = app.try_state::<Mutex<MiniWindowState>>() {
        if mini.lock().map(|m| m.active).unwrap_or(false) {
            return;
        }
    }
    if let Some(win) = ensure_island_window(app) {
        let target = if ISLAND_PINNED.load(std::sync::atomic::Ordering::Relaxed) {
            ISLAND_EXPANDED
        } else {
            ISLAND_COMPACT
        };
        if let Some((pos, size)) = island_top_center(&win, target) {
            let _ = win.set_size(size);
            let _ = win.set_position(pos);
        }
        let _ = win.set_always_on_top(true);
        let _ = win.show();
    }
}

fn hide_island(app: &tauri::AppHandle) {
    if let Some(win) = app.get_webview_window("island") {
        let _ = win.hide();
    }
}

#[tauri::command]
pub fn set_island_pinned(pinned: bool, app: tauri::AppHandle) -> Result<(), String> {
    ISLAND_PINNED.store(pinned, std::sync::atomic::Ordering::Relaxed);
    if let Some(win) = app.get_webview_window("island") {
        let target = if pinned {
            ISLAND_EXPANDED
        } else {
            ISLAND_COMPACT
        };
        if let Some((pos, size)) = island_top_center(&win, target) {
            let _ = win.set_size(size);
            let _ = win.set_position(pos);
        }
    }
    Ok(())
}

#[tauri::command]
pub fn set_island_expanded(expanded: bool, app: tauri::AppHandle) -> Result<(), String> {
    let Some(win) = app.get_webview_window("island") else {
        return Ok(());
    };
    let target = if expanded {
        ISLAND_EXPANDED
    } else {
        ISLAND_COMPACT
    };
    if let Some((pos, size)) = island_top_center(&win, target) {
        let _ = win.set_size(size);
        let _ = win.set_position(pos);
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
            let candidates = crate::recommendations::radio_with_auth(
                &seed.id,
                &region,
                ytm_cookie.as_deref(),
                ytm_auth.as_deref(),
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
    let source = Source {
        video: path.to_str().ok_or("Path tidak didukung")?.into(),
        audio: None,
    };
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
    let source = Source {
        video: canonical.to_str().ok_or("Path tidak didukung")?.into(),
        audio: None,
    };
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
            if !engine.state.loading && engine.state.active_id.is_some() {
                if engine.state.audio_info.is_none() {
                    engine.state.audio_info = read_audio_info(&engine.player);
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
                            engine.state.audio_info = read_audio_info(&engine.player);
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
                    hide_island(&handle);
                }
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
