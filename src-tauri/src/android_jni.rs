//! Pure-Native Android JNI Bridge for Sela Jetpack Compose app (`app.sela.android.SelaCore`).
//! Reuses 100% of Sela's Rust backend (SQLite library, YT Music auth & personalized feed,
//! LyricsPlus, YouTube Comments, Artist Channels, Smart Mixes, Community, Wi-Fi Sync,
//! Auto-Backup, Settings, and In-App GitHub Updater) with zero WebView dependency.

use crate::{
    backup, blocked, canvas, channel, comments, community, discovery, history, home, library,
    lyrics, lyrics_translate, native_store, offline, playlist_import, preferences, queue,
    recommendations, settings, smart_mix, sources, suggestions, sync, updater, ytm_auth, Store,
};
use jni::{
    objects::{JClass, JString},
    sys::jstring,
    JNIEnv,
};
use rusqlite::{params, Connection};
use serde_json::{json, Value};
use std::path::PathBuf;
use std::sync::{Arc, Mutex, OnceLock};

struct CoreContext {
    store: Store,
    data_dir: PathBuf,
    cache_dir: PathBuf,
    app_version: String,
}

static CORE: OnceLock<CoreContext> = OnceLock::new();
static RUNTIME: OnceLock<tokio::runtime::Runtime> = OnceLock::new();

fn runtime() -> Result<&'static tokio::runtime::Runtime, String> {
    if let Some(rt) = RUNTIME.get() {
        return Ok(rt);
    }
    let rt = tokio::runtime::Builder::new_multi_thread()
        .worker_threads(4)
        .enable_all()
        .build()
        .map_err(|e| format!("Gagal memulai runtime async: {e}"))?;
    let _ = RUNTIME.set(rt);
    RUNTIME
        .get()
        .ok_or_else(|| "Runtime async tidak tersedia.".into())
}

fn core_ctx() -> Result<&'static CoreContext, String> {
    CORE.get()
        .ok_or_else(|| "SelaCore belum diinisialisasi.".into())
}

fn jni_reply(env: JNIEnv, result: Result<Value, String>) -> jstring {
    let payload = match result {
        Ok(value) => json!({ "ok": true, "value": value }),
        Err(error) => json!({ "ok": false, "error": error }),
    };
    match env.new_string(payload.to_string()) {
        Ok(s) => s.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

fn req_str<'a>(args: &'a Value, key: &str) -> Result<&'a str, String> {
    args.get(key)
        .and_then(Value::as_str)
        .ok_or_else(|| format!("Parameter '{key}' tidak ditemukan."))
}

fn opt_str(args: &Value, key: &str) -> Option<String> {
    args.get(key).and_then(Value::as_str).map(str::to_owned)
}

fn req_i64(args: &Value, key: &str) -> Result<i64, String> {
    args.get(key)
        .and_then(Value::as_i64)
        .ok_or_else(|| format!("Parameter angka '{key}' tidak valid."))
}

#[no_mangle]
pub extern "system" fn Java_app_sela_android_SelaCore_nativeInit(
    mut env: JNIEnv,
    _class: JClass,
    data_dir: JString,
    cache_dir: JString,
    app_version: JString,
) -> jstring {
    let result = (|| -> Result<Value, String> {
        let data_path: String = env.get_string(&data_dir).map_err(|e| e.to_string())?.into();
        let cache_path: String = env.get_string(&cache_dir).map_err(|e| e.to_string())?.into();
        let version: String = env
            .get_string(&app_version)
            .map_err(|e| e.to_string())?
            .into();

        if CORE.get().is_some() {
            return Ok(json!({ "initialized": true }));
        }

        let dir = PathBuf::from(&data_path);
        std::fs::create_dir_all(&dir).map_err(|e| e.to_string())?;
        let db = Connection::open(dir.join("sela.sqlite")).map_err(|e| e.to_string())?;
        db.execute_batch(
            "PRAGMA foreign_keys=ON;
             PRAGMA journal_mode=WAL;
             PRAGMA synchronous=NORMAL;
             PRAGMA temp_store=MEMORY;
             PRAGMA cache_size=-8000;
             CREATE TABLE IF NOT EXISTS playlists(id INTEGER PRIMARY KEY, name TEXT NOT NULL);",
        )
        .map_err(|e| e.to_string())?;

        library::initialize(&db).map_err(|e| e.to_string())?;
        queue::initialize(&db).map_err(|e| e.to_string())?;
        history::initialize(&db).map_err(|e| e.to_string())?;
        preferences::initialize(&db).map_err(|e| e.to_string())?;
        discovery::initialize(&db).map_err(|e| e.to_string())?;
        offline::initialize(&db).map_err(|e| e.to_string())?;
        blocked::initialize(&db).map_err(|e| e.to_string())?;
        ytm_auth::initialize(&db).map_err(|e| e.to_string())?;
        settings::initialize(&db).map_err(|e| e.to_string())?;
        sources::initialize(&db).map_err(|e| e.to_string())?;
        native_store::initialize(&db).map_err(|e| e.to_string())?;
        let _ = db.execute_batch(
            "CREATE INDEX IF NOT EXISTS idx_history_played_at ON history(played_at DESC, id DESC);
             CREATE INDEX IF NOT EXISTS idx_history_video_id ON history(video_id);
             CREATE INDEX IF NOT EXISTS idx_playlist_entries_order ON playlist_entries(playlist_id, position, id);",
        );
        backup::maybe_auto_backup(&db, &dir);

        let shared_db = Arc::new(Mutex::new(db));
        let _ = crate::mobile::initialize(shared_db.clone());
        let _ = runtime()?;

        let _ = CORE.set(CoreContext {
            store: Store(shared_db),
            data_dir: dir,
            cache_dir: PathBuf::from(&cache_path),
            app_version: version,
        });
        Ok(json!({ "initialized": true }))
    })();
    jni_reply(env, result)
}

