use crate::{library::Track, Store};
use rusqlite::{params, Connection};
use serde::Serialize;
use serde_json::{json, Value};
use std::{collections::HashSet, sync::Arc};
use tokio::sync::Semaphore;
use url::Url;

#[derive(Serialize, Debug, Clone)]
pub struct ImportResult {
    pub id: i64,
    pub name: String,
    pub imported: usize,
    pub skipped: usize,
    pub source: String,
}

#[derive(Debug, PartialEq, Eq)]
enum ExternalSource {
    YoutubeMusic(String),
    Spotify(String),
}

fn valid_ytm_list_id(id: &str) -> bool {
    (10..=128).contains(&id.len())
        && id
            .bytes()
            .all(|b| b.is_ascii_alphanumeric() || b == b'_' || b == b'-')
}

fn valid_spotify_id(id: &str) -> bool {
    (16..=32).contains(&id.len()) && id.bytes().all(|b| b.is_ascii_alphanumeric())
}

fn parse_external_url(raw: &str) -> Result<ExternalSource, String> {
    let input = raw.trim();
    if input.is_empty() || input.len() > 2048 || input.chars().any(char::is_control) {
        return Err("Masukkan tautan playlist Spotify atau YouTube Music yang valid.".into());
    }
    if let Some(rest) = input.strip_prefix("spotify:playlist:") {
        let id = rest.split(':').next().unwrap_or("");
        if valid_spotify_id(id) {
            return Ok(ExternalSource::Spotify(id.into()));
        }
        return Err("ID playlist Spotify tidak valid.".into());
    }
    let parsed = Url::parse(input)
        .map_err(|_| "Tautan tidak valid. Tempel tautan lengkap https://...".to_string())?;
    if parsed.scheme() != "https" {
        return Err("Tautan playlist harus menggunakan HTTPS.".into());
    }
    let host = parsed.host_str().unwrap_or("").to_ascii_lowercase();
    if host == "open.spotify.com" || host == "play.spotify.com" {
        let segments: Vec<&str> = parsed
            .path_segments()
            .map(|s| s.filter(|p| !p.is_empty()).collect())
            .unwrap_or_default();
        if let Some(pos) = segments.iter().position(|&seg| seg == "playlist") {
            if let Some(&id) = segments.get(pos + 1) {
                if valid_spotify_id(id) {
                    return Ok(ExternalSource::Spotify(id.into()));
                }
            }
        }
        return Err(
            "Tautan Spotify harus mengarah ke playlist publik (open.spotify.com/playlist/...)."
                .into(),
        );
    }
    if matches!(
        host.as_str(),
        "music.youtube.com" | "www.youtube.com" | "youtube.com" | "m.youtube.com" | "youtu.be"
    ) {
        if let Some((_, list)) = parsed.query_pairs().find(|(k, _)| k == "list") {
            let id = list.strip_prefix("VL").unwrap_or(&list);
            if valid_ytm_list_id(id) {
                return Ok(ExternalSource::YoutubeMusic(id.into()));
            }
        }
        return Err(
            "Tautan YouTube / YouTube Music harus memuat parameter playlist (?list=...).".into(),
        );
    }
    Err("Hanya tautan playlist publik Spotify dan YouTube Music yang didukung.".into())
}

fn sanitize_name(custom: Option<&str>, fallback: &str) -> Result<String, String> {
    let raw = custom
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .unwrap_or_else(|| fallback.trim());
    let cleaned: String = raw
        .chars()
        .filter(|c| !c.is_control())
        .take(120)
        .collect::<String>()
        .trim()
        .to_string();
    if cleaned.is_empty() {
        Ok("Imported Playlist".into())
    } else {
        Ok(cleaned)
    }
}

fn http_client() -> Result<reqwest::Client, String> {
    reqwest::Client::builder()
        .timeout(std::time::Duration::from_secs(20))
        .user_agent("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36")
        .build()
        .map_err(|e| e.to_string())
}

