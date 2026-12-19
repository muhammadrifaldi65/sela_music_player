use crate::{discovery, library::Track, Store};
use serde::Serialize;
use serde_json::{json, Value};
use std::collections::HashSet;

const YTM_BASE: &str = "https://music.youtube.com/youtubei/v1";

#[derive(Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ChannelRelease {
    pub browse_id: String,
    pub title: String,
    pub subtitle: Option<String>,
    pub thumbnail: Option<String>,
    pub kind: String, // "album" | "single" | "playlist"
}

#[derive(Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ChannelVideo {
    pub id: String,
    pub title: String,
    pub channel: Option<String>,
    pub subtitle: Option<String>,
    pub thumbnail: String,
}

#[derive(Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct RelatedArtist {
    pub channel_id: String,
    pub name: String,
    pub subtitle: Option<String>,
    pub avatar: Option<String>,
}

#[derive(Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ChannelProfile {
    pub name: String,
    pub channel_id: Option<String>,
    pub channel_url: String,
    pub banner_url: Option<String>,
    pub avatar_url: Option<String>,
    pub subscriber_text: Option<String>,
    pub monthly_listeners: Option<String>,
    pub description: Option<String>,
    pub subscribed: bool,
    pub signed_in: bool,
    pub radio_playlist_id: Option<String>,
    pub tracks: Vec<Track>,
    pub albums: Vec<ChannelRelease>,
    pub singles: Vec<ChannelRelease>,
    pub videos: Vec<ChannelVideo>,
    pub related_artists: Vec<RelatedArtist>,
}

#[derive(Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ChannelCollection {
    pub browse_id: String,
    pub title: String,
    pub subtitle: Option<String>,
    pub thumbnail: Option<String>,
    pub tracks: Vec<Track>,
}

fn find_all<'a>(value: &'a Value, key: &str) -> Vec<&'a Value> {
    let mut out = Vec::new();
    fn walk<'a>(v: &'a Value, key: &str, out: &mut Vec<&'a Value>) {
        match v {
            Value::Object(map) => {
                if let Some(found) = map.get(key) {
                    out.push(found);
                }
                for val in map.values() {
                    walk(val, key, out);
                }
            }
            Value::Array(arr) => {
                for item in arr {
                    walk(item, key, out);
                }
            }
            _ => {}
        }
    }
    walk(value, key, &mut out);
    out
}

fn runs_text(v: Option<&Value>) -> Option<String> {
    let v = v?;
    if let Some(s) = v.get("simpleText").and_then(Value::as_str) {
        let t = s.trim();
        if !t.is_empty() {
            return Some(t.to_owned());
        }
    }
    if let Some(runs) = v.get("runs").and_then(Value::as_array) {
        let joined: String = runs
            .iter()
            .filter_map(|r| r.get("text").and_then(Value::as_str))
            .collect();
        let t = joined.trim();
        if !t.is_empty() {
            return Some(t.to_owned());
        }
    }
    None
}

fn upgrade_thumb_url(url: &str) -> String {
    let trimmed = url.trim();
    if (trimmed.contains("lh3.googleusercontent.com") || trimmed.contains("yt3.ggpht.com"))
        && trimmed.contains("=w")
    {
        if let Some(idx) = trimmed.rfind("=w") {
            return format!("{}=w544-h544-l90-rj", &trimmed[..idx]);
        }
    }
    trimmed.to_owned()
}