#[no_mangle]
pub extern "system" fn Java_app_sela_android_SelaCore_nativeStore(
    mut env: JNIEnv,
    _class: JClass,
    input: JString,
) -> jstring {
    let result = (|| -> Result<Value, String> {
        let text: String = env.get_string(&input).map_err(|e| e.to_string())?.into();
        if text.len() > 64 * 1024 {
            return Err("Native store request too large".into());
        }
        let request = serde_json::from_str(&text).map_err(|e| e.to_string())?;
        let db = core_ctx()?.store.0.lock().map_err(|e| e.to_string())?;
        native_store::request(&db, request)
    })();
    jni_reply(env, result)
}

#[no_mangle]
pub extern "system" fn Java_app_sela_android_SelaCore_nativeRadio(
    mut env: JNIEnv,
    _class: JClass,
    video_id: JString,
) -> jstring {
    let result = (|| -> Result<Value, String> {
        let vid: String = env.get_string(&video_id).map_err(|e| e.to_string())?.into();
        if vid.len() != 11
            || !vid
                .bytes()
                .all(|b| b.is_ascii_alphanumeric() || b == b'_' || b == b'-')
        {
            return Err("Invalid video id".into());
        }
        let ctx = core_ctx()?;
        let (region, ytm_cookie) = {
            let db = ctx.store.0.lock().map_err(|e| e.to_string())?;
            let r = discovery::read_region_and_reset(&db)
                .map(|(reg, _)| reg)
                .unwrap_or_else(|_| discovery::DEFAULT_REGION.to_string());
            let c = ytm_auth::active_cookie(&db);
            (r, c)
        };
        let auth = ytm_cookie.as_deref().and_then(ytm_auth::sapisidhash_header);
        let candidates = runtime()?.block_on(recommendations::radio_with_auth(
            &vid,
            &region,
            ytm_cookie.as_deref(),
            auth.as_deref(),
        ))?;
        let filtered: Vec<library::Track> = {
            let db = ctx.store.0.lock().map_err(|e| e.to_string())?;
            blocked::filter_tracks(&db, candidates)
                .into_iter()
                .take(24)
                .collect()
        };
        serde_json::to_value(filtered).map_err(|e| e.to_string())
    })();
    jni_reply(env, result)
}

#[no_mangle]
pub extern "system" fn Java_app_sela_android_SelaCore_nativeInvoke(
    mut env: JNIEnv,
    _class: JClass,
    command: JString,
    args_json: JString,
) -> jstring {
    let result = (|| -> Result<Value, String> {
        let cmd: String = env.get_string(&command).map_err(|e| e.to_string())?.into();
        let raw_args: String = env
            .get_string(&args_json)
            .map_err(|e| e.to_string())?
            .into();
        let args: Value = if raw_args.trim().is_empty() {
            json!({})
        } else {
            serde_json::from_str(&raw_args).map_err(|e| format!("Argumen JSON tidak valid: {e}"))?
        };
        let ctx = core_ctx()?;
        let rt = runtime()?;
        rt.block_on(dispatch(ctx, &cmd, args))
    })();
    jni_reply(env, result)
}