async fn ytm_request(
    client: &reqwest::Client,
    endpoint: &str,
    mut body: Value,
) -> Result<Value, String> {
    body["context"] = json!({
        "client": {
            "clientName": "WEB_REMIX",
            "clientVersion": "1.20261012.01.00",
            "hl": "en",
            "gl": "ID"
        }
    });
    let value: Value = client
        .post(format!(
            "https://music.youtube.com/youtubei/v1/{endpoint}?prettyPrint=false"
        ))
        .json(&body)
        .send()
        .await
        .map_err(|e| format!("Gagal menghubungi YouTube Music: {e}"))?
        .error_for_status()
        .map_err(|e| format!("YouTube Music menolak permintaan: {e}"))?
        .json()
        .await
        .map_err(|e| format!("Respons YouTube Music tidak valid: {e}"))?;
    if value.get("error").is_some() {
        return Err("Playlist tidak dapat dibaca; mungkin privat atau tidak tersedia.".into());
    }
    Ok(value)
}

fn ytm_column(row: &Value, index: usize) -> Option<String> {
    let runs = row
        .get("flexColumns")?
        .get(index)?
        .pointer("/musicResponsiveListItemFlexColumnRenderer/text/runs")?
        .as_array()?;
    let joined: String = runs
        .iter()
        .filter_map(|r| r.get("text").and_then(Value::as_str))
        .collect();
    let trimmed = joined.trim();
    if trimmed.is_empty() {
        None
    } else {
        Some(trimmed.to_string())
    }
}

fn ytm_header_title(value: &Value) -> Option<String> {
    let candidates = [
        "/header/musicDetailHeaderRenderer/title/runs/0/text",
        "/header/musicResponsiveHeaderRenderer/title/runs/0/text",
        "/header/musicEditablePlaylistDetailHeaderRenderer/header/musicDetailHeaderRenderer/title/runs/0/text",
        "/header/musicEditablePlaylistDetailHeaderRenderer/header/musicResponsiveHeaderRenderer/title/runs/0/text",
        "/contents/twoColumnBrowseResultsRenderer/tabs/0/tabRenderer/content/sectionListRenderer/contents/0/musicResponsiveHeaderRenderer/title/runs/0/text",
        "/contents/twoColumnBrowseResultsRenderer/tabs/0/tabRenderer/content/sectionListRenderer/contents/0/musicEditablePlaylistDetailHeaderRenderer/header/musicResponsiveHeaderRenderer/title/runs/0/text",
    ];
    for pointer in candidates {
        if let Some(title) = value.pointer(pointer).and_then(Value::as_str) {
            let trimmed = title.trim();
            if !trimmed.is_empty() {
                return Some(trimmed.to_string());
            }
        }
    }
    None
}

fn parse_ytm_track_row(row: &Value) -> Option<Track> {
    if row.get("musicItemRendererDisplayPolicy").and_then(Value::as_str)
        == Some("MUSIC_ITEM_RENDERER_DISPLAY_POLICY_GREY_OUT")
    {
        return None;
    }
    let id = row
        .pointer("/playlistItemData/videoId")
        .or_else(|| {
            row.pointer(
                "/overlay/musicItemThumbnailOverlayRenderer/content/musicPlayButtonRenderer/playNavigationEndpoint/watchEndpoint/videoId",
            )
        })
        .and_then(Value::as_str)?;
    if id.len() != 11
        || !id
            .bytes()
            .all(|b| b.is_ascii_alphanumeric() || b == b'_' || b == b'-')
    {
        return None;
    }
    let title = ytm_column(row, 0)?;
    if title.len() > 4096 {
        return None;
    }
    let channel = ytm_column(row, 1).filter(|s| s.len() <= 4096);
    Some(Track {
        id: id.into(),
        title,
        channel,
    })
}

