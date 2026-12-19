#[cfg(target_os = "android")]
mod android_jni;
#[cfg(not(target_os = "android"))]
mod audio_fx;
mod backup;
mod blocked;
mod canvas;
mod channel;
mod comments;
mod community;
#[cfg(not(target_os = "android"))]
mod data_management;
#[cfg(not(target_os = "android"))]
mod desktop;
#[cfg(not(target_os = "android"))]
mod discord;
mod discovery;
#[cfg(not(target_os = "android"))]
mod extractor;
mod history;
mod home;
mod library;
#[cfg(not(target_os = "android"))]
mod local_library;
mod lyrics;
mod lyrics_translate;
#[cfg(target_os = "android")]
mod mobile;
#[cfg(any(target_os = "android", test))]
mod native_store;
mod offline;
#[cfg(not(target_os = "android"))]
mod player;
mod playlist_import;
mod preferences;
mod queue;
mod recommendations;
#[cfg(not(target_os = "android"))]
mod scrobbling;
mod settings;
mod smart_mix;
mod sources;
mod suggestions;
#[cfg(not(target_os = "android"))]
mod smtc;
#[cfg(not(target_os = "android"))]
mod stream_proxy;
mod sync;
#[cfg(not(target_os = "android"))]
mod together;
mod updater;
#[cfg(not(target_os = "android"))]
mod video_surface;
#[cfg(not(target_os = "android"))]
mod win_native;
#[cfg(not(target_os = "android"))]
mod youtube;
mod ytm_auth;
#[cfg(not(target_os = "android"))]
use desktop::*;
#[cfg(target_os = "android")]
use mobile::*;
use rusqlite::{params, Connection};
use serde::{Deserialize, Serialize};
use std::sync::{Arc, Mutex, OnceLock};
use tauri::Manager;

static HTTP_CLIENT: OnceLock<reqwest::Client> = OnceLock::new();

pub(crate) fn http_client() -> &'static reqwest::Client {
    HTTP_CLIENT.get_or_init(|| {
        reqwest::Client::builder()
            .timeout(std::time::Duration::from_secs(12))
            .pool_max_idle_per_host(6)
            .user_agent("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
            .build()
            .unwrap_or_else(|_| reqwest::Client::new())
    })
}

pub(crate) struct Store(pub(crate) Arc<Mutex<Connection>>);
#[derive(Serialize, Deserialize)]
struct Playlist {
    id: i64,
    name: String,
    cover_video_id: Option<String>,
    track_count: i64,
}
#[tauri::command]
fn playlists(store: tauri::State<Store>) -> Result<Vec<Playlist>, String> {
    let db = store.0.lock().map_err(|e| e.to_string())?;
    let mut statement = db
        .prepare(
            "SELECT p.id, p.name,
                (SELECT pe.video_id FROM playlist_entries pe WHERE pe.playlist_id = p.id ORDER BY pe.position ASC, pe.id ASC LIMIT 1) AS cover_video_id,
                (SELECT COUNT(*) FROM playlist_entries pe WHERE pe.playlist_id = p.id) AS track_count
             FROM playlists p
             ORDER BY p.id DESC",
        )
        .map_err(|e| e.to_string())?;
    let result = statement
        .query_map([], |r| {
            Ok(Playlist {
                id: r.get(0)?,
                name: r.get(1)?,
                cover_video_id: r.get(2)?,
                track_count: r.get(3)?,
            })
        })
        .map_err(|e| e.to_string())?
        .collect::<Result<Vec<_>, _>>()
        .map_err(|e| e.to_string());
    result
}
#[tauri::command]
fn create_playlist(name: String, store: tauri::State<Store>) -> Result<i64, String> {
    let name = name.trim();
    if name.is_empty() || name.chars().count() > 120 {
        return Err("Nama playlist harus 1–120 karakter".into());
    }
    let db = store.0.lock().map_err(|e| e.to_string())?;
    db.execute("INSERT INTO playlists(name) VALUES (?1)", params![name])
        .map_err(|e| e.to_string())?;
    Ok(db.last_insert_rowid())
}
#[tauri::command]
fn delete_playlist(id: i64, store: tauri::State<Store>) -> Result<(), String> {
    store
        .0
        .lock()
        .map_err(|e| e.to_string())?
        .execute("DELETE FROM playlists WHERE id=?1", [id])
        .map_err(|e| e.to_string())?;
    Ok(())
}
#[tauri::command]
fn add_track(
    playlist_id: i64,
    track: library::Track,
    store: tauri::State<Store>,
) -> Result<(), String> {
    let db = store.0.lock().map_err(|e| e.to_string())?;
    library::add(&db, playlist_id, track)
}
#[tauri::command]
fn playlist_tracks(
    playlist_id: i64,
    store: tauri::State<Store>,
) -> Result<Vec<library::Entry>, String> {
    let db = store.0.lock().map_err(|e| e.to_string())?;
    library::entries(&db, playlist_id)
}
#[tauri::command]
fn reorder_tracks(
    playlist_id: i64,
    ids: Vec<i64>,
    store: tauri::State<Store>,
) -> Result<(), String> {
    let mut db = store.0.lock().map_err(|e| e.to_string())?;
    library::reorder(&mut db, playlist_id, ids)
}
#[tauri::command]
fn sort_playlist(
    playlist_id: i64,
    by: String,
    store: tauri::State<Store>,
) -> Result<Vec<library::Entry>, String> {
    let mut db = store.0.lock().map_err(|e| e.to_string())?;
    library::sort(&mut db, playlist_id, &by)
}
#[tauri::command]
fn deduplicate_playlist(
    playlist_id: i64,
    store: tauri::State<Store>,
) -> Result<usize, String> {
    let mut db = store.0.lock().map_err(|e| e.to_string())?;
    library::deduplicate(&mut db, playlist_id)
}
#[tauri::command]
fn remove_track(entry_id: i64, store: tauri::State<Store>) -> Result<(), String> {
    store
        .0
        .lock()
        .map_err(|e| e.to_string())?
        .execute("DELETE FROM playlist_entries WHERE id=?1", [entry_id])
        .map_err(|e| e.to_string())?;
    Ok(())
}

