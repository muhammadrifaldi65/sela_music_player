//! Animated Album Canvas Resolver (Apple Music editorialVideo HLS) for Sela Desktop & Android.
//! Scrapes the anonymous read-only web player bearer token (cached in memory) and scores catalog
//! matches strictly by title & artist so only accurate animated covers are returned.

use serde::{Deserialize, Serialize};
use serde_json::Value;
use std::collections::HashMap;
use std::sync::{LazyLock, Mutex};
use std::time::{Duration, Instant};

const CANVAS_UA: &str =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Safari/537.36";

static HTTP: LazyLock<reqwest::Client> = LazyLock::new(|| {
    reqwest::Client::builder()
        .timeout(Duration::from_secs(10))
        .user_agent(CANVAS_UA)
        .build()
        .unwrap_or_else(|_| reqwest::Client::new())
});

struct TokenState {
    token: Option<String>,
    fetched_at: Option<Instant>,
    retry_after: Option<Instant>,
}

static TOKEN: LazyLock<Mutex<TokenState>> = LazyLock::new(|| {
    Mutex::new(TokenState {
        token: None,
        fetched_at: None,
        retry_after: None,
    })
});

static CANVAS_CACHE: LazyLock<Mutex<HashMap<String, Option<CanvasInfo>>>> =
    LazyLock::new(|| Mutex::new(HashMap::new()));

#[derive(Clone, Debug, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CanvasInfo {
    pub video_url: String,
    pub tall_video_url: Option<String>,
    pub artwork_url: Option<String>,
    pub source: String,
}

fn extract_js_paths(html: &str) -> Vec<String> {
    let mut out = Vec::new();
    let mut rest = html;
    while let Some(idx) = rest.find("/assets/index") {
        let slice = &rest[idx..];
        if let Some(end) = slice.find(".js") {
            let candidate = &slice[..end + 3];
            if candidate.len() < 100 && !out.iter().any(|s| s == candidate) {
                out.push(candidate.to_string());
            }
            rest = &slice[end + 3..];
        } else {
            break;
        }
    }
    out
}

fn find_jwt_tokens(js: &str) -> Vec<String> {
    let mut out = Vec::new();
    let bytes = js.as_bytes();
    let mut i = 0;
    while i + 20 < bytes.len() {
        if &bytes[i..i + 3] == b"eyJ" {
            let mut j = i;
            let mut dots = 0;
            while j < bytes.len() {
                let c = bytes[j];
                if c.is_ascii_alphanumeric() || c == b'_' || c == b'-' {
                    j += 1;
                } else if c == b'.' && dots < 2 {
                    dots += 1;
                    j += 1;
                } else {
                    break;
                }
            }
            if dots == 2 && j - i >= 80 && j - i <= 1200 {
                let tok = &js[i..j];
                if !out.iter().any(|s| s == tok) {
                    out.push(tok.to_string());
                }
            }
            i = j;
        } else {
            i += 1;
        }
    }
    out
}

async fn get_apple_token() -> Option<String> {
    {
        let st = TOKEN.lock().unwrap_or_else(|e| e.into_inner());
        if let (Some(ref tok), Some(ts)) = (&st.token, st.fetched_at) {
            if ts.elapsed() < Duration::from_secs(6 * 3600) {
                return Some(tok.clone());
            }
        }
        if let Some(until) = st.retry_after {
            if Instant::now() < until {
                return None;
            }
        }
    }

    let html = HTTP
        .get("https://music.apple.com/us/browse")
        .send()
        .await
        .ok()?
        .text()
        .await
        .ok()?;
    let scripts = extract_js_paths(&html);
    for path in scripts.into_iter().take(4) {
        let Ok(resp) = HTTP
            .get(format!("https://music.apple.com{path}"))
            .send()
            .await
        else {
            continue;
        };
        let Ok(script) = resp.text().await else {
            continue;
        };
        let tokens = find_jwt_tokens(&script);
        if let Some(chosen) = tokens.into_iter().next() {
            let mut st = TOKEN.lock().unwrap_or_else(|e| e.into_inner());
            st.token = Some(chosen.clone());
            st.fetched_at = Some(Instant::now());
            st.retry_after = None;
            return Some(chosen);
        }
    }

    let mut st = TOKEN.lock().unwrap_or_else(|e| e.into_inner());
    st.retry_after = Some(Instant::now() + Duration::from_secs(20 * 60));
    None
}