fn last_thumbnail(v: &Value) -> Option<String> {
    let thumbs = v
        .pointer("/musicThumbnailRenderer/thumbnail/thumbnails")
        .or_else(|| v.pointer("/croppedSquareThumbnailRenderer/thumbnail/thumbnails"))
        .or_else(|| v.pointer("/thumbnail/thumbnails"))
        .or_else(|| v.get("thumbnails"))
        .and_then(Value::as_array)?;
    thumbs
        .last()
        .and_then(|t| t.get("url"))
        .and_then(Value::as_str)
        .filter(|u| !u.is_empty())
        .map(str::to_owned)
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

fn valid_video_id(id: &str) -> bool {
    id.len() == 11
        && id
            .bytes()
            .all(|b| b.is_ascii_alphanumeric() || b == b'_' || b == b'-')
}

fn parse_responsive_track(item: &Value, fallback_artist: Option<&str>) -> Option<Track> {
    let id = item
        .pointer("/playlistItemData/videoId")
        .or_else(|| {
            item.pointer("/overlay/musicItemThumbnailOverlayRenderer/content/musicPlayButtonRenderer/playNavigationEndpoint/watchEndpoint/videoId")
        })
        .or_else(|| {
            item.pointer("/flexColumns/0/musicResponsiveListItemFlexColumnRenderer/text/runs/0/navigationEndpoint/watchEndpoint/videoId")
        })
        .and_then(Value::as_str)?;
    if !valid_video_id(id) {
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
                .find(|s| {
                    !s.is_empty()
                        && *s != "•"
                        && *s != "·"
                        && !s.eq_ignore_ascii_case("song")
                        && !s.eq_ignore_ascii_case("video")
                })
        })
        .map(str::to_string)
        .or_else(|| fallback_artist.map(str::to_string));

    Some(Track {
        id: id.to_string(),
        title: title.to_string(),
        channel: artist,
    })
}