#[tauri::command]
fn rename_playlist(id: i64, name: String, store: tauri::State<Store>) -> Result<(), String> {
    let name = name.trim();
    if name.is_empty() || name.chars().count() > 120 {
        return Err("Nama playlist harus 1–120 karakter".into());
    }
    let changed = store
        .0
        .lock()
        .map_err(|e| e.to_string())?
        .execute(
            "UPDATE playlists SET name=?1 WHERE id=?2",
            params![name, id],
        )
        .map_err(|e| e.to_string())?;
    if changed == 0 {
        return Err("Playlist tidak ditemukan".into());
    }
    Ok(())
}

#[tauri::command]
async fn replace_queue_from_playlist(
    playlist_id: i64,
    store: tauri::State<'_, Store>,
    app: tauri::AppHandle,
) -> Result<Vec<library::Entry>, String> {
    let entries = {
        let mut db = store.0.lock().map_err(|e| e.to_string())?;
        queue::replace_from_playlist(&mut db, playlist_id)?
    };
    sync_queue(&app, &store).await?;
    Ok(entries)
}

#[tauri::command]
async fn play_playlist_shuffled(
    playlist_id: i64,
    store: tauri::State<'_, Store>,
    app: tauri::AppHandle,
) -> Result<Vec<library::Entry>, String> {
    let mut tracks: Vec<library::Track> = {
        let db = store.0.lock().map_err(|e| e.to_string())?;
        library::entries(&db, playlist_id)?
            .into_iter()
            .map(|e| e.track)
            .collect()
    };
    if tracks.is_empty() {
        return Err("Playlist masih kosong".into());
    }
    shuffle_tracks(&mut tracks);
    let entries = {
        let mut db = store.0.lock().map_err(|e| e.to_string())?;
        queue::replace_with_tracks(&mut db, &tracks)?
    };
    sync_queue(&app, &store).await?;
    Ok(entries)
}

#[tauri::command]
async fn clear_upcoming_queue(
    store: tauri::State<'_, Store>,
    app: tauri::AppHandle,
) -> Result<usize, String> {
    let removed = {
        let mut db = store.0.lock().map_err(|e| e.to_string())?;
        queue::clear_upcoming(&mut db)?
    };
    sync_queue(&app, &store).await?;
    Ok(removed)
}

