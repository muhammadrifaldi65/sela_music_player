use crate::library::Track;
use serde::Serialize;
use serde_json::{json, Value};

#[derive(Serialize)]
pub struct HomeShelf {
    pub id: String,
    pub title: String,
    pub items: Vec<Track>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub error: Option<String>,
}

fn source_shelf<'a>(value: &'a Value, category: &str) -> Option<&'a Vec<Value>> {
    let sections = value.pointer("/contents/singleColumnBrowseResultsRenderer/tabs/0/tabRenderer/content/sectionListRenderer/contents")?.as_array()?;
    sections.iter().find_map(|section| {
        let shelf = section.get("musicCarouselShelfRenderer")?;
        let header = shelf.pointer("/header/musicCarouselShelfBasicHeaderRenderer/title/runs/0")?;
        let matches = match category {
            "new-releases" => {
                header
                    .pointer("/navigationEndpoint/browseEndpoint/browseId")
                    .and_then(Value::as_str)
                    == Some("FEmusic_new_releases_albums")
            }
            "trending" => header.get("text").and_then(Value::as_str) == Some("Trending"),
            _ => false,
        };
        matches.then(|| shelf.get("contents")?.as_array()).flatten()
    })
}

pub(crate) fn append_tracks_into(items: &[Value], tracks: &mut Vec<Track>, limit: usize) {
    for item in items {
        if tracks.len() >= limit {
            break;
        }
        let fields = if let Some(row) = item.get("musicResponsiveListItemRenderer") {
            if row
                .get("musicItemRendererDisplayPolicy")
                .and_then(Value::as_str)
                == Some("MUSIC_ITEM_RENDERER_DISPLAY_POLICY_GREY_OUT")
            {
                continue;
            }
            (
                row.pointer("/playlistItemData/videoId")
                    .or_else(|| row.pointer("/overlay/musicItemThumbnailOverlayRenderer/content/musicPlayButtonRenderer/playNavigationEndpoint/watchEndpoint/videoId")),
                row.pointer(
                    "/flexColumns/0/musicResponsiveListItemFlexColumnRenderer/text/runs/0/text",
                ),
                row.pointer(
                    "/flexColumns/1/musicResponsiveListItemFlexColumnRenderer/text/runs/0/text",
                ),
            )
        } else if let Some(row) = item.get("musicTwoRowItemRenderer") {
            (
                row.pointer("/navigationEndpoint/watchEndpoint/videoId"),
                row.pointer("/title/runs/0/text"),
                row.pointer("/subtitle/runs/0/text"),
            )
        } else {
            continue;
        };
        if let (Some(id), Some(title)) = (
            fields.0.and_then(Value::as_str),
            fields.1.and_then(Value::as_str),
        ) {
            if !id.is_empty() && !title.is_empty() && !tracks.iter().any(|track| track.id == id) {
                tracks.push(Track {
                    id: id.into(),
                    title: title.into(),
                    channel: fields.2.and_then(Value::as_str).map(str::to_owned),
                });
            }
        }
    }
}

fn append_tracks(items: &[Value], tracks: &mut Vec<Track>) {
    append_tracks_into(items, tracks, 24);
}

fn append_album_tracks(value: &Value, tracks: &mut Vec<Track>) {
    // Only the album's track list; never descend into related-release carousels.
    if let Some(sections) = value.pointer("/contents/twoColumnBrowseResultsRenderer/secondaryContents/sectionListRenderer/contents").and_then(Value::as_array) {
        for section in sections {
            if let Some(items) = section.pointer("/musicShelfRenderer/contents").and_then(Value::as_array) {
                append_tracks(items, tracks);
                break;
            }
        }
    }
}

fn append_playlist_tracks(value: &Value, tracks: &mut Vec<Track>) {
    if let Some(sections) = value
        .pointer("/contents/twoColumnBrowseResultsRenderer/secondaryContents/sectionListRenderer/contents")
        .and_then(Value::as_array)
    {
        for section in sections {
            let items = section
                .pointer("/musicPlaylistShelfRenderer/contents")
                .or_else(|| section.pointer("/musicShelfRenderer/contents"))
                .and_then(Value::as_array);
            if let Some(items) = items {
                append_tracks(items, tracks);
                break;
            }
        }
    }
}

