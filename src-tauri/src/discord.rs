use discord_rich_presence::{activity, DiscordIpc, DiscordIpcClient};
use serde::{Deserialize, Serialize};
use std::sync::{Arc, Mutex};

const APP_ID: &str = "1559834159294324766";
const DOWNLOAD_URL: &str = "https://selamusic.rifaldi.my.id/";
const BADGE_URL: &str =
    "https://raw.githubusercontent.com/muhammadrifaldi65/sela_music_player/main/src-tauri/icons/128x128.png";
const MAX_FIELD: usize = 128;

pub struct Presence(pub Arc<Mutex<Option<DiscordIpcClient>>>);

impl Presence {
    pub fn new() -> Self {
        Self(Arc::new(Mutex::new(None)))
    }
}

fn default_true() -> bool {
    true
}

#[derive(Clone, Debug, Serialize, Deserialize, PartialEq)]
#[serde(rename_all = "camelCase", default)]
pub struct RpcConfig {
    /// Which slot Discord repeats after "Listening to" in member list: `app` | `line1` | `line2`.
    pub status_line: String,
    /// Optional custom application name override (empty keeps "Sela").
    pub app_name: String,
    /// Card first (bold) line (`details`): `title` | `artist`.
    pub line1: String,
    /// Card second line (`state`): `artist` | `title` | `paused_artist` | `off`.
    pub line2: String,
    /// Show the song artwork (`assets.large_image`).
    #[serde(default = "default_true")]
    pub cover: bool,
    /// Show the Sela corner badge on the artwork (`assets.small_image`).
    #[serde(default = "default_true")]
    pub badge: bool,
    /// Third line / artwork hover text (`assets.large_text`): `title` | `artist` | `app` | `off`.
    pub line3: String,
    /// Make line 1 clickable to YouTube Music.
    #[serde(default = "default_true")]
    pub link_line1: bool,
    /// Make line 2 clickable to YouTube Music.
    pub link_line2: bool,
    /// Make cover artwork clickable to YouTube Music.
    #[serde(default = "default_true")]
    pub link_cover: bool,
    /// Show elapsed/remaining progress bar while playing.
    #[serde(default = "default_true")]
    pub timestamps: bool,
    /// Keep the card up while paused (without progress bar).
    #[serde(default = "default_true")]
    pub show_paused: bool,
    /// Privacy mode: only show "Listening to Sela", hiding title/artist/artwork/bar/buttons.
    pub hide_details: bool,
    /// First action button: `listen` | `app` | `off`.
    pub button1: String,
    /// Second action button: `listen` | `app` | `off`.
    pub button2: String,
}

impl Default for RpcConfig {
    fn default() -> Self {
        Self {
            status_line: "line1".into(),
            app_name: String::new(),
            line1: "title".into(),
            line2: "paused_artist".into(),
            cover: true,
            badge: true,
            line3: "title".into(),
            link_line1: true,
            link_line2: false,
            link_cover: true,
            timestamps: true,
            show_paused: true,
            hide_details: false,
            button1: "listen".into(),
            button2: "app".into(),
        }
    }
}

#[tauri::command]
pub async fn discord_connect(state: tauri::State<'_, Presence>) -> Result<(), String> {
    let slot = Arc::clone(&state.0);
    tauri::async_runtime::spawn_blocking(move || {
        let mut client = DiscordIpcClient::new(APP_ID);
        client
            .connect()
            .map_err(|_| "Buka Discord desktop terlebih dahulu".to_string())?;
        let mut guard = slot.lock().map_err(|e| e.to_string())?;
        if let Some(old) = guard.as_mut() {
            let _ = old.clear_activity();
            let _ = old.close();
        }
        *guard = Some(client);
        Ok(())
    })
    .await
    .map_err(|e| e.to_string())?
}

#[tauri::command]
pub async fn discord_clear(state: tauri::State<'_, Presence>) -> Result<(), String> {
    let slot = Arc::clone(&state.0);
    tauri::async_runtime::spawn_blocking(move || {
        let mut guard = slot.lock().map_err(|e| e.to_string())?;
        if let Some(mut client) = guard.take() {
            let result = client.clear_activity().map_err(|e| e.to_string());
            let _ = client.close();
            result
        } else {
            Ok(())
        }
    })
    .await
    .map_err(|e| e.to_string())?
}

#[tauri::command]
pub async fn discord_update(
    title: String,
    artist: String,
    video_id: String,
    position: f64,
    duration: f64,
    paused: bool,
    config: Option<RpcConfig>,
    state: tauri::State<'_, Presence>,
    settings: tauri::State<'_, crate::settings::SettingsState>,
) -> Result<(), String> {
    let indonesian = {
        let settings = settings.0.lock().map_err(|_| "SETTINGS_LOCK")?;
        settings.language == "id"
            || settings.language == "system" && crate::desktop::system_indonesian()
    };
    let cfg = config.unwrap_or_default();
    let payload = build_activity(
        title, artist, video_id, position, duration, paused, indonesian, &cfg,
    )?;
    let slot = Arc::clone(&state.0);
    tauri::async_runtime::spawn_blocking(move || {
        let mut guard = slot.lock().map_err(|e| e.to_string())?;
        let client = guard.as_mut().ok_or("Discord belum terhubung")?;
        client
            .set_activity(payload)
            .map_err(|_| "Aktivitas Discord gagal diperbarui".into())
    })
    .await
    .map_err(|e| e.to_string())?
}