async fn dispatch(ctx: &CoreContext, cmd: &str, args: Value) -> Result<Value, String> {
    let store = &ctx.store;
    match cmd {
        // --- Home & Discovery ---
        "music_home" => {
            let res = home::music_home_core(opt_str(&args, "region"), store).await?;
            serde_json::to_value(res).map_err(|e| e.to_string())
        }
        "discovery_feed" => {
            let rot = args
                .get("rotation")
                .and_then(Value::as_u64)
                .map(|n| n as usize);
            let res = discovery::discovery_feed_core(rot, store).await?;
            serde_json::to_value(res).map_err(|e| e.to_string())
        }
        "get_discovery_profile" => {
            let res = discovery::get_discovery_profile_core(store)?;
            serde_json::to_value(res).map_err(|e| e.to_string())
        }
        "set_discovery_region" => {
            let region = req_str(&args, "region")?.to_string();
            let res = discovery::set_discovery_region_core(region, store)?;
            serde_json::to_value(res).map_err(|e| e.to_string())
        }
        "submit_track_feedback" => {
            let track: library::Track = serde_json::from_value(
                args.get("track")
                    .cloned()
                    .ok_or("Parameter 'track' tidak ditemukan.")?,
            )
            .map_err(|e| e.to_string())?;
            let signal = req_i64(&args, "signal")? as i8;
            let res = discovery::submit_track_feedback_core(track, signal, store)?;
            serde_json::to_value(res).map_err(|e| e.to_string())
        }
        "reset_home_activity" => {
            let res = discovery::reset_home_activity_core(store)?;
            serde_json::to_value(res).map_err(|e| e.to_string())
        }
        "liked_tracks" => {
            let db = store.0.lock().map_err(|e| e.to_string())?;
            let res = discovery::read_liked_tracks(&db)?;
            serde_json::to_value(res).map_err(|e| e.to_string())
        }

        // --- Search Suggestions ---
        "search_suggestions" => {
            let q = req_str(&args, "query")?.to_string();
            let res = suggestions::search_suggestions(q).await?;
            serde_json::to_value(res).map_err(|e| e.to_string())
        }

        // --- Playlists ---
        "playlists" => {
            let db = store.0.lock().map_err(|e| e.to_string())?;
            let mut stmt = db
                .prepare(
                    "SELECT p.id, p.name,
                        (SELECT pe.video_id FROM playlist_entries pe WHERE pe.playlist_id = p.id ORDER BY pe.position ASC, pe.id ASC LIMIT 1) AS cover_video_id,
                        (SELECT COUNT(*) FROM playlist_entries pe WHERE pe.playlist_id = p.id) AS track_count
                     FROM playlists p
                     ORDER BY p.id DESC",
                )
                .map_err(|e| e.to_string())?;
            let list: Vec<Value> = stmt
                .query_map([], |r| {
                    Ok(json!({
                        "id": r.get::<_, i64>(0)?,
                        "name": r.get::<_, String>(1)?,
                        "cover_video_id": r.get::<_, Option<String>>(2)?,
                        "track_count": r.get::<_, i64>(3)?,
                    }))
                })
                .map_err(|e| e.to_string())?
                .collect::<Result<Vec<_>, _>>()
                .map_err(|e| e.to_string())?;
            Ok(Value::Array(list))
        }
        "create_playlist" => {
            let name = req_str(&args, "name")?.trim();
            if name.is_empty() || name.chars().count() > 120 {
                return Err("Nama playlist harus 1–120 karakter".into());
            }
            let db = store.0.lock().map_err(|e| e.to_string())?;
            db.execute("INSERT INTO playlists(name) VALUES (?1)", params![name])
                .map_err(|e| e.to_string())?;
            Ok(json!(db.last_insert_rowid()))
        }
        "delete_playlist" => {
            let id = req_i64(&args, "id")?;
            let db = store.0.lock().map_err(|e| e.to_string())?;
            db.execute("DELETE FROM playlists WHERE id=?1", [id])
                .map_err(|e| e.to_string())?;
            Ok(Value::Null)
        }
        "rename_playlist" => {
            let id = req_i64(&args, "id")?;
            let name = req_str(&args, "name")?.trim();
            if name.is_empty() || name.chars().count() > 120 {
                return Err("Nama playlist harus 1–120 karakter".into());
            }
            let db = store.0.lock().map_err(|e| e.to_string())?;
            db.execute("UPDATE playlists SET name=?1 WHERE id=?2", params![name, id])
                .map_err(|e| e.to_string())?;
            Ok(Value::Null)
        }
        "playlist_tracks" => {
            let id = req_i64(&args, "playlistId")?;
            let db = store.0.lock().map_err(|e| e.to_string())?;
            let entries = library::entries(&db, id)?;
            serde_json::to_value(entries).map_err(|e| e.to_string())
        }
        "add_track" => {
            let playlist_id = req_i64(&args, "playlistId")?;
            let track: library::Track = serde_json::from_value(
                args.get("track")
                    .cloned()
                    .ok_or("Parameter 'track' tidak ditemukan.")?,
            )
            .map_err(|e| e.to_string())?;
            let db = store.0.lock().map_err(|e| e.to_string())?;
            library::add(&db, playlist_id, track)?;
            Ok(Value::Null)
        }
        "remove_track" => {
            let entry_id = req_i64(&args, "entryId")?;
            let db = store.0.lock().map_err(|e| e.to_string())?;
            db.execute("DELETE FROM playlist_entries WHERE id=?1", [entry_id])
                .map_err(|e| e.to_string())?;
            Ok(Value::Null)
        }
        "sort_playlist" => {
            let playlist_id = req_i64(&args, "playlistId")?;
            let by = req_str(&args, "by")?;
            let mut db = store.0.lock().map_err(|e| e.to_string())?;
            let entries = library::sort(&mut db, playlist_id, by)?;
            serde_json::to_value(entries).map_err(|e| e.to_string())
        }
        "deduplicate_playlist" => {
            let playlist_id = req_i64(&args, "playlistId")?;
            let mut db = store.0.lock().map_err(|e| e.to_string())?;
            let count = library::deduplicate(&mut db, playlist_id)?;
            Ok(json!(count))
        }
        "import_external_playlist" => {
            let url = req_str(&args, "url")?.to_string();
            let res = playlist_import::import_external_playlist_core(
                url,
                opt_str(&args, "name"),
                store,
            )
            .await?;
            serde_json::to_value(res).map_err(|e| e.to_string())
        }

        // --- Queue ---
        "queue_entries" => {
            let db = store.0.lock().map_err(|e| e.to_string())?;
            let entries = queue::entries(&db)?;
            serde_json::to_value(entries).map_err(|e| e.to_string())
        }
        "enqueue" => {
            let track: library::Track = serde_json::from_value(
                args.get("track")
                    .cloned()
                    .ok_or("Parameter 'track' tidak ditemukan.")?,
            )
            .map_err(|e| e.to_string())?;
            let db = store.0.lock().map_err(|e| e.to_string())?;
            let id = queue::append(&db, track)?;
            Ok(json!(id))
        }
        "enqueue_next" => {
            let track: library::Track = serde_json::from_value(
                args.get("track")
                    .cloned()
                    .ok_or("Parameter 'track' tidak ditemukan.")?,
            )
            .map_err(|e| e.to_string())?;
            let mut db = store.0.lock().map_err(|e| e.to_string())?;
            let id = queue::insert_next(&mut db, track)?;
            Ok(json!(id))
        }
        "shuffle_queue" => {
            let mut db = store.0.lock().map_err(|e| e.to_string())?;
            queue::shuffle_upcoming(&mut db)?;
            let entries = queue::entries(&db)?;
            serde_json::to_value(entries).map_err(|e| e.to_string())
        }
        "clear_upcoming_queue" => {
            let mut db = store.0.lock().map_err(|e| e.to_string())?;
            let removed = queue::clear_upcoming(&mut db)?;
            Ok(json!(removed))
        }
        "remove_queue_entry" => {
            let id = req_i64(&args, "id")?;
            let db = store.0.lock().map_err(|e| e.to_string())?;
            db.execute("DELETE FROM queue_entries WHERE id=?1", [id])
                .map_err(|e| e.to_string())?;
            Ok(Value::Null)
        }
        "reorder_queue" => {
            let ids: Vec<i64> = serde_json::from_value(
                args.get("ids")
                    .cloned()
                    .ok_or("Parameter 'ids' tidak ditemukan.")?,
            )
            .map_err(|e| e.to_string())?;
            let mut db = store.0.lock().map_err(|e| e.to_string())?;
            queue::reorder(&mut db, ids)?;
            Ok(Value::Null)
        }
        "replace_queue_tracks" => {
            let mut tracks: Vec<library::Track> = serde_json::from_value(
                args.get("tracks")
                    .cloned()
                    .ok_or("Parameter 'tracks' tidak ditemukan.")?,
            )
            .map_err(|e| e.to_string())?;
            if args.get("shuffle").and_then(Value::as_bool) == Some(true) && tracks.len() > 1 {
                let mut seed = std::time::SystemTime::now()
                    .duration_since(std::time::UNIX_EPOCH)
                    .map(|d| d.as_nanos() as u64)
                    .unwrap_or(0x9e37_79b9_7f4a_7c15);
                for i in (1..tracks.len()).rev() {
                    seed ^= seed << 13;
                    seed ^= seed >> 7;
                    seed ^= seed << 17;
                    let j = (seed as usize) % (i + 1);
                    tracks.swap(i, j);
                }
            }
            let mut db = store.0.lock().map_err(|e| e.to_string())?;
            let entries = queue::replace_with_tracks(&mut db, &tracks)?;
            serde_json::to_value(entries).map_err(|e| e.to_string())
        }
        "start_song_radio" => {
            let seed: library::Track = serde_json::from_value(
                args.get("track")
                    .cloned()
                    .ok_or("Parameter 'track' tidak ditemukan.")?,
            )
            .map_err(|e| e.to_string())?;
            let (region, ytm_cookie) = {
                let db = store.0.lock().map_err(|e| e.to_string())?;
                let r = discovery::read_region_and_reset(&db)
                    .map(|(reg, _)| reg)
                    .unwrap_or_else(|_| discovery::DEFAULT_REGION.to_string());
                let c = ytm_auth::active_cookie(&db);
                (r, c)
            };
            let auth = ytm_cookie.as_deref().and_then(ytm_auth::sapisidhash_header);
            let candidates = recommendations::radio_with_auth(
                &seed.id,
                &region,
                ytm_cookie.as_deref(),
                auth.as_deref(),
            )
            .await
            .unwrap_or_default();
            let mut db = store.0.lock().map_err(|e| e.to_string())?;
            let mut list = vec![seed.clone()];
            for t in blocked::filter_tracks(&db, candidates) {
                if t.id != seed.id && !list.iter().any(|x| x.id == t.id) {
                    list.push(t);
                }
                if list.len() >= 25 {
                    break;
                }
            }
            let entries = queue::replace_with_tracks(&mut db, &list)?;
            serde_json::to_value(entries).map_err(|e| e.to_string())
        }
        "save_queue_as_playlist" => {
            let name = req_str(&args, "name")?.trim();
            if name.is_empty() || name.chars().count() > 120 {
                return Err("Nama playlist harus 1–120 karakter".into());
            }
            let mut db = store.0.lock().map_err(|e| e.to_string())?;
            let entries = queue::entries(&db)?;
            if entries.is_empty() {
                return Err("Antrean masih kosong.".into());
            }
            let tx = db.transaction().map_err(|e| e.to_string())?;
            tx.execute("INSERT INTO playlists(name) VALUES(?1)", params![name])
                .map_err(|e| e.to_string())?;
            let pl_id = tx.last_insert_rowid();
            for (idx, e) in entries.into_iter().enumerate() {
                tx.execute(
                    "INSERT INTO playlist_entries(playlist_id, video_id, title, channel, position) VALUES(?1, ?2, ?3, ?4, ?5)",
                    params![pl_id, e.track.id, e.track.title, e.track.channel, idx as i64],
                )
                .map_err(|e| e.to_string())?;
            }
            tx.commit().map_err(|e| e.to_string())?;
            Ok(json!(pl_id))
        }
        "set_playback_options" => {
            let repeat = req_str(&args, "repeat")?;
            let autoplay = args
                .get("autoplay")
                .and_then(Value::as_bool)
                .unwrap_or(true);
            let db = store.0.lock().map_err(|e| e.to_string())?;
            native_store::request(
                &db,
                json!({ "action": "options", "repeat": repeat, "autoplay": autoplay }),
            )
        }

        // --- Offline Library ---
        "offline_tracks" => {
            let db = store.0.lock().map_err(|e| e.to_string())?;
            let lib = offline::list(&db)?;
            serde_json::to_value(lib).map_err(|e| e.to_string())
        }
        "record_offline_track" => {
            let track: library::Track = serde_json::from_value(
                args.get("track")
                    .cloned()
                    .ok_or("Parameter 'track' tidak ditemukan.")?,
            )
            .map_err(|e| e.to_string())?;
            let path_str = req_str(&args, "path")?;
            let size_bytes = args.get("sizeBytes").and_then(Value::as_u64).unwrap_or(0);
            let db = store.0.lock().map_err(|e| e.to_string())?;
            let item = offline::record(&db, &track, std::path::Path::new(path_str), size_bytes)?;
            serde_json::to_value(item).map_err(|e| e.to_string())
        }
        "remove_offline_track" => {
            let id = req_str(&args, "id")?;
            let db = store.0.lock().map_err(|e| e.to_string())?;
            offline::remove(&db, id)?;
            Ok(Value::Null)
        }
        "clear_all_offline_tracks" => {
            let db = store.0.lock().map_err(|e| e.to_string())?;
            let n = offline::clear_all(&db)?;
            Ok(json!(n))
        }

        // --- History, Replay & Smart Mixes ---
        "listening_history" => {
            let res = history::listening_history_core(store)?;
            serde_json::to_value(res).map_err(|e| e.to_string())
        }
        "listening_stats" => {
            let range = args.get("range").and_then(Value::as_str).unwrap_or("all");
            let now = std::time::SystemTime::now()
                .duration_since(std::time::UNIX_EPOCH)
                .map(|d| d.as_secs() as i64)
                .unwrap_or(0);
            let db = store.0.lock().map_err(|e| e.to_string())?;
            let stats = history::compute_stats(&db, range, now)?;
            serde_json::to_value(stats).map_err(|e| e.to_string())
        }
        "delete_listening_history" => {
            let db = store.0.lock().map_err(|e| e.to_string())?;
            db.execute("DELETE FROM history", [])
                .map_err(|e| e.to_string())?;
            Ok(Value::Null)
        }
        "smart_mixes" => {
            let db = store.0.lock().map_err(|e| e.to_string())?;
            let mixes = smart_mix::build_smart_mixes(&db);
            serde_json::to_value(mixes).map_err(|e| e.to_string())
        }

        // --- Community ---
        "community_playlists" => {
            let q = args
                .get("query")
                .and_then(Value::as_str)
                .unwrap_or("")
                .to_string();
            let res = community::community_playlists(q).await?;
            serde_json::to_value(res).map_err(|e| e.to_string())
        }
        "community_playlist_tracks" => {
            let id = req_str(&args, "id")?.to_string();
            let res = community::community_playlist_tracks(id).await?;
            serde_json::to_value(res).map_err(|e| e.to_string())
        }
        "save_community_playlist" => {
            let id = req_str(&args, "id")?.to_string();
            let name = req_str(&args, "name")?.to_string();
            let pl_id = community::save_community_playlist_core(id, name, store).await?;
            Ok(json!(pl_id))
        }

        // --- Artist / Channel ---
        "inspect_channel" => {
            let name = req_str(&args, "channelName")?.to_string();
            let res = channel::inspect_channel_core(
                name,
                opt_str(&args, "videoId"),
                opt_str(&args, "channelId"),
                store,
            )
            .await?;
            serde_json::to_value(res).map_err(|e| e.to_string())
        }
        "browse_channel_collection" => {
            let bid = req_str(&args, "browseId")?.to_string();
            let res = channel::browse_channel_collection_core(bid, store).await?;
            serde_json::to_value(res).map_err(|e| e.to_string())
        }
        "toggle_channel_subscribe" => {
            let cid = req_str(&args, "channelId")?.to_string();
            let sub = args
                .get("subscribe")
                .and_then(Value::as_bool)
                .unwrap_or(true);
            let res = channel::toggle_channel_subscribe_core(cid, sub, store).await?;
            Ok(json!(res))
        }

        // --- Comments ---
        "get_track_comments" => {
            let vid = req_str(&args, "videoId")?.to_string();
            let res =
                comments::get_track_comments_core(vid, opt_str(&args, "lang"), store).await?;
            serde_json::to_value(res).map_err(|e| e.to_string())
        }
        "get_comments_page" => {
            let token = req_str(&args, "token")?.to_string();
            let res = comments::get_comments_page_core(
                token,
                opt_str(&args, "endpoint"),
                opt_str(&args, "lang"),
                store,
            )
            .await?;
            serde_json::to_value(res).map_err(|e| e.to_string())
        }
        "get_comment_replies" => {
            let token = req_str(&args, "token")?.to_string();
            let res = comments::get_comment_replies_core(
                token,
                opt_str(&args, "endpoint"),
                opt_str(&args, "lang"),
                store,
            )
            .await?;
            serde_json::to_value(res).map_err(|e| e.to_string())
        }
        "post_track_comment" => {
            let text = req_str(&args, "text")?.to_string();
            let params_str = req_str(&args, "params")?.to_string();
            let res = comments::post_track_comment_core(
                text,
                params_str,
                opt_str(&args, "endpoint"),
                opt_str(&args, "lang"),
                store,
            )
            .await?;
            serde_json::to_value(res).map_err(|e| e.to_string())
        }
        "post_comment_reply" => {
            let text = req_str(&args, "text")?.to_string();
            let params_str = req_str(&args, "params")?.to_string();
            let res = comments::post_comment_reply_core(
                text,
                params_str,
                opt_str(&args, "endpoint"),
                opt_str(&args, "lang"),
                store,
            )
            .await?;
            serde_json::to_value(res).map_err(|e| e.to_string())
        }

        // --- Lyrics & Translation ---
        "prepare_lyrics" => {
            let id = req_str(&args, "trackId")?.to_string();
            let title = req_str(&args, "title")?.to_string();
            let artist = args
                .get("artist")
                .and_then(Value::as_str)
                .unwrap_or("")
                .to_string();
            lyrics::prepare_lyrics(id, title, artist);
            Ok(Value::Null)
        }
        "lyric_state" => {
            let id = req_str(&args, "trackId")?.to_string();
            let dur = args.get("duration").and_then(Value::as_f64);
            let state = lyrics::lyric_state(id, dur);
            serde_json::to_value(state).map_err(|e| e.to_string())
        }
        "select_lyric_provider" => {
            let id = req_str(&args, "trackId")?.to_string();
            let provider = req_str(&args, "provider")?.to_string();
            let retry = args.get("retry").and_then(Value::as_bool);
            lyrics::select_lyric_provider(id, provider, retry)?;
            Ok(Value::Null)
        }
        "search_lyrics_override" => {
            let id = req_str(&args, "trackId")?.to_string();
            let title = req_str(&args, "title")?.to_string();
            let artist = args
                .get("artist")
                .and_then(Value::as_str)
                .unwrap_or("")
                .to_string();
            lyrics::search_lyrics_override(id, title, artist)?;
            Ok(Value::Null)
        }
        "translate_lyric_lines" => {
            let track_id = args
                .get("trackId")
                .and_then(Value::as_str)
                .unwrap_or("track")
                .to_string();
            let lines: Vec<String> = serde_json::from_value(
                args.get("lines")
                    .cloned()
                    .ok_or("Parameter 'lines' tidak ditemukan.")?,
            )
            .map_err(|e| e.to_string())?;
            let target = args
                .get("targetLang")
                .and_then(Value::as_str)
                .unwrap_or("id")
                .to_string();
            let res = lyrics_translate::translate_lyric_lines(track_id, lines, target).await?;
            serde_json::to_value(res).map_err(|e| e.to_string())
        }

        // --- YouTube Music Auth ---
        "ytm_status" => {
            let st = ytm_auth::ytm_status_core(store)?;
            serde_json::to_value(st).map_err(|e| e.to_string())
        }
        "ytm_sign_in_cookie" => {
            let raw = req_str(&args, "rawCookie")?.to_string();
            let st = ytm_auth::ytm_sign_in_cookie_core(raw, store).await?;
            serde_json::to_value(st).map_err(|e| e.to_string())
        }
        "ytm_sync_library" => {
            let summary = ytm_auth::sync_library_inner(store).await?;
            serde_json::to_value(summary).map_err(|e| e.to_string())
        }
        "ytm_logout" => {
            ytm_auth::ytm_logout_db(store)?;
            Ok(Value::Null)
        }

        // --- Settings & Preferences ---
        "get_app_settings" => {
            let db = store.0.lock().map_err(|e| e.to_string())?;
            let st = settings::read_settings(&db)?;
            serde_json::to_value(st).map_err(|e| e.to_string())
        }
        "save_app_settings" => {
            let next: settings::AppSettings = serde_json::from_value(
                args.get("settings")
                    .cloned()
                    .ok_or("Parameter 'settings' tidak ditemukan.")?,
            )
            .map_err(|e| e.to_string())?;
            let mut db = store.0.lock().map_err(|e| e.to_string())?;
            settings::persist(&mut db, &next)?;
            serde_json::to_value(next).map_err(|e| e.to_string())
        }
        "music_genres" => serde_json::to_value(preferences::music_genres()).map_err(|e| e.to_string()),
        "music_preferences" => {
            let sel = preferences::music_preferences_core(store)?;
            serde_json::to_value(sel).map_err(|e| e.to_string())
        }
        "save_music_preferences" => {
            let genres: Vec<String> = serde_json::from_value(
                args.get("genres")
                    .cloned()
                    .ok_or("Parameter 'genres' tidak ditemukan.")?,
            )
            .map_err(|e| e.to_string())?;
            let saved = preferences::save_music_preferences_core(genres, store)?;
            serde_json::to_value(saved).map_err(|e| e.to_string())
        }

        // --- Blocked Items ---
        "list_blocked_items" => {
            let db = store.0.lock().map_err(|e| e.to_string())?;
            let items = blocked::list(&db)?;
            serde_json::to_value(items).map_err(|e| e.to_string())
        }
        "block_item" => {
            let kind = req_str(&args, "kind")?;
            let key = req_str(&args, "key")?;
            let label = req_str(&args, "label")?;
            let db = store.0.lock().map_err(|e| e.to_string())?;
            let item = blocked::add(&db, kind, key, label)?;
            serde_json::to_value(item).map_err(|e| e.to_string())
        }
        "unblock_item" => {
            let kind = req_str(&args, "kind")?;
            let key = req_str(&args, "key")?;
            let db = store.0.lock().map_err(|e| e.to_string())?;
            blocked::remove(&db, kind, key)?;
            Ok(Value::Null)
        }

        // --- Backups & Sync ---
        "list_auto_backups" => {
            let list = backup::list_snapshots(&ctx.data_dir)?;
            serde_json::to_value(list).map_err(|e| e.to_string())
        }
        "create_backup_now" => {
            let db = store.0.lock().map_err(|e| e.to_string())?;
            let entry = backup::create_snapshot(&db, &ctx.data_dir)?;
            serde_json::to_value(entry).map_err(|e| e.to_string())
        }
        "restore_auto_backup" => {
            let filename = req_str(&args, "filename")?.to_string();
            let summary = backup::restore_auto_backup_core(filename, &ctx.data_dir, store)?;
            serde_json::to_value(summary).map_err(|e| e.to_string())
        }
        "sync_start_host" => {
            let info = sync::sync_start_host_core(store)?;
            serde_json::to_value(info).map_err(|e| e.to_string())
        }
        "sync_stop_host" => {
            sync::sync_stop_host()?;
            Ok(Value::Null)
        }
        "sync_pull_from_host" => {
            let address = req_str(&args, "address")?.to_string();
            let pin = args
                .get("pin")
                .and_then(Value::as_str)
                .unwrap_or("")
                .to_string();
            let summary = sync::sync_pull_from_host_core(address, pin, store).await?;
            serde_json::to_value(summary).map_err(|e| e.to_string())
        }
        "sync_export_json" => {
            let db = store.0.lock().map_err(|e| e.to_string())?;
            let payload = sync::build_payload(&db)?;
            let text = serde_json::to_string_pretty(&payload).map_err(|e| e.to_string())?;
            Ok(json!(text))
        }
        "sync_import_json" => {
            let raw = req_str(&args, "jsonText")?;
            if raw.len() > 8 * 1024 * 1024 {
                return Err("Berkas sinkronisasi terlalu besar.".into());
            }
            let payload: sync::SyncPayload =
                serde_json::from_str(raw).map_err(|_| "Format data sinkronisasi tidak valid.")?;
            let mut db = store.0.lock().map_err(|e| e.to_string())?;
            let summary = sync::merge_payload(&mut db, payload)?;
            serde_json::to_value(summary).map_err(|e| e.to_string())
        }

        // --- Multi-Source Lossless & Animated Canvas ---
        "list_audio_sources" => {
            let db = store.0.lock().map_err(|e| e.to_string())?;
            let list = sources::list_sources(&db)?;
            serde_json::to_value(list).map_err(|e| e.to_string())
        }
        "add_addon_source" => {
            let label = args.get("label").and_then(Value::as_str).unwrap_or("");
            let base_url = req_str(&args, "baseUrl")?;
            let picked = opt_str(&args, "pickedQuality");
            let kind = args.get("kind").and_then(Value::as_str);
            let username = args.get("username").and_then(Value::as_str);
            let secret = args.get("secret").and_then(Value::as_str);
            let db = store.0.lock().map_err(|e| e.to_string())?;
            let item = sources::add_server_source_db(
                &db,
                label,
                base_url,
                picked,
                kind,
                username,
                secret,
            )?;
            serde_json::to_value(item).map_err(|e| e.to_string())
        }
        "toggle_audio_source" => {
            let id = req_str(&args, "id")?;
            let enabled = args.get("enabled").and_then(Value::as_bool).unwrap_or(true);
            let db = store.0.lock().map_err(|e| e.to_string())?;
            let list = sources::toggle_source_db(&db, id, enabled)?;
            serde_json::to_value(list).map_err(|e| e.to_string())
        }
        "remove_audio_source" => {
            let id = req_str(&args, "id")?;
            let db = store.0.lock().map_err(|e| e.to_string())?;
            let list = sources::remove_source_db(&db, id)?;
            serde_json::to_value(list).map_err(|e| e.to_string())
        }
        "test_audio_source" => {
            let base_url = req_str(&args, "baseUrl")?.to_string();
            let kind = args.get("kind").and_then(Value::as_str).map(str::to_string);
            let username = args.get("username").and_then(Value::as_str).map(str::to_string);
            let secret = args.get("secret").and_then(Value::as_str).map(str::to_string);
            let res = sources::test_source_health(
                &base_url,
                kind.as_deref(),
                username.as_deref(),
                secret.as_deref(),
            )
            .await?;
            serde_json::to_value(res).map_err(|e| e.to_string())
        }
        "resolve_lossless_stream" => {
            let title = req_str(&args, "title")?.to_string();
            let artist = args.get("artist").and_then(Value::as_str).unwrap_or("").to_string();
            let dur = args.get("durationSec").and_then(Value::as_u64).map(|n| n as u32);
            let tier = args.get("qualityTier").and_then(Value::as_str).unwrap_or("lossless").to_string();
            let res = sources::resolve_best_upgrade_core(title, artist, dur, tier, store).await?;
            serde_json::to_value(res).map_err(|e| e.to_string())
        }
        "source_home_feed" => {
            let filter = args.get("sourceFilter").and_then(Value::as_str).unwrap_or("jiosaavn").to_string();
            let res = sources::source_home_feed_core(&filter, store).await?;
            serde_json::to_value(res).map_err(|e| e.to_string())
        }
        "search_multi_source" => {
            let query = req_str(&args, "query")?.to_string();
            let filter = args.get("sourceFilter").and_then(Value::as_str).unwrap_or("all").to_string();
            let res = sources::search_multi_source_core(&query, &filter, store).await?;
            serde_json::to_value(res).map_err(|e| e.to_string())
        }
        "list_track_stream_options" => {
            let title = req_str(&args, "title")?.to_string();
            let artist = args.get("artist").and_then(Value::as_str).unwrap_or("").to_string();
            let dur = args.get("durationSec").and_then(Value::as_u64).map(|n| n as u32);
            let vid = opt_str(&args, "videoId");
            let res = sources::list_track_stream_options_core(&title, &artist, dur, vid.as_deref(), store).await?;
            serde_json::to_value(res).map_err(|e| e.to_string())
        }
        "resolve_external_track" => {
            let id = req_str(&args, "id")?.to_string();
            let res = if id.starts_with("saavn:") {
                sources::resolve_saavn_by_id(&id).await
            } else if id.starts_with("addon:") {
                sources::resolve_addon_by_id(store, &id).await
            } else {
                None
            };
            serde_json::to_value(res).map_err(|e| e.to_string())
        }
        "get_animated_canvas" => {
            let title = req_str(&args, "title")?.to_string();
            let artist = args.get("artist").and_then(Value::as_str).unwrap_or("").to_string();
            let sf = opt_str(&args, "storefront");
            let res = canvas::get_animated_canvas_core(title, artist, sf).await;
            serde_json::to_value(res).map_err(|e| e.to_string())
        }

        // --- In-App Updater ---
        "check_app_update" => {
            let res = updater::check_app_update_core(ctx.app_version.clone(), true).await?;
            serde_json::to_value(res).map_err(|e| e.to_string())
        }
        "update_download_progress" => {
            let p = updater::update_download_progress();
            serde_json::to_value(p).map_err(|e| e.to_string())
        }
        "download_update_apk" => {
            let url = req_str(&args, "downloadUrl")?.to_string();
            let ver = req_str(&args, "version")?.to_string();
            let path = updater::download_apk_to_dir(url, ver, ctx.cache_dir.join("updates")).await?;
            Ok(json!(path))
        }

        _ => Err(format!("Perintah tidak dikenal: {cmd}")),
    }
}