#[tauri::command]
fn save_queue_as_playlist(name: String, store: tauri::State<Store>) -> Result<i64, String> {
    let name = name.trim();
    if name.is_empty() || name.chars().count() > 120 {
        return Err("Nama playlist harus 1–120 karakter".into());
    }
    let mut db = store.0.lock().map_err(|e| e.to_string())?;
    let items = queue::entries(&db)?;
    if items.is_empty() {
        return Err("Antrean masih kosong.".into());
    }
    let tx = db.transaction().map_err(|e| e.to_string())?;
    tx.execute("INSERT INTO playlists(name) VALUES (?1)", params![name])
        .map_err(|e| e.to_string())?;
    let playlist_id = tx.last_insert_rowid();
    for item in items {
        library::add(&tx, playlist_id, item.track)?;
    }
    tx.commit().map_err(|e| e.to_string())?;
    Ok(playlist_id)
}

#[tauri::command]
fn queue_entries(store: tauri::State<Store>) -> Result<Vec<library::Entry>, String> {
    let db = store.0.lock().map_err(|e| e.to_string())?;
    queue::entries(&db)
}
#[tauri::command]
async fn enqueue(
    track: library::Track,
    store: tauri::State<'_, Store>,
    app: tauri::AppHandle,
) -> Result<i64, String> {
    let id = {
        let db = store.0.lock().map_err(|e| e.to_string())?;
        queue::append(&db, track)?
    };
    sync_queue(&app, &store).await?;
    Ok(id)
}
#[tauri::command]
async fn enqueue_next(
    track: library::Track,
    store: tauri::State<'_, Store>,
    app: tauri::AppHandle,
) -> Result<i64, String> {
    let id = {
        let mut db = store.0.lock().map_err(|e| e.to_string())?;
        queue::insert_next(&mut db, track)?
    };
    sync_queue(&app, &store).await?;
    Ok(id)
}
#[tauri::command]
async fn shuffle_queue(
    store: tauri::State<'_, Store>,
    app: tauri::AppHandle,
) -> Result<(), String> {
    {
        let mut db = store.0.lock().map_err(|e| e.to_string())?;
        queue::shuffle_upcoming(&mut db)?;
    }
    sync_queue(&app, &store).await
}
#[tauri::command]
async fn start_song_radio(
    track: library::Track,
    store: tauri::State<'_, Store>,
    app: tauri::AppHandle,
) -> Result<Vec<library::Entry>, String> {
    let (region, ytm_cookie) = {
        let db = store.0.lock().map_err(|e| e.to_string())?;
        let r = discovery::read_region_and_reset(&db)
            .map(|(r, _)| r)
            .unwrap_or_else(|_| discovery::DEFAULT_REGION.to_string());
        let c = ytm_auth::active_cookie(&db);
        (r, c)
    };
    let ytm_auth_hdr = ytm_cookie.as_deref().and_then(ytm_auth::sapisidhash_header);
    let candidates = recommendations::radio_for_track(
        &track,
        &region,
        ytm_cookie.as_deref(),
        ytm_auth_hdr.as_deref(),
        &store,
    )
    .await?;
    let mut tracks = vec![track.clone()];
    let mut seen = std::collections::HashSet::new();
    seen.insert(track.id.clone());
    for candidate in candidates {
        if seen.insert(candidate.id.clone()) {
            tracks.push(candidate);
            if tracks.len() >= 25 {
                break;
            }
        }
    }
    let entries = {
        let mut db = store.0.lock().map_err(|e| e.to_string())?;
        queue::replace_with_tracks(&mut db, &tracks)?
    };
    sync_queue(&app, &store).await?;
    Ok(entries)
}
#[tauri::command]
async fn reorder_queue(
    ids: Vec<i64>,
    store: tauri::State<'_, Store>,
    app: tauri::AppHandle,
) -> Result<(), String> {
    {
        let mut db = store.0.lock().map_err(|e| e.to_string())?;
        queue::reorder(&mut db, ids)?;
    }
    sync_queue(&app, &store).await
}
#[tauri::command]
async fn remove_queue_entry(
    id: i64,
    store: tauri::State<'_, Store>,
    app: tauri::AppHandle,
) -> Result<(), String> {
    store
        .0
        .lock()
        .map_err(|e| e.to_string())?
        .execute("DELETE FROM queue_entries WHERE id=?1", [id])
        .map_err(|e| e.to_string())?;
    sync_queue(&app, &store).await
}

