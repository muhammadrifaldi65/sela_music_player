use crate::{discovery, library::Track, Store};
use serde::Serialize;
use serde_json::{json, Value};
use std::collections::HashSet;

#[derive(Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ChannelProfile {
    pub name: String,
    pub channel_id: Option<String>,
    pub channel_url: String,
    pub avatar_url: Option<String>,
    pub subscriber_text: Option<String>,
    pub tracks: Vec<Track>,
}

fn extract_json_str(haystack: &str, key: &str) -> Option<String> {
    let needle = format!("\"{key}\":\"");
    let start = haystack.find(&needle)? + needle.len();
    let rest = &haystack[start..];
    let mut out = String::new();
    let mut escaped = false;
    for ch in rest.chars() {
        if escaped {
            match ch {
                'n' => out.push('\n'),
                't' => out.push('\t'),
                '"' => out.push('"'),
                '\\' => out.push('\\'),
                '/' => out.push('/'),
                other => out.push(other),
            }
            escaped = false;
            continue;
        }
        if ch == '\\' {
            escaped = true;
            continue;
        }
        if ch == '"' {
            return (!out.is_empty()).then_some(out);
        }
        out.push(ch);
        if out.len() > 260 {
            break;
        }
    }
    None
}

fn collect_search_tracks(node: &Value, out: &mut Vec<Track>, seen: &mut HashSet<String>) {
    match node {
        Value::Array(items) => {
            for item in items {
                collect_search_tracks(item, out, seen);
            }
        }
        Value::Object(map) => {
            if let Some(item) = map.get("musicResponsiveListItemRenderer") {
                if let Some(track) = parse_responsive_track(item) {
                    if seen.insert(track.id.clone()) {
                        out.push(track);
                    }
                }
            }
            for v in map.values() {
                collect_search_tracks(v, out, seen);
            }
        }
        _ => {}
    }
}

fn parse_responsive_track(item: &Value) -> Option<Track> {
    let id = item
        .pointer("/playlistItemData/videoId")
        .or_else(|| {
            item.pointer("/overlay/musicItemThumbnailOverlayRenderer/content/musicPlayButtonRenderer/playNavigationEndpoint/watchEndpoint/videoId")
        })
        .and_then(Value::as_str)?;
    if id.len() != 11
        || !id
            .bytes()
            .all(|b| b.is_ascii_alphanumeric() || b == b'_' || b == b'-')
    {
        return None;
    }
    let cols = item.get("flexColumns")?.as_array()?;
    let title = cols
        .first()?
        .pointer("/musicResponsiveListItemFlexColumnRenderer/text/runs/0/text")
        .and_then(Value::as_str)?
        .trim();
    if title.is_empty() {
        return None;
    }
    let artist = cols
        .get(1)
        .and_then(|c| c.pointer("/musicResponsiveListItemFlexColumnRenderer/text/runs"))
        .and_then(Value::as_array)
        .and_then(|runs| {
            runs.iter()
                .filter_map(|r| r.get("text").and_then(Value::as_str))
                .map(str::trim)
                .find(|s| !s.is_empty() && *s != "•" && *s != "·" && !s.eq_ignore_ascii_case("song"))
        })
        .map(str::to_string);
    Some(Track {
        id: id.to_string(),
        title: title.to_string(),
        channel: artist,
    })
}

fn clean_channel_name(raw: &str) -> String {
    let trimmed = raw.trim();
    for suffix in [" - Topic", " - topic", " VEVO", " Official"] {
        if let Some(stripped) = trimmed.strip_suffix(suffix) {
            if stripped.len() >= 2 {
                return stripped.trim().to_string();
            }
        }
    }
    trimmed.to_string()
}