fn clamp_field(s: &str) -> String {
    let trimmed = s.trim();
    let mut out: String = match trimmed.char_indices().nth(MAX_FIELD) {
        Some(_) => trimmed.chars().take(MAX_FIELD - 1).chain(['…']).collect(),
        None => trimmed.to_owned(),
    };
    while out.chars().count() < 2 {
        out.push('\u{2800}');
    }
    out
}

fn is_valid_yt_id(id: &str) -> bool {
    id.len() == 11
        && id
            .bytes()
            .all(|b| b.is_ascii_alphanumeric() || b == b'_' || b == b'-')
}

fn slot_text(
    slot: &str,
    title: &str,
    artist: &str,
    app_name: &str,
    paused: bool,
    indonesian: bool,
) -> Option<String> {
    let artist_opt = (!artist.trim().is_empty()).then(|| artist.trim().to_string());
    let title_opt = (!title.trim().is_empty()).then(|| title.trim().to_string());
    match slot {
        "title" => title_opt,
        "artist" => artist_opt,
        "paused_artist" => match artist_opt {
            Some(a) if paused => Some(format!(
                "{} · {a}",
                if indonesian { "Dijeda" } else { "Paused" }
            )),
            Some(a) => Some(a),
            None if paused => Some(if indonesian { "Dijeda" } else { "Paused" }.to_string()),
            None => None,
        },
        "app" => Some(app_name.to_string()),
        _ => None,
    }
}