#[tauri::command]
async fn select_queue_entry(
    id: i64,
    store: tauri::State<'_, Store>,
    app: tauri::AppHandle,
) -> Result<(), String> {
    store
        .0
        .lock()
        .map_err(|e| e.to_string())?
        .execute("UPDATE queue_state SET current_entry=?1 WHERE id=1", [id])
        .map_err(|e| e.to_string())?;
    sync_queue(&app, &store).await
}
#[tauri::command]
fn current_queue_entry(store: tauri::State<Store>) -> Result<Option<library::Entry>, String> {
    let db = store.0.lock().map_err(|e| e.to_string())?;
    let id: Option<i64> = db
        .query_row(
            "SELECT current_entry FROM queue_state WHERE id=1",
            [],
            |r| r.get(0),
        )
        .map_err(|e| e.to_string())?;
    Ok(queue::entries(&db)?
        .into_iter()
        .find(|entry| Some(entry.entry_id) == id))
}

async fn sync_queue(_app: &tauri::AppHandle, _store: &Store) -> Result<(), String> {
    #[cfg(target_os = "android")]
    mobile::sync_queue(_app, _store).await?;
    Ok(())
}

#[tauri::command]
fn offline_tracks(store: tauri::State<Store>) -> Result<offline::OfflineLibrary, String> {
    let db = store.0.lock().map_err(|e| e.to_string())?;
    offline::list(&db)
}

#[tauri::command]
fn remove_offline_track(video_id: String, store: tauri::State<Store>) -> Result<(), String> {
    let db = store.0.lock().map_err(|e| e.to_string())?;
    offline::remove(&db, &video_id)
}

#[tauri::command]
fn clear_all_offline_tracks(store: tauri::State<Store>) -> Result<usize, String> {
    let db = store.0.lock().map_err(|e| e.to_string())?;
    offline::clear_all(&db)
}

fn shuffle_tracks(tracks: &mut [library::Track]) {
    if tracks.len() < 2 {
        return;
    }
    let mut seed = std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map(|d| d.as_nanos() as u64)
        .unwrap_or(0x517cc1b727220a95);
    for i in (1..tracks.len()).rev() {
        seed ^= seed << 13;
        seed ^= seed >> 7;
        seed ^= seed << 17;
        let j = (seed as usize) % (i + 1);
        tracks.swap(i, j);
    }
}

#[tauri::command]
async fn play_liked_tracks(
    shuffle: Option<bool>,
    store: tauri::State<'_, Store>,
    app: tauri::AppHandle,
) -> Result<Vec<library::Entry>, String> {
    let mut tracks = {
        let db = store.0.lock().map_err(|e| e.to_string())?;
        discovery::read_liked_tracks(&db)?
    };
    if tracks.is_empty() {
        return Err("Belum ada lagu yang disukai.".into());
    }
    if shuffle.unwrap_or(false) {
        shuffle_tracks(&mut tracks);
    }
    let entries = {
        let mut db = store.0.lock().map_err(|e| e.to_string())?;
        queue::replace_with_tracks(&mut db, &tracks)?
    };
    sync_queue(&app, &store).await?;
    Ok(entries)
}

#[tauri::command]
async fn play_offline_tracks(
    shuffle: Option<bool>,
    store: tauri::State<'_, Store>,
    app: tauri::AppHandle,
) -> Result<Vec<library::Entry>, String> {
    let mut tracks: Vec<library::Track> = {
        let db = store.0.lock().map_err(|e| e.to_string())?;
        offline::list(&db)?
            .items
            .into_iter()
            .map(|item| library::Track {
                id: item.id,
                title: item.title,
                channel: item.channel,
            })
            .collect()
    };
    if tracks.is_empty() {
        return Err("Belum ada lagu yang tersimpan offline.".into());
    }
    if shuffle.unwrap_or(false) {
        shuffle_tracks(&mut tracks);
    }
    let entries = {
        let mut db = store.0.lock().map_err(|e| e.to_string())?;
        queue::replace_with_tracks(&mut db, &tracks)?
    };
    sync_queue(&app, &store).await?;
    Ok(entries)
}