fn norm(s: &str) -> String {
    let mut out = String::new();
    let mut depth = 0usize;
    for ch in s.to_lowercase().chars() {
        match ch {
            '(' | '[' => depth += 1,
            ')' | ']' => depth = depth.saturating_sub(1),
            c if depth == 0 && (c.is_alphanumeric() || c.is_whitespace()) => out.push(c),
            _ if depth == 0 => out.push(' '),
            _ => {}
        }
    }
    out.split_whitespace().collect::<Vec<_>>().join(" ")
}

fn extract_video_urls(ed_video: &Value) -> (Option<String>, Option<String>) {
    let square = ed_video["motionDetailSquare"]["video"]
        .as_str()
        .or_else(|| ed_video["motionSquareVideo1x1"]["video"].as_str())
        .map(str::to_string);
    let tall = ed_video["motionDetailTall"]["video"]
        .as_str()
        .or_else(|| ed_video["motionTallVideo3x4"]["video"].as_str())
        .map(str::to_string);
    (square, tall)
}

pub async fn get_animated_canvas_core(
    title: String,
    artist: String,
    storefront: Option<String>,
) -> Option<CanvasInfo> {
    let nt = norm(&title);
    let na = norm(&artist);
    if nt.is_empty() {
        return None;
    }
    let cache_key = format!("{na}::{nt}");
    if let Some(cached) = CANVAS_CACHE
        .lock()
        .unwrap_or_else(|e| e.into_inner())
        .get(&cache_key)
        .cloned()
    {
        return cached;
    }

    let bearer = get_apple_token().await?;
    let sf = storefront
        .as_deref()
        .filter(|s| s.len() == 2)
        .unwrap_or("id")
        .to_lowercase();
    let term = if na.is_empty() {
        nt.clone()
    } else {
        format!("{na} {nt}")
    };

    let resp = HTTP
        .get(format!("https://amp-api.music.apple.com/v1/catalog/{sf}/search"))
        .query(&[
            ("term", term.as_str()),
            ("types", "songs"),
            ("limit", "8"),
            ("extend", "editorialVideo"),
            ("include", "albums"),
        ])
        .header("Authorization", format!("Bearer {bearer}"))
        .header("Origin", "https://music.apple.com")
        .header("Referer", "https://music.apple.com/")
        .send()
        .await
        .ok()?;

    if resp.status().as_u16() == 401 {
        let mut st = TOKEN.lock().unwrap_or_else(|e| e.into_inner());
        st.token = None;
        return None;
    }
    if !resp.status().is_success() {
        return None;
    }

    let root: Value = resp.json().await.ok()?;
    let songs = root["results"]["songs"]["data"].as_array()?;

    let mut result: Option<CanvasInfo> = None;
    for song in songs {
        let attrs = &song["attributes"];
        let s_name = norm(attrs["name"].as_str().unwrap_or(""));
        let s_artist = norm(attrs["artistName"].as_str().unwrap_or(""));
        let title_ok = s_name == nt || s_name.contains(&nt) || nt.contains(&s_name);
        let artist_ok = na.is_empty() || s_artist.contains(&na) || na.contains(&s_artist);
        if !title_ok || !artist_ok {
            continue;
        }

        // Check editorialVideo on song or on its included album
        let mut pair = extract_video_urls(&attrs["editorialVideo"]);
        if pair.0.is_none() && pair.1.is_none() {
            if let Some(albums) = song["relationships"]["albums"]["data"].as_array() {
                for alb in albums {
                    pair = extract_video_urls(&alb["attributes"]["editorialVideo"]);
                    if pair.0.is_some() || pair.1.is_some() {
                        break;
                    }
                }
            }
        }
        let primary = pair.0.clone().or_else(|| pair.1.clone());
        if let Some(video_url) = primary {
            let art = attrs["artwork"]["url"]
                .as_str()
                .map(|u| u.replace("{w}", "600").replace("{h}", "600"));
            result = Some(CanvasInfo {
                video_url,
                tall_video_url: pair.1,
                artwork_url: art,
                source: "Apple Music".into(),
            });
            break;
        }
    }

    let mut cache = CANVAS_CACHE.lock().unwrap_or_else(|e| e.into_inner());
    if cache.len() > 256 {
        cache.clear();
    }
    cache.insert(cache_key, result.clone());
    result
}

#[tauri::command]
pub async fn get_animated_canvas(
    title: String,
    artist: String,
    storefront: Option<String>,
) -> Result<Option<CanvasInfo>, String> {
    Ok(get_animated_canvas_core(title, artist, storefront).await)
}