fn ytm_track_page(value: &Value, continuation: bool) -> Result<(Vec<Track>, usize, Option<String>), String> {
    let shelf = if continuation {
        value
            .pointer("/continuationContents/musicPlaylistShelfContinuation")
            .or_else(|| value.pointer("/continuationContents/musicShelfContinuation"))
    } else {
        let sections = value
            .pointer("/contents/twoColumnBrowseResultsRenderer/secondaryContents/sectionListRenderer/contents")
            .or_else(|| {
                value.pointer("/contents/singleColumnBrowseResultsRenderer/tabs/0/tabRenderer/content/sectionListRenderer/contents")
            })
            .and_then(Value::as_array);
        sections.and_then(|sections| {
            sections.iter().find_map(|section| {
                section
                    .get("musicPlaylistShelfRenderer")
                    .or_else(|| section.get("musicShelfRenderer"))
            })
        })
    };
    let items = shelf
        .and_then(|s| s.get("contents"))
        .and_then(Value::as_array)
        .or_else(|| {
            if continuation {
                value
                    .get("onResponseReceivedActions")
                    .and_then(Value::as_array)
                    .and_then(|actions| {
                        actions.iter().find_map(|a| {
                            a.pointer("/appendContinuationItemsAction/continuationItems")
                                .and_then(Value::as_array)
                        })
                    })
            } else {
                None
            }
        })
        .ok_or("Playlist YouTube Music tidak dapat dibaca (mungkin privat atau kosong).")?;

    let mut token = shelf
        .and_then(|s| s.pointer("/continuations/0/nextContinuationData/continuation"))
        .and_then(Value::as_str)
        .map(str::to_owned);
    let mut tracks = Vec::new();
    let mut skipped = 0usize;
    for item in items {
        if let Some(next) = item.get("continuationItemRenderer") {
            if let Some(t) = next
                .pointer("/continuationEndpoint/continuationCommand/token")
                .and_then(Value::as_str)
                .filter(|s| !s.is_empty())
            {
                token = Some(t.to_owned());
            }
            continue;
        }
        if let Some(row) = item.get("musicResponsiveListItemRenderer") {
            if let Some(track) = parse_ytm_track_row(row) {
                tracks.push(track);
            } else {
                skipped += 1;
            }
        }
    }
    Ok((tracks, skipped, token))
}

async fn fetch_ytm_playlist(
    client: &reqwest::Client,
    id: &str,
) -> Result<(String, Vec<Track>, usize), String> {
    let first = ytm_request(client, "browse", json!({ "browseId": format!("VL{id}") })).await?;
    let title = ytm_header_title(&first).unwrap_or_else(|| "YouTube Music Playlist".into());
    let (mut tracks, mut skipped, mut token) = ytm_track_page(&first, false)?;
    let mut seen = HashSet::new();
    while let Some(next) = token {
        if seen.len() >= 20 || tracks.len() >= 500 || !seen.insert(next.clone()) {
            break;
        }
        let page = ytm_request(client, "browse", json!({ "continuation": next })).await?;
        let (more, more_skipped, next_token) = ytm_track_page(&page, true)?;
        tracks.extend(more);
        skipped += more_skipped;
        token = next_token;
    }
    if tracks.is_empty() {
        return Err("Playlist YouTube Music ini tidak memiliki lagu yang bisa diputar.".into());
    }
    Ok((title, tracks, skipped))
}

fn extract_spotify_embed_data(html: &str) -> Result<(String, Vec<(String, String)>), String> {
    let marker = "id=\"__NEXT_DATA__\"";
    let start_tag = html
        .find(marker)
        .ok_or("Playlist Spotify tidak dapat dibaca. Pastikan playlist bersifat publik.")?;
    let after_marker = &html[start_tag + marker.len()..];
    let json_start = after_marker
        .find('>')
        .ok_or("Format data playlist Spotify tidak dikenali.")?
        + 1;
    let rest = &after_marker[json_start..];
    let json_end = rest
        .find("</script>")
        .ok_or("Format data playlist Spotify terpotong.")?;
    let payload: Value = serde_json::from_str(rest[..json_end].trim())
        .map_err(|_| "Data playlist Spotify tidak valid.")?;
    let entity = payload
        .pointer("/props/pageProps/state/data/entity")
        .ok_or("Playlist Spotify privat atau tidak ditemukan.")?;
    let name = entity
        .get("name")
        .or_else(|| entity.get("title"))
        .and_then(Value::as_str)
        .unwrap_or("Spotify Playlist")
        .trim()
        .to_string();
    let list = entity
        .get("trackList")
        .and_then(Value::as_array)
        .ok_or("Daftar lagu Spotify tidak ditemukan atau playlist kosong.")?;
    let mut tracks = Vec::new();
    for item in list {
        let title = item
            .get("title")
            .and_then(Value::as_str)
            .unwrap_or("")
            .replace('\u{00a0}', " ")
            .trim()
            .to_string();
        if title.is_empty() {
            continue;
        }
        let artist = item
            .get("subtitle")
            .and_then(Value::as_str)
            .unwrap_or("")
            .replace('\u{00a0}', " ")
            .trim()
            .to_string();
        tracks.push((title, artist));
    }
    if tracks.is_empty() {
        return Err("Playlist Spotify ini kosong atau tidak memiliki lagu publik.".into());
    }
    Ok((name, tracks))
}