#[tauri::command]
pub async fn inspect_channel(
    channel_name: String,
    video_id: Option<String>,
    store: tauri::State<'_, Store>,
) -> Result<ChannelProfile, String> {
    let raw_name = channel_name.trim();
    if raw_name.is_empty() || raw_name.chars().count() > 160 {
        return Err("Nama channel tidak valid.".into());
    }
    let region = {
        let db = store.0.lock().map_err(|e| e.to_string())?;
        discovery::read_region_and_reset(&db)
            .map(|(r, _)| r)
            .unwrap_or_else(|_| discovery::DEFAULT_REGION.to_string())
    };
    let region_info = discovery::region_info(&region);

    let client = crate::http_client();

    let mut channel_id: Option<String> = None;
    let mut resolved_name = raw_name.to_string();
    let mut avatar_url: Option<String> = None;
    let mut subscriber_text: Option<String> = None;

    // 1. If we have a valid video_id, inspect the watch page to extract exact uploader channelId + avatar
    if let Some(vid) = video_id.as_deref().filter(|id| {
        id.len() == 11
            && id
                .bytes()
                .all(|b| b.is_ascii_alphanumeric() || b == b'_' || b == b'-')
    }) {
        if let Ok(resp) = client
            .get(format!("https://www.youtube.com/watch?v={vid}&hl=en"))
            .send()
            .await
        {
            if resp.status().is_success() {
                if let Ok(html) = resp.text().await {
                    if let Some(cid) = extract_json_str(&html, "channelId") {
                        if cid.starts_with("UC") && cid.len() >= 16 {
                            channel_id = Some(cid);
                        }
                    }
                    if let Some(author) = extract_json_str(&html, "ownerChannelName")
                        .or_else(|| extract_json_str(&html, "author"))
                    {
                        if !author.trim().is_empty() {
                            resolved_name = author;
                        }
                    }
                    if let Some(sub) = extract_json_str(&html, "subscriberCountText") {
                        subscriber_text = Some(sub);
                    }
                    // Extract channel avatar from yt3.ggpht.com if present near videoOwnerRenderer
                    if let Some(owner_idx) = html.find("\"videoOwnerRenderer\"") {
                        let slice = &html[owner_idx..html.len().min(owner_idx + 2400)];
                        if let Some(url) = extract_json_str(slice, "url") {
                            if url.starts_with("https://yt3.") || url.starts_with("https://lh3.") {
                                avatar_url = Some(url);
                            }
                        }
                    }
                }
            }
        }
    }

    // 2. Search YouTube Music songs for this channel/artist
    let search_query = clean_channel_name(&resolved_name);
    let body = json!({
        "context": {
            "client": {
                "clientName": "WEB_REMIX",
                "clientVersion": "1.20250101.01.00",
                "hl": region_info.language,
                "gl": region_info.code
            }
        },
        "query": search_query,
        "params": "EgWKAQIIAWoMEAMQBBAJEAoQBRAV"
    });

    let mut tracks = Vec::new();
    let mut seen = HashSet::new();
    if let Ok(resp) = client
        .post("https://music.youtube.com/youtubei/v1/search?prettyPrint=false")
        .header("Origin", "https://music.youtube.com")
        .json(&body)
        .send()
        .await
    {
        if resp.status().is_success() {
            if let Ok(val) = resp.json::<Value>().await {
                collect_search_tracks(&val, &mut tracks, &mut seen);
            }
        }
    }

    // Prioritize tracks whose channel/artist matches the uploader name closely
    let needle = search_query.to_lowercase();
    tracks.sort_by_key(|t| {
        let ch = t.channel.as_deref().unwrap_or("").to_lowercase();
        let exact = ch == needle || ch.contains(&needle) || needle.contains(&ch);
        if exact && !ch.is_empty() { 0 } else { 1 }
    });
    tracks.truncate(30);

    // Fallback avatar: top track thumbnail if YouTube watch HTML didn't expose yt3 avatar
    if avatar_url.is_none() {
        avatar_url = tracks
            .first()
            .map(|t| format!("https://i.ytimg.com/vi/{}/hqdefault.jpg", t.id));
    }

    let channel_url = if let Some(ref cid) = channel_id {
        format!("https://www.youtube.com/channel/{cid}")
    } else {
        format!(
            "https://www.youtube.com/results?search_query={}",
            url::form_urlencoded::byte_serialize(search_query.as_bytes()).collect::<String>()
        )
    };

    Ok(ChannelProfile {
        name: resolved_name,
        channel_id,
        channel_url,
        avatar_url,
        subscriber_text,
        tracks,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn cleans_topic_and_official_channel_suffixes() {
        assert_eq!(clean_channel_name("Tulus - Topic"), "Tulus");
        assert_eq!(clean_channel_name("Summerlane Official"), "Summerlane");
        assert_eq!(clean_channel_name("for Revenge"), "for Revenge");
    }

    #[test]
    fn extracts_json_string_safely() {
        let sample = r#"{"channelId":"UC1234567890abcdef","ownerChannelName":"Sela Band"}"#;
        assert_eq!(
            extract_json_str(sample, "channelId").as_deref(),
            Some("UC1234567890abcdef")
        );
        assert_eq!(
            extract_json_str(sample, "ownerChannelName").as_deref(),
            Some("Sela Band")
        );
    }
}