fn chart_playlist_id(value: &Value) -> Option<&str> {
    let sections = value
        .pointer("/contents/singleColumnBrowseResultsRenderer/tabs/0/tabRenderer/content/sectionListRenderer/contents")?
        .as_array()?;
    let mut fallback = None;
    for section in sections {
        let Some(shelf) = section.get("musicCarouselShelfRenderer") else {
            continue;
        };
        let Some(contents) = shelf.get("contents").and_then(Value::as_array) else {
            continue;
        };
        for item in contents {
            let Some(card) = item.get("musicTwoRowItemRenderer") else {
                continue;
            };
            let title = card
                .pointer("/title/runs/0/text")
                .and_then(Value::as_str)
                .unwrap_or("");
            let Some(browse_id) = card
                .pointer("/navigationEndpoint/browseEndpoint/browseId")
                .and_then(Value::as_str)
            else {
                continue;
            };
            if title.starts_with("Trending 20") {
                return Some(browse_id);
            }
            if fallback.is_none() && title.contains("Daily Top") {
                fallback = Some(browse_id);
            }
        }
    }
    fallback
}

async fn browse(client: &reqwest::Client, id: &str, region: &str, form_region: bool) -> Result<Value, String> {
    let mut body = json!({
        "context": {
            "client": {
                "clientName": "WEB_REMIX",
                "clientVersion": "1.20261012.01.00",
                "hl": "en",
                "gl": region
            }
        },
        "browseId": id
    });
    if form_region {
        body["formData"] = json!({"selectedValues": [region]});
    }
    client.post("https://music.youtube.com/youtubei/v1/browse?prettyPrint=false")
        .json(&body)
        .send().await.map_err(|e| format!("YouTube Music request failed: {e}"))?
        .error_for_status().map_err(|e| format!("YouTube Music rejected request: {e}"))?
        .json().await.map_err(|e| format!("Invalid YouTube Music response: {e}"))
}

pub(crate) async fn regional_trending_tracks(client: &reqwest::Client, region: &str) -> Vec<Track> {
    let Ok(charts) = browse(client, "FEmusic_charts", region, true).await else {
        return Vec::new();
    };
    let Some(playlist_id) = chart_playlist_id(&charts) else {
        return Vec::new();
    };
    let Ok(playlist) = browse(client, playlist_id, region, false).await else {
        return Vec::new();
    };
    let mut tracks = Vec::new();
    append_playlist_tracks(&playlist, &mut tracks);
    tracks
}

#[tauri::command]
pub async fn music_home(
    region: Option<String>,
    store: tauri::State<'_, crate::Store>,
) -> Result<Vec<HomeShelf>, String> {
    music_home_core(region, &store).await
}