fn first_search_track(value: &Value) -> Option<Track> {
    let sections = value
        .pointer("/contents/tabbedSearchResultsRenderer/tabs/0/tabRenderer/content/sectionListRenderer/contents")
        .and_then(Value::as_array)?;
    for section in sections {
        if let Some(items) = section
            .pointer("/musicShelfRenderer/contents")
            .and_then(Value::as_array)
        {
            for item in items {
                if let Some(track) = item
                    .get("musicResponsiveListItemRenderer")
                    .and_then(parse_ytm_track_row)
                {
                    return Some(track);
                }
            }
        }
    }
    None
}

async fn match_spotify_track(client: &reqwest::Client, title: &str, artist: &str) -> Option<Track> {
    let query = if artist.is_empty() {
        title.to_string()
    } else {
        format!("{title} {artist}")
    };
    // Prioritize official YouTube Music Songs filter, then fall back to general search.
    let songs_body = json!({
        "query": query,
        "params": "EgWKAQIIAWoMEAMQBBAJEAoQBRAQ"
    });
    if let Ok(value) = ytm_request(client, "search", songs_body).await {
        if let Some(track) = first_search_track(&value) {
            return Some(track);
        }
    }
    if let Ok(value) = ytm_request(client, "search", json!({ "query": query })).await {
        return first_search_track(&value);
    }
    None
}

async fn fetch_spotify_playlist(
    client: &reqwest::Client,
    id: &str,
) -> Result<(String, Vec<Track>, usize), String> {
    let html = client
        .get(format!("https://open.spotify.com/embed/playlist/{id}"))
        .send()
        .await
        .map_err(|e| format!("Gagal membuka playlist Spotify: {e}"))?
        .error_for_status()
        .map_err(|_| "Playlist Spotify tidak ditemukan atau bersifat privat.".to_string())?
        .text()
        .await
        .map_err(|e| format!("Gagal membaca halaman playlist Spotify: {e}"))?;

    let (name, raw_tracks) = extract_spotify_embed_data(&html)?;
    let semaphore = Arc::new(Semaphore::new(6));
    let mut handles = Vec::with_capacity(raw_tracks.len());
    for (index, (title, artist)) in raw_tracks.into_iter().take(150).enumerate() {
        let client = client.clone();
        let semaphore = semaphore.clone();
        handles.push(tokio::spawn(async move {
            let _permit = semaphore.acquire_owned().await.ok()?;
            let matched = match_spotify_track(&client, &title, &artist).await;
            Some((index, matched))
        }));
    }

    let mut ordered: Vec<(usize, Option<Track>)> = Vec::with_capacity(handles.len());
    for handle in handles {
        if let Ok(Some(item)) = handle.await {
            ordered.push(item);
        }
    }
    ordered.sort_by_key(|(idx, _)| *idx);

    let mut tracks = Vec::new();
    let mut skipped = 0usize;
    for (_, item) in ordered {
        match item {
            Some(track) => tracks.push(track),
            None => skipped += 1,
        }
    }
    if tracks.is_empty() {
        return Err("Tidak ada lagu dari playlist Spotify ini yang ditemukan di YouTube Music.".into());
    }
    Ok((name, tracks, skipped))
}