fn encode_base64(input: &[u8]) -> String {
    const TABLE: &[u8; 64] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    let mut out = String::with_capacity(input.len().div_ceil(3) * 4);
    for chunk in input.chunks(3) {
        let b0 = chunk[0];
        let b1 = *chunk.get(1).unwrap_or(&0);
        let b2 = *chunk.get(2).unwrap_or(&0);
        out.push(TABLE[(b0 >> 2) as usize] as char);
        out.push(TABLE[(((b0 & 0x03) << 4) | (b1 >> 4)) as usize] as char);
        if chunk.len() > 1 {
            out.push(TABLE[(((b1 & 0x0f) << 2) | (b2 >> 6)) as usize] as char);
        } else {
            out.push('=');
        }
        if chunk.len() > 2 {
            out.push(TABLE[(b2 & 0x3f) as usize] as char);
        } else {
            out.push('=');
        }
    }
    out
}

#[tauri::command]
async fn fetch_artwork_data_url(video_id: String) -> Result<String, String> {
    if !offline::valid_id(&video_id) {
        return Err("ID video tidak valid.".into());
    }
    let client = http_client();
    for variant in ["maxresdefault.jpg", "sddefault.jpg", "hqdefault.jpg"] {
        let url = format!("https://i.ytimg.com/vi/{video_id}/{variant}");
        if let Ok(resp) = client.get(&url).send().await {
            if resp.status().is_success() {
                if let Ok(bytes) = resp.bytes().await {
                    if bytes.len() > 1024 && bytes.len() <= 3 * 1024 * 1024 {
                        return Ok(format!("data:image/jpeg;base64,{}", encode_base64(&bytes)));
                    }
                }
            }
        }
    }
    Err("Cover lagu tidak ditemukan.".into())
}

#[tauri::command]
async fn play_tracks_now(
    mut tracks: Vec<library::Track>,
    shuffle: Option<bool>,
    store: tauri::State<'_, Store>,
    app: tauri::AppHandle,
) -> Result<Vec<library::Entry>, String> {
    if tracks.is_empty() {
        return Err("Daftar lagu kosong.".into());
    }
    if tracks.len() > 200 {
        tracks.truncate(200);
    }
    if shuffle.unwrap_or(false) {
        shuffle_tracks(&mut tracks);
    }
    let entries = {
        let mut db = store.0.lock().map_err(|e| e.to_string())?;
        queue::replace_with_tracks(&mut db, &tracks)?
    };
    sync_queue(&app, &store).await?;
    Ok(entries)
}

#[tauri::command]
fn platform() -> &'static str {
    if cfg!(target_os = "android") {
        "android"
    } else {
        "windows"
    }
}
#[tauri::command]
fn quit_app(app: tauri::AppHandle) {
    app.exit(0);
}