fn build_activity(
    title: String,
    artist: String,
    video_id: String,
    position: f64,
    duration: f64,
    paused: bool,
    indonesian: bool,
    cfg: &RpcConfig,
) -> Result<activity::Activity<'static>, String> {
    if title.is_empty()
        || title.len() > 512
        || artist.len() > 512
        || (!video_id.is_empty() && !is_valid_yt_id(&video_id))
        || !position.is_finite()
        || !duration.is_finite()
        || position < 0.0
        || duration <= 0.0
    {
        return Err("Metadata aktivitas tidak valid".into());
    }

    let yt_id = is_valid_yt_id(&video_id).then_some(video_id);
    let custom_app = cfg.app_name.trim();
    let app_name = if custom_app.is_empty() {
        "Sela"
    } else {
        custom_app
    };

    let mut payload = activity::Activity::new().activity_type(activity::ActivityType::Listening);
    if !custom_app.is_empty() {
        payload = payload.name(clamp_field(custom_app));
    }

    if cfg.hide_details {
        payload = payload.status_display_type(activity::StatusDisplayType::Name);
        return Ok(payload);
    }

    let song_url = yt_id
        .as_ref()
        .map(|id| format!("https://music.youtube.com/watch?v={id}"));

    let line1 = slot_text(&cfg.line1, &title, &artist, app_name, paused, indonesian)
        .unwrap_or_else(|| title.clone());
    payload = payload.details(clamp_field(&line1));
    if cfg.link_line1 {
        if let Some(url) = &song_url {
            payload = payload.details_url(url.clone());
        }
    }

    let line2 = slot_text(&cfg.line2, &title, &artist, app_name, paused, indonesian);
    #[cfg(not(target_os = "android"))]
    let active_party = crate::together::active_discord_party();
    #[cfg(target_os = "android")]
    let active_party: Option<(String, usize)> = None;

    let effective_line2 = match (&line2, &active_party) {
        (Some(text), Some((code, _))) => Some(format!("{text} · Room {code}")),
        (None, Some((code, _))) => Some(format!("Room {code}")),
        (Some(text), None) => Some(text.clone()),
        (None, None) => None,
    };

    if let Some(text) = &effective_line2 {
        payload = payload.state(clamp_field(text));
        if cfg.link_line2 && active_party.is_none() {
            if let Some(url) = &song_url {
                payload = payload.state_url(url.clone());
            }
        }
    }

    if let Some((code, listeners)) = active_party {
        let count = listeners.clamp(1, 16) as i32;
        payload = payload.party(activity::Party::new().id(code).size([count, 16]));
    }

    payload = payload.status_display_type(match cfg.status_line.as_str() {
        "app" => activity::StatusDisplayType::Name,
        "line2" if effective_line2.is_some() => activity::StatusDisplayType::State,
        "line2" => activity::StatusDisplayType::Details,
        _ => activity::StatusDisplayType::Details,
    });

    if cfg.cover {
        if let Some(id) = &yt_id {
            let image = format!("https://i.ytimg.com/vi/{id}/hqdefault.jpg");
            let mut assets = activity::Assets::new().large_image(image);
            if let Some(line3) = slot_text(&cfg.line3, &title, &artist, app_name, paused, indonesian)
            {
                assets = assets.large_text(clamp_field(&line3));
            }
            if cfg.link_cover {
                if let Some(url) = &song_url {
                    assets = assets.large_url(url.clone());
                }
            }
            if cfg.badge {
                assets = assets
                    .small_image(BADGE_URL)
                    .small_text(clamp_field(app_name));
            }
            payload = payload.assets(assets);
        }
    }

    let download_label = if indonesian {
        "Unduh Sela"
    } else {
        "Download Sela"
    };
    let mut buttons: Vec<activity::Button<'static>> = Vec::new();
    for slot in [&cfg.button1, &cfg.button2] {
        match slot.as_str() {
            "listen" => {
                if let Some(url) = &song_url {
                    buttons.push(activity::Button::new(
                        "Listen on YouTube Music",
                        url.clone(),
                    ));
                }
            }
            "app" => {
                buttons.push(activity::Button::new(download_label, DOWNLOAD_URL));
            }
            _ => {}
        }
    }
    if !buttons.is_empty() {
        payload = payload.buttons(buttons);
    }

    if cfg.timestamps && !paused {
        let now = std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .map_err(|e| e.to_string())?
            .as_secs() as i64;
        let start = now - position as i64;
        payload = payload.timestamps(
            activity::Timestamps::new()
                .start(start)
                .end(start + duration as i64),
        );
    }

    Ok(payload)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn activity_payload_displays_song_title_in_compact_status() {
        let cfg = RpcConfig::default();
        for paused in [false, true] {
            let payload = build_activity(
                "Song".into(),
                "Artist".into(),
                "dQw4w9WgXcQ".into(),
                12.0,
                240.0,
                paused,
                false,
                &cfg,
            )
            .unwrap();
            let json = serde_json::to_value(payload).unwrap();
            assert_eq!(json["type"], 2);
            assert_eq!(json["details"], "Song");
            assert_eq!(
                json["details_url"],
                "https://music.youtube.com/watch?v=dQw4w9WgXcQ"
            );
            assert_eq!(json["status_display_type"], 2);
            assert_eq!(
                json["assets"]["large_image"],
                "https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg"
            );
            assert_eq!(json["assets"]["large_text"], "Song");
            assert_eq!(
                json["assets"]["large_url"],
                "https://music.youtube.com/watch?v=dQw4w9WgXcQ"
            );
            assert_eq!(json["assets"]["small_image"], BADGE_URL);
            assert_eq!(json["assets"]["small_text"], "Sela");
            assert_eq!(json["buttons"][0]["label"], "Listen on YouTube Music");
            assert_eq!(json["buttons"][1]["label"], "Download Sela");
            assert_eq!(json["buttons"][1]["url"], DOWNLOAD_URL);
            if paused {
                assert!(json.get("timestamps").is_none());
                assert_eq!(json["state"], "Paused · Artist");
            } else {
                let start = json["timestamps"]["start"].as_i64().unwrap();
                let end = json["timestamps"]["end"].as_i64().unwrap();
                assert_eq!(end - start, 240);
                assert_eq!(json["state"], "Artist");
            }
        }
    }

    #[test]
    fn hide_details_strips_track_info() {
        let cfg = RpcConfig {
            hide_details: true,
            app_name: "My Player".into(),
            ..RpcConfig::default()
        };
        let payload = build_activity(
            "Secret Song".into(),
            "Secret Artist".into(),
            "dQw4w9WgXcQ".into(),
            10.0,
            200.0,
            false,
            true,
            &cfg,
        )
        .unwrap();
        let json = serde_json::to_value(payload).unwrap();
        assert_eq!(json["type"], 2);
        assert_eq!(json["name"], "My Player");
        assert_eq!(json["status_display_type"], 0);
        assert!(json.get("details").is_none());
        assert!(json.get("state").is_none());
        assert!(json.get("assets").is_none());
        assert!(json.get("buttons").is_none());
        assert!(json.get("timestamps").is_none());
    }

    #[test]
    fn custom_slots_and_local_track_omit_youtube_links() {
        let cfg = RpcConfig {
            status_line: "line2".into(),
            line1: "artist".into(),
            line2: "title".into(),
            cover: true,
            badge: false,
            line3: "off".into(),
            timestamps: false,
            button1: "listen".into(),
            button2: "app".into(),
            ..RpcConfig::default()
        };
        let payload = build_activity(
            "Local Track".into(),
            "Indie Band".into(),
            "".into(),
            30.0,
            180.0,
            false,
            true,
            &cfg,
        )
        .unwrap();
        let json = serde_json::to_value(payload).unwrap();
        assert_eq!(json["details"], "Indie Band");
        assert_eq!(json["state"], "Local Track");
        assert_eq!(json["status_display_type"], 1);
        assert!(json.get("details_url").is_none());
        assert!(json.get("assets").is_none());
        assert!(json.get("timestamps").is_none());
        assert_eq!(json["buttons"].as_array().unwrap().len(), 1);
        assert_eq!(json["buttons"][0]["label"], "Unduh Sela");
    }
}