pub(crate) async fn music_home_core(
    region: Option<String>,
    store: &crate::Store,
) -> Result<Vec<HomeShelf>, String> {
    let resolved_region = match region {
        Some(r) => {
            let code = r.trim().to_ascii_uppercase();
            if crate::discovery::valid_region(&code) {
                code
            } else {
                crate::discovery::DEFAULT_REGION.to_string()
            }
        }
        None => {
            let db = store.0.lock().map_err(|e| e.to_string())?;
            crate::discovery::read_region_and_reset(&db)?.0
        }
    };
    let client = reqwest::Client::builder()
        .timeout(std::time::Duration::from_secs(10))
        .user_agent("Mozilla/5.0")
        .build()
        .map_err(|e| e.to_string())?;
    let mut shelves = vec![
        HomeShelf {
            id: "new-releases".into(),
            title: "New releases".into(),
            items: Vec::new(),
            error: None,
        },
        HomeShelf {
            id: "trending".into(),
            title: "Trending".into(),
            items: Vec::new(),
            error: None,
        },
    ];
    let ytm_task = {
        let ytm_cookie = store
            .0
            .lock()
            .ok()
            .and_then(|db| crate::ytm_auth::active_cookie(&db));
        let ytm_region = resolved_region.clone();
        tokio::spawn(async move {
            if let Some(cookie) = ytm_cookie {
                return crate::ytm_auth::fetch_personalized_home(&cookie, &ytm_region)
                    .await
                    .ok();
            }
            None
        })
    };
    let client_explore = client.clone();
    let region_explore = resolved_region.clone();
    let explore_task = tokio::spawn(async move {
        browse(&client_explore, "FEmusic_explore", &region_explore, false).await
    });
    let client_chart = client.clone();
    let region_chart = resolved_region.clone();
    let chart_task = tokio::spawn(async move {
        regional_trending_tracks(&client_chart, &region_chart).await
    });
    let explore_res = explore_task.await.map_err(|e| e.to_string())?;
    let chart_tracks = chart_task.await.unwrap_or_default();
    let ytm_home_opt = ytm_task.await.ok().flatten();
    let explore = match explore_res {
        Ok(value) => Some(value),
        Err(error) => {
            shelves[0].error = Some(error.clone());
            if chart_tracks.is_empty() {
                shelves[1].error = Some(error);
                return Ok(shelves);
            }
            None
        }
    };
    for shelf in &mut shelves {
        if shelf.id == "trending" && !chart_tracks.is_empty() {
            shelf.items = chart_tracks.clone();
            continue;
        }
        let Some(explore_val) = explore.as_ref() else {
            continue;
        };
        let Some(items) = source_shelf(explore_val, &shelf.id) else {
            shelf.error = Some("YouTube Music did not provide this category".into());
            continue;
        };
        append_tracks(items, &mut shelf.items);
        if shelf.id == "new-releases" {
            // ponytail: first three source albums, no continuations; expand only if pagination is needed.
            let mut albums = Vec::new();
            for item in items {
                let Some(endpoint) =
                    item.pointer("/musicTwoRowItemRenderer/navigationEndpoint/browseEndpoint")
                else {
                    continue;
                };
                if endpoint.pointer("/browseEndpointContextSupportedConfigs/browseEndpointContextMusicConfig/pageType").and_then(Value::as_str) != Some("MUSIC_PAGE_TYPE_ALBUM") { continue; }
                if let Some(id) = endpoint.get("browseId").and_then(Value::as_str) {
                    if !albums.contains(&id) {
                        albums.push(id);
                    }
                }
                if albums.len() == 3 {
                    break;
                }
            }
            for id in albums {
                if shelf.items.len() >= 24 {
                    break;
                }
                match browse(&client, id, &resolved_region, false).await {
                    Ok(album) => {
                        let previous = shelf.items.len();
                        append_album_tracks(&album, &mut shelf.items);
                        if previous == shelf.items.len() && shelf.items.is_empty() {
                            shelf.error =
                                Some("A new release did not provide playable songs".into());
                        }
                    }
                    Err(error) => shelf.error = Some(error),
                }
            }
        }
        if shelf.items.is_empty() && shelf.error.is_none() {
            shelf.error = Some("No playable songs available in this category".into());
        }
    }
    if let Some(ytm_home) = ytm_home_opt {
        let mut personal: Vec<HomeShelf> = Vec::new();
        if !ytm_home.listen_again.is_empty() {
            personal.push(HomeShelf {
                id: "ytm-listen-again".into(),
                title: "Dengarkan lagi (YT Music)".into(),
                items: ytm_home.listen_again,
                error: None,
            });
        }
        for (idx, (title, tracks)) in ytm_home.shelves.into_iter().take(2).enumerate() {
            if !tracks.is_empty() {
                personal.push(HomeShelf {
                    id: format!("ytm-shelf-{idx}"),
                    title,
                    items: tracks,
                    error: None,
                });
            }
        }
        if !personal.is_empty() {
            personal.extend(shelves);
            shelves = personal;
        }
    }
    if let Ok(db) = store.0.lock() {
        let block_set = crate::blocked::BlockSet::load(&db);
        if !block_set.is_empty() {
            for shelf in &mut shelves {
                shelf.items.retain(|t| !block_set.matches(t));
            }
        }
    }
    Ok(shelves)
}
#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn source_categories_keep_song_identity_and_exclude_recommendations() {
        let song = json!({"musicResponsiveListItemRenderer": {
            "playlistItemData": {"videoId": "actual-song"},
            "flexColumns": [{"musicResponsiveListItemFlexColumnRenderer": {
                "text": {"runs": [{"text": "Actual song"}]}
            }}]
        }});
        let mut unrelated = song.clone();
        unrelated["musicResponsiveListItemRenderer"]["playlistItemData"]["videoId"] =
            json!("unrelated-song");
        let carousel = |title: &str, browse_id: &str, contents: Value| {
            json!({
                "musicCarouselShelfRenderer": {
                    "header": {"musicCarouselShelfBasicHeaderRenderer": {"title": {"runs": [{
                        "text": title, "navigationEndpoint": {"browseEndpoint": {"browseId": browse_id}}
                    }]}}}, "contents": contents
                }
            })
        };
        let value = json!({"contents": {"singleColumnBrowseResultsRenderer": {"tabs": [{
            "tabRenderer": {"content": {"sectionListRenderer": {"contents": [
                carousel("Recommended", "unrelated", json!([unrelated.clone()])),
                carousel("Trending", "VLsource", json!([song.clone(), song.clone(),
                    {"nestedRecommendation": unrelated.clone()},
                    {"musicTwoRowItemRenderer": {"title": {"runs": [{"text": "Album"}]},
                        "navigationEndpoint": {"browseEndpoint": {"browseId": "MPREalbum"}}}}
                ])),
                carousel("New albums & singles", "FEmusic_new_releases_albums", json!([]))
            ]}}}
        }]}}});
        let trending = source_shelf(&value, "trending").unwrap();
        let mut tracks = Vec::new();
        append_tracks(trending, &mut tracks);
        assert_eq!(tracks.len(), 1);
        assert_eq!(tracks[0].id, "actual-song");
        assert_eq!(tracks[0].title, "Actual song");
        assert!(source_shelf(&value, "new-releases").unwrap().is_empty());
        let album = json!({"contents": {"twoColumnBrowseResultsRenderer": {
            "secondaryContents": {"sectionListRenderer": {"contents": [
                {"musicShelfRenderer": {"contents": [song.clone()]}},
                {"musicCarouselShelfRenderer": {"contents": [unrelated]}}
            ]}}
        }}});
        let mut album_tracks = Vec::new();
        append_album_tracks(&album, &mut album_tracks);
        assert_eq!(album_tracks.len(), 1);
        assert_eq!(album_tracks[0].id, "actual-song");
    }

    #[test]
    fn chart_playlist_id_prefers_trending_20_and_parses_playlist_tracks() {
        let charts = json!({"contents":{"singleColumnBrowseResultsRenderer":{"tabs":[{
            "tabRenderer":{"content":{"sectionListRenderer":{"contents":[
                {"musicCarouselShelfRenderer":{"contents":[
                    {"musicTwoRowItemRenderer":{
                        "title":{"runs":[{"text":"Daily Top Music Videos - United States"}]},
                        "navigationEndpoint":{"browseEndpoint":{"browseId":"VLdaily"}}
                    }},
                    {"musicTwoRowItemRenderer":{
                        "title":{"runs":[{"text":"Trending 20 United States"}]},
                        "navigationEndpoint":{"browseEndpoint":{"browseId":"VLtrend20"}}
                    }}
                ]}}
            ]}}}
        }]}}});
        assert_eq!(chart_playlist_id(&charts), Some("VLtrend20"));

        let playlist = json!({"contents":{"twoColumnBrowseResultsRenderer":{
            "secondaryContents":{"sectionListRenderer":{"contents":[
                {"musicPlaylistShelfRenderer":{"contents":[
                    {"musicResponsiveListItemRenderer":{
                        "playlistItemData":{"videoId":"usTrack0001"},
                        "flexColumns":[
                            {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"US Hit"}]}}},
                            {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"US Artist"}]}}}
                        ]
                    }}
                ]}}
            ]}}
        }}});
        let mut tracks = Vec::new();
        append_playlist_tracks(&playlist, &mut tracks);
        assert_eq!(tracks.len(), 1);
        assert_eq!(tracks[0].id, "usTrack0001");
        assert_eq!(tracks[0].channel.as_deref(), Some("US Artist"));
    }
}