fn persist_playlist(db: &mut Connection, name: &str, tracks: &[Track]) -> Result<i64, String> {
    let tx = db.transaction().map_err(|e| e.to_string())?;
    tx.execute("INSERT INTO playlists(name) VALUES (?1)", [name])
        .map_err(|e| e.to_string())?;
    let id = tx.last_insert_rowid();
    {
        let mut insert = tx
            .prepare("INSERT INTO playlist_entries(playlist_id,video_id,title,channel,position) VALUES (?1,?2,?3,?4,?5)")
            .map_err(|e| e.to_string())?;
        for (position, track) in tracks.iter().enumerate() {
            insert
                .execute(params![
                    id,
                    track.id,
                    track.title,
                    track.channel,
                    position as i64
                ])
                .map_err(|e| e.to_string())?;
        }
    }
    tx.commit().map_err(|e| e.to_string())?;
    Ok(id)
}

#[tauri::command]
pub async fn import_external_playlist(
    url: String,
    name: Option<String>,
    store: tauri::State<'_, Store>,
) -> Result<ImportResult, String> {
    import_external_playlist_core(url, name, &store).await
}

pub(crate) async fn import_external_playlist_core(
    url: String,
    name: Option<String>,
    store: &Store,
) -> Result<ImportResult, String> {
    let source = parse_external_url(&url)?;
    let client = http_client()?;
    let (source_label, detected_name, tracks, skipped) = match source {
        ExternalSource::YoutubeMusic(id) => {
            let (title, tracks, skipped) = fetch_ytm_playlist(&client, &id).await?;
            ("youtube_music", title, tracks, skipped)
        }
        ExternalSource::Spotify(id) => {
            let (title, tracks, skipped) = fetch_spotify_playlist(&client, &id).await?;
            ("spotify", title, tracks, skipped)
        }
    };
    let final_name = sanitize_name(name.as_deref(), &detected_name)?;
    let imported = tracks.len();
    let id = {
        let mut db = store.0.lock().map_err(|e| e.to_string())?;
        persist_playlist(&mut db, &final_name, &tracks)?
    };
    Ok(ImportResult {
        id,
        name: final_name,
        imported,
        skipped,
        source: source_label.into(),
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_spotify_and_youtube_music_playlist_urls() {
        assert_eq!(
            parse_external_url("https://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M?si=abc")
                .unwrap(),
            ExternalSource::Spotify("37i9dQZF1DXcBWIGoYBM5M".into())
        );
        assert_eq!(
            parse_external_url(
                "https://open.spotify.com/intl-id/playlist/37i9dQZF1DXcBWIGoYBM5M"
            )
            .unwrap(),
            ExternalSource::Spotify("37i9dQZF1DXcBWIGoYBM5M".into())
        );
        assert_eq!(
            parse_external_url("spotify:playlist:37i9dQZF1DXcBWIGoYBM5M").unwrap(),
            ExternalSource::Spotify("37i9dQZF1DXcBWIGoYBM5M".into())
        );
        assert_eq!(
            parse_external_url("https://music.youtube.com/playlist?list=PLd9TE8N_C0s0").unwrap(),
            ExternalSource::YoutubeMusic("PLd9TE8N_C0s0".into())
        );
        assert_eq!(
            parse_external_url(
                "https://www.youtube.com/watch?v=dQw4w9WgXcQ&list=OLAK5uy_k1234567890"
            )
            .unwrap(),
            ExternalSource::YoutubeMusic("OLAK5uy_k1234567890".into())
        );
        assert!(parse_external_url("https://example.com/playlist/123").is_err());
        assert!(parse_external_url("http://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M").is_err());
    }

    #[test]
    fn extracts_spotify_embed_next_data_payload() {
        let html = r#"<html><body><script id="__NEXT_DATA__" type="application/json">{"props":{"pageProps":{"state":{"data":{"entity":{"name":"Late Night Drive","trackList":[{"title":"Sailor Song","subtitle":"Gigi\u00a0Perez"},{"title":"Clock Strikes","subtitle":"ONE OK ROCK"}]}}}}}}</script></body></html>"#;
        let (name, tracks) = extract_spotify_embed_data(html).unwrap();
        assert_eq!(name, "Late Night Drive");
        assert_eq!(tracks.len(), 2);
        assert_eq!(tracks[0], ("Sailor Song".into(), "Gigi Perez".into()));
        assert_eq!(tracks[1], ("Clock Strikes".into(), "ONE OK ROCK".into()));
    }
}