#[cfg_attr(mobile, tauri::mobile_entry_point)]
pub fn run() {
    let builder = tauri::Builder::default();
    #[cfg(not(target_os = "android"))]
    let builder = builder
        .plugin(tauri_plugin_global_shortcut::Builder::new().build())
        .plugin(tauri_plugin_autostart::Builder::new().build())
        .plugin(tauri_plugin_notification::init());
    #[cfg(target_os = "android")]
    let builder = builder.plugin(mobile::init());
    let builder = builder.setup(|app| {
        let dir = app.path().app_data_dir()?;
        std::fs::create_dir_all(&dir)?;
        let db = Connection::open(dir.join("sela.sqlite"))?;
        db.execute_batch(
            "PRAGMA foreign_keys=ON;
             PRAGMA journal_mode=WAL;
             PRAGMA synchronous=NORMAL;
             PRAGMA temp_store=MEMORY;
             PRAGMA cache_size=-8000;
             CREATE TABLE IF NOT EXISTS playlists(id INTEGER PRIMARY KEY, name TEXT NOT NULL);",
        )?;
        library::initialize(&db)?;
        queue::initialize(&db)?;
        history::initialize(&db)?;
        preferences::initialize(&db)?;
        discovery::initialize(&db)?;
        offline::initialize(&db)?;
        blocked::initialize(&db)?;
        ytm_auth::initialize(&db)?;
        #[cfg(not(target_os = "android"))]
        local_library::initialize(&db)?;
        settings::initialize(&db)?;
        sources::initialize(&db)?;
        let _ = db.execute_batch(
            "CREATE INDEX IF NOT EXISTS idx_history_played_at ON history(played_at DESC, id DESC);
             CREATE INDEX IF NOT EXISTS idx_history_video_id ON history(video_id);
             CREATE INDEX IF NOT EXISTS idx_playlist_entries_order ON playlist_entries(playlist_id, position, id);",
        );
        backup::maybe_auto_backup(&db, &dir);
        app.manage(settings::SettingsState(Mutex::new(settings::read_settings(&db)?)));
        #[cfg(not(target_os = "android"))]
        scrobbling::initialize(&db)?;
        let db = Arc::new(Mutex::new(db));
        #[cfg(target_os = "android")]
        {
            mobile::initialize(db.clone())?;
            ytm_auth::spawn_auto_sync_loop(app.handle().clone());
        }
        app.manage(Store(db));
        #[cfg(not(target_os = "android"))]
        { scrobbling::setup(app.handle())?; desktop::setup(app)?; settings::setup(app.handle())?; }
        Ok(())
    });
    #[cfg(not(target_os = "android"))]
    let builder = builder.invoke_handler(tauri::generate_handler![
        platform,
        quit_app,
        playlists,
        create_playlist,
        delete_playlist,
        rename_playlist,
        search,
        play,
        set_paused,
        playback_state,
        seek,
        set_volume,
        add_track,
        playlist_tracks,
        reorder_tracks,
        sort_playlist,
        deduplicate_playlist,
        remove_track,
        open_local,
        queue_entries,
        enqueue,
        enqueue_next,
        shuffle_queue,
        start_song_radio,
        replace_queue_from_playlist,
        play_playlist_shuffled,
        clear_upcoming_queue,
        save_queue_as_playlist,
        updater::check_app_update,
        updater::update_download_progress,
        updater::download_and_install_update,
        reorder_queue,
        remove_queue_entry,
        select_queue_entry,
        current_queue_entry,
        history::listening_history,
        history::listening_stats,
        home::music_home,
        discovery::get_discovery_profile,
        discovery::set_discovery_region,
        discovery::submit_track_feedback,
        discovery::reset_home_activity,
        discovery::discovery_feed,
        discovery::liked_tracks,
        play_liked_tracks,
        offline_tracks,
        save_offline_track,
        remove_offline_track,
        clear_all_offline_tracks,
        play_offline_tracks,
        play_tracks_now,
        channel::inspect_channel,
        channel::browse_channel_collection,
        channel::toggle_channel_subscribe,
        comments::get_track_comments,
        comments::get_comments_page,
        comments::get_comment_replies,
        comments::post_track_comment,
        comments::post_comment_reply,
        smart_mix::smart_mixes,
        lyrics_translate::translate_lyric_lines,
        fetch_artwork_data_url,
        share_file,
        sync::sync_start_host,
        sync::sync_stop_host,
        sync::sync_pull_from_host,
        sync::sync_export_json,
        sync::sync_import_json,
        community::community_playlists,
        community::community_playlist_tracks,
        community::save_community_playlist,
        playlist_import::import_external_playlist,
        lyrics::prepare_lyrics,
        lyrics::lyric_state,
        lyrics::select_lyric_provider,
        lyrics::search_lyrics_override,
        discord::discord_connect,
        discord::discord_clear,
        discord::discord_update,
        preferences::music_genres,
        preferences::music_preferences,
        preferences::save_music_preferences,
        playback_next,
        playback_previous,
        set_playback_options,
        set_video_mode,
        set_video_bounds,
        get_audio_effects,
        set_audio_effects,
        audio_visualizer_level,
        set_island_expanded,
        set_island_pinned,
        restore_from_island,
        dismiss_island,
        set_true_fullscreen,
        set_mini_player,
        set_mini_compact,
        settings::get_app_settings,
        settings::get_settings_status,
        settings::save_app_settings,
        scrobbling::lastfm_state,
        scrobbling::lastfm_configure,
        scrobbling::lastfm_begin_auth,
        scrobbling::lastfm_complete_auth,
        scrobbling::lastfm_disconnect,
        data_management::cache_metrics,
        data_management::clear_cache,
        data_management::export_playlists,
        data_management::import_playlists,
        data_management::delete_listening_history,
        updater::open_external_url,
        local_library::scan_local_library,
        local_library::pick_local_folder,
        local_library::remove_local_folder,
        play_local_file,
        play_local_queue,
        backup::list_auto_backups,
        backup::create_backup_now,
        backup::restore_auto_backup,
        blocked::list_blocked_items,
        blocked::block_item,
        blocked::unblock_item,
        suggestions::search_suggestions,
        ytm_auth::ytm_status,
        ytm_auth::ytm_open_login,
        ytm_auth::ytm_sign_in_cookie,
        ytm_auth::ytm_sync_library,
        ytm_auth::ytm_logout,
        sources::list_audio_sources,
        sources::add_addon_source,
        sources::toggle_audio_source,
        sources::remove_audio_source,
        sources::test_audio_source,
        sources::resolve_lossless_stream,
        sources::source_home_feed,
        sources::search_multi_source,
        sources::list_track_stream_options,
        play_direct_stream,
        switch_active_stream,
        canvas::get_animated_canvas,
        together::together_start_host,
        together::together_join_room,
        together::together_state,
        together::together_send_chat,
        together::together_stop,
        together::remote_start,
        together::remote_status,
        together::remote_stop
    ]);
    #[cfg(target_os = "android")]
    let builder = builder.invoke_handler(tauri::generate_handler![
        platform,
        quit_app,
        playlists,
        create_playlist,
        delete_playlist,
        rename_playlist,
        search,
        play,
        set_paused,
        playback_state,
        seek,
        set_volume,
        add_track,
        playlist_tracks,
        reorder_tracks,
        sort_playlist,
        deduplicate_playlist,
        remove_track,
        open_local,
        queue_entries,
        enqueue,
        enqueue_next,
        shuffle_queue,
        start_song_radio,
        replace_queue_from_playlist,
        play_playlist_shuffled,
        clear_upcoming_queue,
        save_queue_as_playlist,
        updater::check_app_update,
        updater::update_download_progress,
        updater::download_and_install_update,
        reorder_queue,
        remove_queue_entry,
        select_queue_entry,
        current_queue_entry,
        history::listening_history,
        history::listening_stats,
        home::music_home,
        discovery::get_discovery_profile,
        discovery::set_discovery_region,
        discovery::submit_track_feedback,
        discovery::reset_home_activity,
        discovery::discovery_feed,
        discovery::liked_tracks,
        play_liked_tracks,
        offline_tracks,
        save_offline_track,
        remove_offline_track,
        clear_all_offline_tracks,
        play_offline_tracks,
        play_tracks_now,
        channel::inspect_channel,
        channel::browse_channel_collection,
        channel::toggle_channel_subscribe,
        comments::get_track_comments,
        comments::get_comments_page,
        comments::get_comment_replies,
        comments::post_track_comment,
        comments::post_comment_reply,
        smart_mix::smart_mixes,
        lyrics_translate::translate_lyric_lines,
        fetch_artwork_data_url,
        share_file,
        sync::sync_start_host,
        sync::sync_stop_host,
        sync::sync_pull_from_host,
        sync::sync_export_json,
        sync::sync_import_json,
        community::community_playlists,
        community::community_playlist_tracks,
        community::save_community_playlist,
        playlist_import::import_external_playlist,
        lyrics::prepare_lyrics,
        lyrics::lyric_state,
        lyrics::select_lyric_provider,
        lyrics::search_lyrics_override,
        playback_next,
        playback_previous,
        set_playback_options,
        preferences::music_genres,
        preferences::music_preferences,
        preferences::save_music_preferences,
        settings::get_app_settings,
        settings::save_app_settings,
        set_mobile_audio_quality,
        open_external_url,
        backup::list_auto_backups,
        backup::create_backup_now,
        backup::restore_auto_backup,
        blocked::list_blocked_items,
        blocked::block_item,
        blocked::unblock_item,
        suggestions::search_suggestions,
        ytm_auth::ytm_status,
        ytm_auth::ytm_open_login,
        ytm_auth::ytm_sign_in_cookie,
        ytm_auth::ytm_sync_library,
        ytm_auth::ytm_logout,
        sources::list_audio_sources,
        sources::add_addon_source,
        sources::toggle_audio_source,
        sources::remove_audio_source,
        sources::test_audio_source,
        sources::resolve_lossless_stream,
        sources::source_home_feed,
        sources::search_multi_source,
        sources::list_track_stream_options,
        canvas::get_animated_canvas
    ]);
    builder
        .run(tauri::generate_context!())
        .expect("Sela gagal dijalankan");
}