fn collect_responsive_tracks(
    node: &Value,
    fallback_artist: Option<&str>,
    out: &mut Vec<Track>,
    seen: &mut HashSet<String>,
) {
    for item in find_all(node, "musicResponsiveListItemRenderer") {
        if let Some(track) = parse_responsive_track(item, fallback_artist) {
            if seen.insert(track.id.clone()) {
                out.push(track);
            }
        }
    }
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

fn ytm_context(hl: &str, gl: &str) -> Value {
    json!({
        "client": {
            "clientName": "WEB_REMIX",
            "clientVersion": "1.20250401.01.00",
            "hl": hl,
            "gl": gl
        }
    })
}

async fn post_ytm(path: &str, body: Value, cookie: Option<&str>) -> Result<Value, String> {
    let url = format!("{YTM_BASE}/{path}?prettyPrint=false");
    let mut req = crate::http_client()
        .post(&url)
        .header("Content-Type", "application/json")
        .header("Origin", "https://music.youtube.com")
        .header("Referer", "https://music.youtube.com/")
        .header("X-YouTube-Client-Name", "67");

    if let Some(c) = cookie {
        if let Some(auth) = crate::ytm_auth::sapisidhash_header(c) {
            req = req
                .header("Cookie", c)
                .header("Authorization", auth)
                .header("X-Origin", "https://music.youtube.com")
                .header("X-Goog-AuthUser", "0");
        }
    }

    let resp = req
        .json(&body)
        .send()
        .await
        .map_err(|e| format!("Gagal menghubungi YouTube Music: {e}"))?;

    if !resp.status().is_success() {
        return Err(format!("Server YouTube Music menolak ({})", resp.status()));
    }

    resp.json::<Value>()
        .await
        .map_err(|e| format!("Respons channel tidak valid: {e}"))
}

async fn search_ytm_artist(
    query: &str,
    hl: &str,
    gl: &str,
) -> Option<(String, String, Option<String>)> {
    let val = post_ytm(
        "search",
        json!({
            "context": ytm_context(hl, gl),
            "query": query,
            "params": "EgWKAQIgAWoMEAMQBBAJEAoQBRAV"
        }),
        None,
    )
    .await
    .ok()?;

    let needle = query.to_lowercase();
    let mut best: Option<(i32, String, String, Option<String>)> = None;

    for item in find_all(&val, "musicResponsiveListItemRenderer") {
        let browse_id = item
            .pointer("/navigationEndpoint/browseEndpoint/browseId")
            .and_then(Value::as_str);
        let Some(cid) = browse_id.filter(|id| id.starts_with("UC") && id.len() >= 16) else {
            continue;
        };
        let name = item
            .pointer("/flexColumns/0/musicResponsiveListItemFlexColumnRenderer/text/runs/0/text")
            .and_then(Value::as_str)
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .unwrap_or(query);
        let avatar = item.get("thumbnail").and_then(last_thumbnail).map(|u| upgrade_thumb_url(&u));

        let nl = name.to_lowercase();
        let score = if nl == needle {
            100
        } else if nl.starts_with(&needle) || needle.starts_with(&nl) {
            75
        } else if nl.contains(&needle) || needle.contains(&nl) {
            50
        } else {
            15
        };

        if best.as_ref().map(|b| score > b.0).unwrap_or(true) {
            best = Some((score, cid.to_owned(), name.to_owned(), avatar));
        }
    }

    best.map(|(_, cid, name, avatar)| (cid, name, avatar))
}

fn parse_artist_browse(
    root: &Value,
    fallback_name: &str,
    fallback_cid: &str,
    search_avatar: Option<String>,
    signed_in: bool,
) -> (ChannelProfile, Option<String>) {
    let header = find_all(root, "musicImmersiveHeaderRenderer")
        .into_iter()
        .next()
        .or_else(|| find_all(root, "musicVisualHeaderRenderer").into_iter().next())
        .or_else(|| find_all(root, "musicHeaderRenderer").into_iter().next());

    let name = header
        .and_then(|h| runs_text(h.get("title")))
        .unwrap_or_else(|| fallback_name.to_owned());
    let description = header.and_then(|h| runs_text(h.get("description")));
    let banner_url = header
        .and_then(|h| h.get("thumbnail"))
        .and_then(last_thumbnail);
    let fg_avatar = header
        .and_then(|h| h.get("foregroundThumbnail"))
        .and_then(last_thumbnail)
        .map(|u| upgrade_thumb_url(&u));

    let sub = header.and_then(|h| find_all(h, "subscribeButtonRenderer").into_iter().next());
    let channel_id = sub
        .and_then(|s| s.get("channelId"))
        .and_then(Value::as_str)
        .filter(|id| id.starts_with("UC"))
        .map(str::to_owned)
        .unwrap_or_else(|| fallback_cid.to_owned());
    let subscribed = sub
        .and_then(|s| s.get("subscribed"))
        .and_then(Value::as_bool)
        .unwrap_or(false);
    let subscriber_text = sub.and_then(|s| {
        runs_text(s.get("longSubscriberCountText")).or_else(|| runs_text(s.get("subscriberCountText")))
    });
    let monthly_listeners = header.and_then(|h| runs_text(h.get("monthlyListenerCount")));
    let radio_playlist_id = header
        .and_then(|h| {
            h.pointer("/startRadioButton/buttonRenderer/navigationEndpoint/watchPlaylistEndpoint/playlistId")
                .or_else(|| {
                    h.pointer("/playButton/buttonRenderer/navigationEndpoint/watchEndpoint/playlistId")
                })
        })
        .and_then(Value::as_str)
        .map(str::to_owned);

    let mut tracks = Vec::new();
    let mut seen_tracks = HashSet::new();
    let mut top_songs_id: Option<String> = None;
    let mut albums = Vec::new();
    let mut singles = Vec::new();
    let mut videos = Vec::new();
    let mut seen_videos = HashSet::new();
    let mut related_artists = Vec::new();
    let mut seen_related = HashSet::new();

    if let Some(contents) = find_all(root, "sectionListRenderer")
        .into_iter()
        .find_map(|s| s.get("contents").and_then(Value::as_array))
    {
        for node in contents {
            if let Some(shelf) = node.get("musicShelfRenderer") {
                collect_responsive_tracks(shelf, Some(&name), &mut tracks, &mut seen_tracks);
                if top_songs_id.is_none() {
                    top_songs_id = shelf
                        .pointer("/bottomEndpoint/browseEndpoint/browseId")
                        .and_then(Value::as_str)
                        .map(str::to_owned);
                }
            } else if let Some(carousel) = node.get("musicCarouselShelfRenderer") {
                let title = carousel
                    .pointer("/header/musicCarouselShelfBasicHeaderRenderer/title")
                    .and_then(|v| runs_text(Some(v)))
                    .unwrap_or_default();
                let tl = title.to_lowercase();
                let is_singles = tl.contains("single") || tl.contains("ep");
                let is_albums = tl.contains("album");
                let is_videos = tl.contains("video");
                let is_related = tl.contains("fan")
                    || tl.contains("similar")
                    || tl.contains("serupa")
                    || tl.contains("terkait")
                    || tl.contains("mungkin juga");

                let items = carousel
                    .get("contents")
                    .and_then(Value::as_array)
                    .map(Vec::as_slice)
                    .unwrap_or_default();

                for raw in items {
                    let Some(card) = raw.get("musicTwoRowItemRenderer") else {
                        continue;
                    };
                    let item_title = runs_text(card.get("title")).unwrap_or_default();
                    if item_title.is_empty() {
                        continue;
                    }
                    let subtitle = runs_text(card.get("subtitle"));
                    let thumb = card
                        .get("thumbnailRenderer")
                        .and_then(last_thumbnail);

                    if let Some(vid) = card
                        .pointer("/navigationEndpoint/watchEndpoint/videoId")
                        .and_then(Value::as_str)
                        .filter(|id| valid_video_id(id))
                    {
                        if is_videos || !is_related {
                            if seen_videos.insert(vid.to_owned()) {
                                videos.push(ChannelVideo {
                                    id: vid.to_owned(),
                                    title: item_title,
                                    channel: Some(name.clone()),
                                    subtitle,
                                    thumbnail: thumb.unwrap_or_else(|| {
                                        format!("https://i.ytimg.com/vi/{vid}/hqdefault.jpg")
                                    }),
                                });
                            }
                        }
                        continue;
                    }

                    let Some(bid) = card
                        .pointer("/navigationEndpoint/browseEndpoint/browseId")
                        .and_then(Value::as_str)
                    else {
                        continue;
                    };

                    if bid.starts_with("UC") && (is_related || !is_albums && !is_singles) {
                        if seen_related.insert(bid.to_owned()) {
                            related_artists.push(RelatedArtist {
                                channel_id: bid.to_owned(),
                                name: item_title,
                                subtitle,
                                avatar: thumb.map(|u| upgrade_thumb_url(&u)),
                            });
                        }
                    } else if bid.starts_with("MPREb_") || bid.starts_with("VL") || bid.starts_with("OLAK") {
                        let release = ChannelRelease {
                            browse_id: bid.to_owned(),
                            title: item_title,
                            subtitle,
                            thumbnail: thumb.map(|u| upgrade_thumb_url(&u)),
                            kind: if is_singles {
                                "single".into()
                            } else if is_albums {
                                "album".into()
                            } else {
                                "playlist".into()
                            },
                        };
                        if is_singles {
                            singles.push(release);
                        } else if is_albums {
                            albums.push(release);
                        } else if singles.len() < 12 && bid.starts_with("MPREb_") {
                            albums.push(release);
                        }
                    }
                }
            }
        }
    }

    let avatar_url = fg_avatar
        .or(search_avatar)
        .or_else(|| banner_url.clone().map(|u| upgrade_thumb_url(&u)));

    let profile = ChannelProfile {
        name,
        channel_url: format!("https://music.youtube.com/channel/{channel_id}"),
        channel_id: Some(channel_id),
        banner_url,
        avatar_url,
        subscriber_text,
        monthly_listeners,
        description,
        subscribed,
        signed_in,
        radio_playlist_id,
        tracks,
        albums,
        singles,
        videos,
        related_artists,
    };

    (profile, top_songs_id)
}

#[tauri::command]
pub async fn inspect_channel(
    channel_name: String,
    video_id: Option<String>,
    channel_id: Option<String>,
    store: tauri::State<'_, Store>,
) -> Result<ChannelProfile, String> {
    inspect_channel_core(channel_name, video_id, channel_id, &store).await
}

pub(crate) async fn inspect_channel_core(
    channel_name: String,
    video_id: Option<String>,
    channel_id: Option<String>,
    store: &Store,
) -> Result<ChannelProfile, String> {
    let raw_name = channel_name.trim();
    if raw_name.is_empty() || raw_name.chars().count() > 160 {
        return Err("Nama channel tidak valid.".into());
    }
    let (region, ytm_cookie) = {
        let db = store.0.lock().map_err(|e| e.to_string())?;
        let r = discovery::read_region_and_reset(&db)
            .map(|(r, _)| r)
            .unwrap_or_else(|_| discovery::DEFAULT_REGION.to_string());
        let c = crate::ytm_auth::active_cookie(&db);
        (r, c)
    };
    let region_info = discovery::region_info(&region);
    let hl = region_info.language;
    let gl = region_info.code;
    let search_query = clean_channel_name(raw_name);

    let mut resolved_cid = channel_id
        .as_deref()
        .map(str::trim)
        .filter(|id| id.starts_with("UC") && id.len() >= 16)
        .map(str::to_owned);
    let mut resolved_name = raw_name.to_string();
    let mut search_avatar: Option<String> = None;
    let mut watch_sub: Option<String> = None;

    // 1. Always look up YT Music Artist search to obtain official Artist UC... ID + crisp square/round portrait!
    if let Some((found_cid, found_name, found_avatar)) = search_ytm_artist(&search_query, hl, gl).await
    {
        if resolved_cid.is_none() {
            resolved_cid = Some(found_cid);
            resolved_name = found_name;
        }
        search_avatar = found_avatar;
    }

    // 2. If still missing channelId or avatar, inspect YouTube watch page for exact uploader UC... ID & yt3 avatar
    if resolved_cid.is_none() || search_avatar.is_none() {
        if let Some(vid) = video_id.as_deref().filter(|id| valid_video_id(id)) {
            if let Ok(resp) = crate::http_client()
                .get(format!("https://www.youtube.com/watch?v={vid}&hl=en"))
                .send()
                .await
            {
                if resp.status().is_success() {
                    if let Ok(html) = resp.text().await {
                        if resolved_cid.is_none() {
                            if let Some(cid) = extract_json_str(&html, "channelId") {
                                if cid.starts_with("UC") && cid.len() >= 16 {
                                    resolved_cid = Some(cid);
                                }
                            }
                        }
                        if let Some(author) = extract_json_str(&html, "ownerChannelName")
                            .or_else(|| extract_json_str(&html, "author"))
                        {
                            if !author.trim().is_empty() && resolved_name == raw_name {
                                resolved_name = clean_channel_name(&author);
                            }
                        }
                        if let Some(sub) = extract_json_str(&html, "subscriberCountText") {
                            watch_sub = Some(sub);
                        }
                        if search_avatar.is_none() {
                            if let Some(owner_idx) = html.find("\"videoOwnerRenderer\"") {
                                let slice = &html[owner_idx..html.len().min(owner_idx + 2400)];
                                if let Some(url) = extract_json_str(slice, "url") {
                                    if url.starts_with("https://yt3.") || url.starts_with("https://lh3.") {
                                        search_avatar = Some(upgrade_thumb_url(&url));
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // 3. Browse the real YouTube Music Artist/Channel page!
    if let Some(ref cid) = resolved_cid {
        let browse_body = json!({
            "context": ytm_context(hl, gl),
            "browseId": cid
        });
        let browse_res = match post_ytm("browse", browse_body.clone(), ytm_cookie.as_deref()).await {
            Ok(v) => Some(v),
            Err(_) if ytm_cookie.is_some() => post_ytm("browse", browse_body, None).await.ok(),
            Err(_) => None,
        };

        if let Some(root) = browse_res {
            let (mut profile, top_songs_id) = parse_artist_browse(
                &root,
                &resolved_name,
                cid,
                search_avatar.clone(),
                ytm_cookie.is_some(),
            );
            if profile.subscriber_text.is_none() {
                profile.subscriber_text = watch_sub.clone();
            }

            // Expand top songs via the official VL... Top Songs playlist if available
            if let Some(ts_id) = top_songs_id {
                if let Ok(pl_val) = post_ytm(
                    "browse",
                    json!({
                        "context": ytm_context(hl, gl),
                        "browseId": ts_id
                    }),
                    None,
                )
                .await
                {
                    let mut seen: HashSet<String> =
                        profile.tracks.iter().map(|t| t.id.clone()).collect();
                    collect_responsive_tracks(
                        &pl_val,
                        Some(&profile.name),
                        &mut profile.tracks,
                        &mut seen,
                    );
                }
            }

            if profile.tracks.len() < 8 {
                if let Ok(val) = post_ytm(
                    "search",
                    json!({
                        "context": ytm_context(hl, gl),
                        "query": profile.name,
                        "params": "EgWKAQIIAWoMEAMQBBAJEAoQBRAV"
                    }),
                    None,
                )
                .await
                {
                    let mut seen: HashSet<String> =
                        profile.tracks.iter().map(|t| t.id.clone()).collect();
                    collect_responsive_tracks(&val, Some(&profile.name), &mut profile.tracks, &mut seen);
                }
            }

            profile.tracks.truncate(40);
            if profile.avatar_url.is_none() {
                profile.avatar_url = profile
                    .tracks
                    .first()
                    .map(|t| format!("https://i.ytimg.com/vi/{}/hqdefault.jpg", t.id));
            }
            return Ok(profile);
        }
    }

    // 4. Fallback: search YouTube Music songs when no UC... channel could be browsed
    let mut tracks = Vec::new();
    let mut seen = HashSet::new();
    if let Ok(val) = post_ytm(
        "search",
        json!({
            "context": ytm_context(hl, gl),
            "query": search_query,
            "params": "EgWKAQIIAWoMEAMQBBAJEAoQBRAV"
        }),
        None,
    )
    .await
    {
        collect_responsive_tracks(&val, Some(&resolved_name), &mut tracks, &mut seen);
    }

    let needle = search_query.to_lowercase();
    tracks.sort_by_key(|t| {
        let ch = t.channel.as_deref().unwrap_or("").to_lowercase();
        let exact = ch == needle || ch.contains(&needle) || needle.contains(&ch);
        if exact && !ch.is_empty() { 0 } else { 1 }
    });
    tracks.truncate(30);

    let avatar_url = search_avatar.or_else(|| {
        tracks
            .first()
            .map(|t| format!("https://i.ytimg.com/vi/{}/hqdefault.jpg", t.id))
    });

    let channel_url = if let Some(ref cid) = resolved_cid {
        format!("https://music.youtube.com/channel/{cid}")
    } else {
        format!(
            "https://music.youtube.com/search?q={}",
            url::form_urlencoded::byte_serialize(search_query.as_bytes()).collect::<String>()
        )
    };

    Ok(ChannelProfile {
        name: resolved_name,
        channel_id: resolved_cid,
        channel_url,
        banner_url: avatar_url.clone(),
        avatar_url,
        subscriber_text: watch_sub,
        monthly_listeners: None,
        description: None,
        subscribed: false,
        signed_in: ytm_cookie.is_some(),
        radio_playlist_id: None,
        tracks,
        albums: Vec::new(),
        singles: Vec::new(),
        videos: Vec::new(),
        related_artists: Vec::new(),
    })
}

#[tauri::command]
pub async fn browse_channel_collection(
    browse_id: String,
    store: tauri::State<'_, Store>,
) -> Result<ChannelCollection, String> {
    browse_channel_collection_core(browse_id, &store).await
}

pub(crate) async fn browse_channel_collection_core(
    browse_id: String,
    store: &Store,
) -> Result<ChannelCollection, String> {
    let bid = browse_id.trim();
    if bid.is_empty() || bid.len() > 120 {
        return Err("ID rilisan tidak valid.".into());
    }
    let region = {
        let db = store.0.lock().map_err(|e| e.to_string())?;
        discovery::read_region_and_reset(&db)
            .map(|(r, _)| r)
            .unwrap_or_else(|_| discovery::DEFAULT_REGION.to_string())
    };
    let info = discovery::region_info(&region);

    let val = post_ytm(
        "browse",
        json!({
            "context": ytm_context(info.language, info.code),
            "browseId": bid
        }),
        None,
    )
    .await?;

    let header = find_all(&val, "musicResponsiveHeaderRenderer")
        .into_iter()
        .next()
        .or_else(|| find_all(&val, "musicDetailHeaderRenderer").into_iter().next());

    let title = header
        .and_then(|h| runs_text(h.get("title")))
        .unwrap_or_else(|| "Album".into());
    let subtitle = header.and_then(|h| {
        runs_text(h.get("subtitle")).or_else(|| runs_text(h.get("straplineTextOne")))
    });
    let artist_name = header.and_then(|h| runs_text(h.get("straplineTextOne")));
    let thumbnail = header
        .and_then(|h| h.get("thumbnail"))
        .and_then(last_thumbnail)
        .map(|u| upgrade_thumb_url(&u));

    let mut tracks = Vec::new();
    let mut seen = HashSet::new();
    collect_responsive_tracks(&val, artist_name.as_deref(), &mut tracks, &mut seen);

    Ok(ChannelCollection {
        browse_id: bid.to_owned(),
        title,
        subtitle,
        thumbnail,
        tracks,
    })
}

#[tauri::command]
pub async fn toggle_channel_subscribe(
    channel_id: String,
    subscribe: bool,
    store: tauri::State<'_, Store>,
) -> Result<bool, String> {
    toggle_channel_subscribe_core(channel_id, subscribe, &store).await
}

pub(crate) async fn toggle_channel_subscribe_core(
    channel_id: String,
    subscribe: bool,
    store: &Store,
) -> Result<bool, String> {
    let cid = channel_id.trim();
    if !cid.starts_with("UC") || cid.len() < 16 {
        return Err("ID channel tidak valid.".into());
    }
    let cookie = {
        let db = store.0.lock().map_err(|e| e.to_string())?;
        crate::ytm_auth::active_cookie(&db)
    }
    .ok_or_else(|| "Masuk ke akun YouTube Music terlebih dahulu.".to_string())?;

    let path = if subscribe {
        "subscription/subscribe"
    } else {
        "subscription/unsubscribe"
    };
    post_ytm(
        path,
        json!({
            "context": ytm_context("id", "ID"),
            "channelIds": [cid]
        }),
        Some(&cookie),
    )
    .await?;
    Ok(subscribe)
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

    #[test]
    fn parses_real_ytm_artist_browse_structure() {
        let sample = json!({
            "header": {
                "musicImmersiveHeaderRenderer": {
                    "title": { "runs": [{ "text": "Daniel Caesar" }] },
                    "description": { "runs": [{ "text": "Canadian R&B singer-songwriter." }] },
                    "thumbnail": { "musicThumbnailRenderer": { "thumbnail": { "thumbnails": [
                        { "url": "https://lh3.googleusercontent.com/banner=w1200-h500" }
                    ] } } },
                    "subscriptionButton": {
                        "subscribeButtonRenderer": {
                            "channelId": "UCdanielcaesar12345",
                            "subscribed": true,
                            "longSubscriberCountText": { "runs": [{ "text": "4.8M subscribers" }] }
                        }
                    },
                    "monthlyListenerCount": { "runs": [{ "text": "42M monthly audience" }] }
                }
            },
            "contents": {
                "singleColumnBrowseResultsRenderer": {
                    "tabs": [{
                        "tabRenderer": {
                            "content": {
                                "sectionListRenderer": {
                                    "contents": [
                                        {
                                            "musicShelfRenderer": {
                                                "contents": [{
                                                    "musicResponsiveListItemRenderer": {
                                                        "playlistItemData": { "videoId": "dQw4w9WgXcQ" },
                                                        "flexColumns": [
                                                            { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Always" }] } } },
                                                            { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Daniel Caesar" }] } } }
                                                        ]
                                                    }
                                                }]
                                            }
                                        },
                                        {
                                            "musicCarouselShelfRenderer": {
                                                "header": { "musicCarouselShelfBasicHeaderRenderer": { "title": { "runs": [{ "text": "Albums" }] } } },
                                                "contents": [{
                                                    "musicTwoRowItemRenderer": {
                                                        "title": { "runs": [{ "text": "NEVER ENOUGH" }] },
                                                        "subtitle": { "runs": [{ "text": "2023" }] },
                                                        "navigationEndpoint": { "browseEndpoint": { "browseId": "MPREb_12345" } }
                                                    }
                                                }]
                                            }
                                        }
                                    ]
                                }
                            }
                        }
                    }]
                }
            }
        });

        let (p, _) = parse_artist_browse(&sample, "Daniel Caesar", "UCfallback", None, true);
        assert_eq!(p.name, "Daniel Caesar");
        assert_eq!(p.channel_id.as_deref(), Some("UCdanielcaesar12345"));
        assert!(p.subscribed);
        assert_eq!(p.monthly_listeners.as_deref(), Some("42M monthly audience"));
        assert_eq!(p.tracks.len(), 1);
        assert_eq!(p.albums.len(), 1);
        assert_eq!(p.albums[0].title, "NEVER ENOUGH");
    }
}
