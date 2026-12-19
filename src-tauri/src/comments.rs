use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::collections::HashMap;

const YOUTUBE_API_BASE: &str = "https://www.youtube.com/youtubei/v1";
const YTM_API_BASE: &str = "https://music.youtube.com/youtubei/v1";

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CommentSort {
    pub key: String,
    pub label: String,
    pub selected: bool,
    pub token: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CommentAuthor {
    pub name: String,
    pub channel_id: Option<String>,
    pub avatar: Option<String>,
    pub verified: bool,
    pub is_creator: bool,
    pub is_artist: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CommentItem {
    pub id: String,
    pub text: String,
    pub author: CommentAuthor,
    pub published: Option<String>,
    pub like_count: Option<String>,
    pub reply_count: Option<String>,
    pub hearted: bool,
    pub pinned: bool,
    pub reply_params: Option<String>,
    pub reply_placeholder: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CommentThread {
    pub comment: CommentItem,
    pub replies_token: Option<String>,
    pub replies: Vec<CommentItem>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CommentsPage {
    pub count_text: Option<String>,
    pub sorts: Vec<CommentSort>,
    pub threads: Vec<CommentThread>,
    pub continuation: Option<String>,
    pub state: String, // "ok" | "empty" | "disabled"
    pub endpoint: String, // "ytm" | "web"
    pub create_params: Option<String>,
    pub composer_placeholder: Option<String>,
    pub signed_in: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CommentRepliesPage {
    pub replies: Vec<CommentItem>,
    pub continuation: Option<String>,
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

fn non_empty(v: Option<&Value>) -> Option<String> {
    v.and_then(Value::as_str)
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(str::to_owned)
}

fn str_of<'a>(v: &'a Value, key: &str) -> Option<&'a str> {
    v.get(key).and_then(Value::as_str)
}

fn runs_text(v: Option<&Value>) -> Option<String> {
    let v = v?;
    if let Some(s) = v.get("simpleText").and_then(Value::as_str) {
        let trimmed = s.trim();
        if !trimmed.is_empty() {
            return Some(trimmed.to_owned());
        }
    }
    if let Some(runs) = v.get("runs").and_then(Value::as_array) {
        let joined: String = runs
            .iter()
            .filter_map(|r| r.get("text").and_then(Value::as_str))
            .collect();
        let trimmed = joined.trim();
        if !trimmed.is_empty() {
            return Some(trimmed.to_owned());
        }
    }
    None
}

fn unwrap_command(node: &Value) -> &Value {
    ["innertubeCommand", "command", "performOnceCommand"]
        .iter()
        .find_map(|k| node.get(k))
        .unwrap_or(node)
}

fn button_command(button: &Value) -> Option<&Value> {
    ["serviceEndpoint", "navigationEndpoint", "command"]
        .iter()
        .find_map(|k| button.get(k))
}

struct Entities<'a>(HashMap<&'a str, &'a Value>);

impl<'a> Entities<'a> {
    fn new(root: &'a Value) -> Self {
        let mut map = HashMap::new();
        let muts = root.pointer("/frameworkUpdates/entityBatchUpdate/mutations");
        for m in muts.and_then(Value::as_array).into_iter().flatten() {
            if let (Some(key), Some(payload)) = (
                m.get("entityKey").and_then(Value::as_str),
                m.get("payload"),
            ) {
                map.insert(key, payload);
            }
        }
        Self(map)
    }

    fn get(&self, key: Option<&str>, kind: &str) -> Option<&'a Value> {
        self.0.get(key?)?.get(kind)
    }
}

fn item_token(c: &Value) -> Option<String> {
    let cmd = c
        .pointer("/continuationEndpoint/continuationCommand")
        .or_else(|| c.pointer("/button/buttonRenderer/command/continuationCommand"))?;
    str_of(cmd, "token").map(str::to_owned)
}

pub(crate) fn parse_comments_token(root: &Value) -> Option<String> {
    for tab in find_all(root, "tabRenderer") {
        if let Some(conts) = tab
            .pointer("/content/sectionListRenderer/continuations")
            .and_then(Value::as_array)
        {
            for c in conts {
                if let Some(tok) = c
                    .pointer("/reloadContinuationData/continuation")
                    .and_then(Value::as_str)
                {
                    if !tok.is_empty() {
                        return Some(tok.to_owned());
                    }
                }
            }
        }
    }

    for panel in find_all(root, "engagementPanelSectionListRenderer") {
        let id = panel
            .get("panelIdentifier")
            .and_then(Value::as_str)
            .unwrap_or("");
        if id.contains("comment") {
            for c in find_all(panel, "continuationItemRenderer") {
                if let Some(tok) = item_token(c) {
                    return Some(tok);
                }
            }
        }
    }

    for section in find_all(root, "itemSectionRenderer") {
        let sid = section
            .get("sectionIdentifier")
            .and_then(Value::as_str)
            .unwrap_or("");
        if sid.contains("comment") {
            for c in find_all(section, "continuationItemRenderer") {
                if let Some(tok) = item_token(c) {
                    return Some(tok);
                }
            }
        }
    }

    None
}

fn parse_create_composer(h: &Value) -> (Option<String>, Option<String>) {
    let Some(simplebox) = h.pointer("/createRenderer/commentSimpleboxRenderer") else {
        return (None, None);
    };
    let placeholder = runs_text(simplebox.get("placeholderText"));
    let params = simplebox
        .pointer("/submitButton/buttonRenderer")
        .and_then(button_command)
        .map(unwrap_command)
        .and_then(|d| d.pointer("/createCommentEndpoint/createCommentParams"))
        .and_then(Value::as_str)
        .filter(|s| !s.is_empty())
        .map(str::to_owned);
    (params, placeholder)
}

fn parse_reply_params(surface: Option<&Value>) -> (Option<String>, Option<String>) {
    let Some(reply_cmd) = surface.and_then(|s| s.get("replyCommand")) else {
        return (None, None);
    };
    let Some(dialog) = find_all(reply_cmd, "commentReplyDialogRenderer")
        .into_iter()
        .next()
    else {
        return (None, None);
    };
    let placeholder = runs_text(dialog.get("placeholderText"));
    let params = dialog
        .pointer("/replyButton/buttonRenderer")
        .and_then(button_command)
        .map(unwrap_command)
        .and_then(|d| d.pointer("/createCommentReplyEndpoint/createReplyParams"))
        .and_then(Value::as_str)
        .filter(|s| !s.is_empty())
        .map(str::to_owned);
    (params, placeholder)
}

fn parse_header(h: &Value) -> (Option<String>, Vec<CommentSort>, Option<String>, Option<String>) {
    let count_text = h
        .pointer("/commentsCount/runs/0/text")
        .and_then(Value::as_str)
        .or_else(|| h.pointer("/countText/runs/0/text").and_then(Value::as_str))
        .map(str::to_owned);

    let items = h
        .pointer("/sortMenu/sortFilterSubMenuRenderer/subMenuItems")
        .and_then(Value::as_array)
        .map(Vec::as_slice)
        .unwrap_or_default();

    let keys = ["top", "newest"];
    let sorts = items
        .iter()
        .zip(keys)
        .filter_map(|(item, key)| {
            let token = item
                .pointer("/continuation/reloadContinuationData/continuation")
                .or_else(|| item.pointer("/serviceEndpoint/continuationCommand/token"))
                .and_then(Value::as_str)?;
            let label = item
                .get("title")
                .and_then(Value::as_str)
                .unwrap_or(if key == "top" { "Top" } else { "Newest" })
                .to_owned();
            Some(CommentSort {
                key: key.to_owned(),
                label,
                selected: item.get("selected").and_then(Value::as_bool).unwrap_or(false),
                token: token.to_owned(),
            })
        })
        .collect();

    let (create_params, composer_placeholder) = parse_create_composer(h);
    (count_text, sorts, create_params, composer_placeholder)
}

fn parse_comment_vm(vm: &Value, pinned: bool, entities: &Entities) -> Option<CommentItem> {
    let payload = entities.get(str_of(vm, "commentKey"), "commentEntityPayload")?;
    let props = payload.get("properties")?;
    let author = payload.get("author")?;
    let toolbar = payload.get("toolbar");
    let state = entities.get(
        str_of(vm, "toolbarStateKey"),
        "engagementToolbarStateEntityPayload",
    );
    let surface = entities.get(
        str_of(vm, "toolbarSurfaceKey"),
        "engagementToolbarSurfaceEntityPayload",
    );

    let id = str_of(props, "commentId")
        .or_else(|| str_of(vm, "commentId"))?
        .to_owned();
    let text = props
        .pointer("/content/content")
        .and_then(Value::as_str)?
        .to_owned();
    let author_name = str_of(author, "displayName")?.to_owned();

    let flag = |k: &str| author.get(k).and_then(Value::as_bool).unwrap_or(false);
    let like_count = non_empty(toolbar.and_then(|t| t.get("likeCountNotliked")))
        .or_else(|| non_empty(toolbar.and_then(|t| t.get("likeCountLiked"))));
    let (reply_params, reply_placeholder) = parse_reply_params(surface);

    Some(CommentItem {
        id,
        text,
        author: CommentAuthor {
            name: author_name,
            channel_id: non_empty(author.get("channelId")),
            avatar: non_empty(author.get("avatarThumbnailUrl")),
            verified: flag("isVerified"),
            is_creator: flag("isCreator"),
            is_artist: flag("isArtist"),
        },
        published: non_empty(props.get("publishedTime")),
        like_count,
        reply_count: non_empty(toolbar.and_then(|t| t.get("replyCount"))),
        hearted: state.and_then(|s| str_of(s, "heartState")) == Some("TOOLBAR_HEART_STATE_HEARTED"),
        pinned,
        reply_params,
        reply_placeholder,
    })
}

fn parse_legacy_comment_renderer(cr: &Value, pinned: bool) -> Option<CommentItem> {
    let id = str_of(cr, "commentId")?.to_owned();
    let text = runs_text(cr.get("contentText"))?;
    let author_name = runs_text(cr.get("authorText"))?;
    let avatar = cr
        .pointer("/authorThumbnail/thumbnails/0/url")
        .and_then(Value::as_str)
        .map(str::to_owned);
    let channel_id = cr
        .pointer("/authorEndpoint/browseEndpoint/browseId")
        .and_then(Value::as_str)
        .map(str::to_owned);
    let is_creator = cr
        .get("authorIsChannelOwner")
        .and_then(Value::as_bool)
        .unwrap_or(false);
    let pinned_flag = pinned || cr.get("pinnedCommentBadge").is_some();
    let hearted = cr
        .pointer("/actionButtons/commentActionButtonsRenderer/creatorHeart")
        .is_some();

    Some(CommentItem {
        id,
        text,
        author: CommentAuthor {
            name: author_name,
            channel_id,
            avatar,
            verified: false,
            is_creator,
            is_artist: false,
        },
        published: runs_text(cr.get("publishedTimeText")),
        like_count: runs_text(cr.get("voteCount")),
        reply_count: non_empty(cr.get("replyCount")),
        hearted,
        pinned: pinned_flag,
        reply_params: None,
        reply_placeholder: None,
    })
}

fn parse_thread(t: &Value, entities: &Entities) -> Option<CommentThread> {
    let pinned_priority =
        str_of(t, "renderingPriority") == Some("RENDERING_PRIORITY_PINNED_COMMENT");

    let comment = if let Some(vm) = t.pointer("/commentViewModel/commentViewModel") {
        let pinned = pinned_priority || vm.get("pinnedText").is_some();
        parse_comment_vm(vm, pinned, entities)?
    } else if let Some(cr) = t.pointer("/comment/commentRenderer") {
        parse_legacy_comment_renderer(cr, pinned_priority)?
    } else {
        return None;
    };

    let mut replies = Vec::new();
    let mut replies_token = None;

    if let Some(subs) = t
        .pointer("/replies/commentRepliesRenderer/subThreads")
        .and_then(Value::as_array)
    {
        for sub in subs {
            if let Some(inner) = sub.get("commentThreadRenderer") {
                if let Some(reply) = parse_thread(inner, entities) {
                    replies.push(reply.comment);
                    replies.extend(reply.replies);
                }
            } else if let Some(c) = sub.get("continuationItemRenderer") {
                replies_token = replies_token.or_else(|| item_token(c));
            }
        }
    }

    if replies_token.is_none() {
        if let Some(contents) = t
            .pointer("/replies/commentRepliesRenderer/contents")
            .and_then(Value::as_array)
        {
            for item in contents {
                if let Some(c) = item.get("continuationItemRenderer") {
                    replies_token = replies_token.or_else(|| item_token(c));
                }
            }
        }
    }

    Some(CommentThread {
        comment,
        replies_token,
        replies,
    })
}

pub(crate) fn parse_comments_page(
    root: &Value,
    first: bool,
    endpoint: &str,
    signed_in: bool,
) -> CommentsPage {
    let entities = Entities::new(root);
    let mut count_text = None;
    let mut sorts = Vec::new();
    let mut create_params = None;
    let mut composer_placeholder = None;
    let mut has_header = false;
    let mut threads = Vec::new();
    let mut continuation = None;

    for items in find_all(root, "continuationItems") {
        let Some(items) = items.as_array() else {
            continue;
        };
        for item in items {
            if let Some(h) = item.get("commentsHeaderRenderer") {
                has_header = true;
                let (ct, s, cp, ph) = parse_header(h);
                if count_text.is_none() {
                    count_text = ct;
                }
                if sorts.is_empty() {
                    sorts = s;
                }
                if create_params.is_none() {
                    create_params = cp;
                }
                if composer_placeholder.is_none() {
                    composer_placeholder = ph;
                }
            } else if let Some(t) = item.get("commentThreadRenderer") {
                if let Some(parsed) = parse_thread(t, &entities) {
                    threads.push(parsed);
                }
            } else if let Some(c) = item.get("continuationItemRenderer") {
                continuation = continuation.or_else(|| item_token(c));
            }
        }
    }

    let state = if !threads.is_empty() {
        "ok"
    } else if has_header || !first {
        "empty"
    } else {
        "disabled"
    };

    CommentsPage {
        count_text,
        sorts,
        threads,
        continuation,
        state: state.to_owned(),
        endpoint: endpoint.to_owned(),
        create_params,
        composer_placeholder,
        signed_in,
    }
}

pub(crate) fn parse_comment_replies(root: &Value) -> CommentRepliesPage {
    let entities = Entities::new(root);
    let mut replies = Vec::new();
    let mut continuation = None;

    for items in find_all(root, "continuationItems") {
        let Some(items) = items.as_array() else {
            continue;
        };
        for item in items {
            if let Some(vm) = item.get("commentViewModel") {
                let inner = vm.get("commentViewModel").unwrap_or(vm);
                if let Some(c) = parse_comment_vm(inner, false, &entities) {
                    replies.push(c);
                }
            } else if let Some(cr) = item.get("commentRenderer") {
                if let Some(c) = parse_legacy_comment_renderer(cr, false) {
                    replies.push(c);
                }
            } else if let Some(t) = item.get("commentThreadRenderer") {
                if let Some(thread) = parse_thread(t, &entities) {
                    replies.push(thread.comment);
                    replies.extend(thread.replies);
                }
            } else if let Some(c) = item.get("continuationItemRenderer") {
                continuation = continuation.or_else(|| item_token(c));
            }
        }
    }

    CommentRepliesPage {
        replies,
        continuation,
    }
}

fn parse_written_comment(root: &Value) -> Option<CommentItem> {
    let entities = Entities::new(root);
    if let Some(t) = find_all(root, "commentThreadRenderer").into_iter().next() {
        if let Some(th) = parse_thread(t, &entities) {
            return Some(th.comment);
        }
    }
    if let Some(vm) = find_all(root, "commentViewModel").into_iter().next() {
        let inner = vm.get("commentViewModel").unwrap_or(vm);
        if let Some(c) = parse_comment_vm(inner, false, &entities) {
            return Some(c);
        }
    }
    if let Some(cr) = find_all(root, "commentRenderer").into_iter().next() {
        if let Some(c) = parse_legacy_comment_renderer(cr, false) {
            return Some(c);
        }
    }
    None
}

fn client_context(endpoint: &str, lang: &str) -> Value {
    let hl = if lang.eq_ignore_ascii_case("id") {
        "id"
    } else {
        "en"
    };
    if endpoint == "ytm" {
        json!({
            "client": {
                "clientName": "WEB_REMIX",
                "clientVersion": "1.20250401.01.00",
                "hl": hl,
                "gl": "ID"
            }
        })
    } else {
        json!({
            "client": {
                "clientName": "WEB",
                "clientVersion": "2.20250401.01.00",
                "hl": hl,
                "gl": "ID"
            }
        })
    }
}

fn sapisidhash_for_origin(cookie: &str, origin: &str) -> Option<String> {
    let sapisid = cookie.split(';').find_map(|pair| {
        let (k, v) = pair.trim().split_once('=')?;
        let key = k.trim();
        if key == "SAPISID" || key == "__Secure-3PAPISID" || key == "__Secure-1PAPISID" {
            let val = v.trim();
            if !val.is_empty() {
                return Some(val.to_string());
            }
        }
        None
    })?;
    let ts = std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .ok()?
        .as_secs();
    let payload = format!("{ts} {sapisid} {origin}");
    // Compute SHA-1 (inline, matching ytm_auth)
    let digest = sha1_hex(payload.as_bytes());
    Some(format!("SAPISIDHASH {ts}_{digest}"))
}

fn sha1_hex(data: &[u8]) -> String {
    let mut h0: u32 = 0x67452301;
    let mut h1: u32 = 0xEFCDAB89;
    let mut h2: u32 = 0x98BADCFE;
    let mut h3: u32 = 0x10325476;
    let mut h4: u32 = 0xC3D2E1F0;

    let bit_len = (data.len() as u64).wrapping_mul(8);
    let mut msg = data.to_vec();
    msg.push(0x80);
    while (msg.len() % 64) != 56 {
        msg.push(0);
    }
    msg.extend_from_slice(&bit_len.to_be_bytes());

    for chunk in msg.chunks_exact(64) {
        let mut w = [0u32; 80];
        for i in 0..16 {
            w[i] = u32::from_be_bytes([
                chunk[i * 4],
                chunk[i * 4 + 1],
                chunk[i * 4 + 2],
                chunk[i * 4 + 3],
            ]);
        }
        for i in 16..80 {
            w[i] = (w[i - 3] ^ w[i - 8] ^ w[i - 14] ^ w[i - 16]).rotate_left(1);
        }
        let (mut a, mut b, mut c, mut d, mut e) = (h0, h1, h2, h3, h4);
        for (i, &wi) in w.iter().enumerate() {
            let (f, k) = match i {
                0..=19 => ((b & c) | ((!b) & d), 0x5A827999u32),
                20..=39 => (b ^ c ^ d, 0x6ED9EBA1u32),
                40..=59 => ((b & c) | (b & d) | (c & d), 0x8F1BBCDCu32),
                _ => (b ^ c ^ d, 0xCA62C1D6u32),
            };
            let temp = a
                .rotate_left(5)
                .wrapping_add(f)
                .wrapping_add(e)
                .wrapping_add(k)
                .wrapping_add(wi);
            e = d;
            d = c;
            c = b.rotate_left(30);
            b = a;
            a = temp;
        }
        h0 = h0.wrapping_add(a);
        h1 = h1.wrapping_add(b);
        h2 = h2.wrapping_add(c);
        h3 = h3.wrapping_add(d);
        h4 = h4.wrapping_add(e);
    }
    format!("{h0:08x}{h1:08x}{h2:08x}{h3:08x}{h4:08x}")
}

fn load_active_cookie(store: &crate::Store) -> Option<String> {
    let db = store.0.lock().ok()?;
    crate::ytm_auth::active_cookie(&db)
}

async fn post_innertube(
    endpoint: &str,
    path: &str,
    body: Value,
    cookie: Option<&str>,
) -> Result<Value, String> {
    let (base, origin, client_name) = if endpoint == "ytm" {
        (YTM_API_BASE, "https://music.youtube.com", "67")
    } else {
        (YOUTUBE_API_BASE, "https://www.youtube.com", "1")
    };
    let url = format!("{base}/{path}?prettyPrint=false");

    let mut req = crate::http_client()
        .post(&url)
        .header("Content-Type", "application/json")
        .header("Origin", origin)
        .header("Referer", format!("{origin}/"))
        .header("X-YouTube-Client-Name", client_name);

    if let Some(c) = cookie {
        if let Some(auth) = sapisidhash_for_origin(c, origin) {
            req = req
                .header("Cookie", c)
                .header("Authorization", auth)
                .header("X-Origin", origin)
                .header("X-Goog-AuthUser", "0");
        }
    }

    let resp = req
        .json(&body)
        .send()
        .await
        .map_err(|e| format!("Gagal menghubungi YouTube: {e}"))?;

    if !resp.status().is_success() {
        return Err(format!("Server YouTube menolak ({})", resp.status()));
    }

    resp.json::<Value>()
        .await
        .map_err(|e| format!("Respons komentar tidak valid: {e}"))
}

async fn fetch_initial_for_endpoint(
    endpoint: &str,
    vid: &str,
    hl: &str,
    cookie: Option<&str>,
) -> Option<CommentsPage> {
    let body = if endpoint == "ytm" {
        json!({
            "context": client_context("ytm", hl),
            "videoId": vid,
            "isAudioOnly": true
        })
    } else {
        json!({
            "context": client_context("web", hl),
            "videoId": vid
        })
    };

    let tabs = post_innertube(endpoint, "next", body, cookie).await.ok()?;
    let token = parse_comments_token(&tabs)?;
    let page_json = post_innertube(
        endpoint,
        "next",
        json!({
            "context": client_context(endpoint, hl),
            "continuation": token
        }),
        cookie,
    )
    .await
    .ok()?;

    let page = parse_comments_page(&page_json, true, endpoint, cookie.is_some());
    if page.state != "disabled" {
        Some(page)
    } else {
        None
    }
}

#[tauri::command]
pub async fn get_track_comments(
    video_id: String,
    lang: Option<String>,
    store: tauri::State<'_, crate::Store>,
) -> Result<CommentsPage, String> {
    get_track_comments_core(video_id, lang, &store).await
}

pub(crate) async fn get_track_comments_core(
    video_id: String,
    lang: Option<String>,
    store: &crate::Store,
) -> Result<CommentsPage, String> {
    let vid = video_id.trim();
    if vid.is_empty() || !crate::sources::is_yt_video_id(vid) {
        return Ok(CommentsPage {
            count_text: None,
            sorts: Vec::new(),
            threads: Vec::new(),
            continuation: None,
            state: "disabled".into(),
            endpoint: "web".into(),
            create_params: None,
            composer_placeholder: None,
            signed_in: false,
        });
    }
    let hl = lang.as_deref().unwrap_or("id");
    let cookie = load_active_cookie(&store);

    // Prefer authenticated read when signed into YouTube Music (unlocks create/reply composer!)
    if let Some(ref c) = cookie {
        if let Some(page) = fetch_initial_for_endpoint("ytm", vid, hl, Some(c)).await {
            return Ok(page);
        }
        if let Some(page) = fetch_initial_for_endpoint("web", vid, hl, Some(c)).await {
            return Ok(page);
        }
    }

    // Anonymous fallback
    if let Some(page) = fetch_initial_for_endpoint("ytm", vid, hl, None).await {
        return Ok(page);
    }
    if let Some(page) = fetch_initial_for_endpoint("web", vid, hl, None).await {
        return Ok(page);
    }

    Ok(CommentsPage {
        count_text: None,
        sorts: Vec::new(),
        threads: Vec::new(),
        continuation: None,
        state: "disabled".into(),
        endpoint: "web".into(),
        create_params: None,
        composer_placeholder: None,
        signed_in: cookie.is_some(),
    })
}

#[tauri::command]
pub async fn get_comments_page(
    token: String,
    endpoint: Option<String>,
    lang: Option<String>,
    store: tauri::State<'_, crate::Store>,
) -> Result<CommentsPage, String> {
    get_comments_page_core(token, endpoint, lang, &store).await
}

pub(crate) async fn get_comments_page_core(
    token: String,
    endpoint: Option<String>,
    lang: Option<String>,
    store: &crate::Store,
) -> Result<CommentsPage, String> {
    let ep = if endpoint.as_deref() == Some("ytm") {
        "ytm"
    } else {
        "web"
    };
    let hl = lang.as_deref().unwrap_or("id");
    let cookie = load_active_cookie(&store);
    let page_json = match post_innertube(
        ep,
        "next",
        json!({
            "context": client_context(ep, hl),
            "continuation": token
        }),
        cookie.as_deref(),
    )
    .await
    {
        Ok(v) => v,
        Err(_) if cookie.is_some() => {
            post_innertube(
                ep,
                "next",
                json!({
                    "context": client_context(ep, hl),
                    "continuation": token
                }),
                None,
            )
            .await?
        }
        Err(e) => return Err(e),
    };
    Ok(parse_comments_page(&page_json, false, ep, cookie.is_some()))
}

#[tauri::command]
pub async fn get_comment_replies(
    token: String,
    endpoint: Option<String>,
    lang: Option<String>,
    store: tauri::State<'_, crate::Store>,
) -> Result<CommentRepliesPage, String> {
    get_comment_replies_core(token, endpoint, lang, &store).await
}

pub(crate) async fn get_comment_replies_core(
    token: String,
    endpoint: Option<String>,
    lang: Option<String>,
    store: &crate::Store,
) -> Result<CommentRepliesPage, String> {
    let ep = if endpoint.as_deref() == Some("ytm") {
        "ytm"
    } else {
        "web"
    };
    let hl = lang.as_deref().unwrap_or("id");
    let cookie = load_active_cookie(&store);
    let page_json = match post_innertube(
        ep,
        "next",
        json!({
            "context": client_context(ep, hl),
            "continuation": token
        }),
        cookie.as_deref(),
    )
    .await
    {
        Ok(v) => v,
        Err(_) if cookie.is_some() => {
            post_innertube(
                ep,
                "next",
                json!({
                    "context": client_context(ep, hl),
                    "continuation": token
                }),
                None,
            )
            .await?
        }
        Err(e) => return Err(e),
    };
    Ok(parse_comment_replies(&page_json))
}

#[tauri::command]
pub async fn post_track_comment(
    text: String,
    params: String,
    endpoint: Option<String>,
    lang: Option<String>,
    store: tauri::State<'_, crate::Store>,
) -> Result<CommentItem, String> {
    post_track_comment_core(text, params, endpoint, lang, &store).await
}

pub(crate) async fn post_track_comment_core(
    text: String,
    params: String,
    endpoint: Option<String>,
    lang: Option<String>,
    store: &crate::Store,
) -> Result<CommentItem, String> {
    let body_text = text.trim();
    if body_text.is_empty() {
        return Err("Komentar tidak boleh kosong.".into());
    }
    if body_text.chars().count() > 2000 {
        return Err("Komentar terlalu panjang (maks. 2000 karakter).".into());
    }
    let cookie = load_active_cookie(&store)
        .ok_or_else(|| "Masuk ke akun YouTube Music terlebih dahulu untuk berkomentar.".to_string())?;
    let ep = if endpoint.as_deref() == Some("ytm") {
        "ytm"
    } else {
        "web"
    };
    let hl = lang.as_deref().unwrap_or("id");

    let resp = post_innertube(
        ep,
        "comment/create_comment",
        json!({
            "context": client_context(ep, hl),
            "createCommentParams": params,
            "commentText": body_text
        }),
        Some(&cookie),
    )
    .await?;

    if let Some(created) = parse_written_comment(&resp) {
        return Ok(created);
    }

    // Fallback constructed item if YouTube succeeded with minimal confirmation payload
    let status = crate::ytm_auth::ytm_status_core(store).ok();
    Ok(CommentItem {
        id: format!(
            "local-{}",
            std::time::SystemTime::now()
                .duration_since(std::time::UNIX_EPOCH)
                .map(|d| d.as_millis())
                .unwrap_or(0)
        ),
        text: body_text.to_owned(),
        author: CommentAuthor {
            name: status
                .as_ref()
                .and_then(|s| s.handle.clone().or_else(|| s.name.clone()))
                .unwrap_or_else(|| "Kamu".into()),
            channel_id: None,
            avatar: status.and_then(|s| s.avatar),
            verified: false,
            is_creator: false,
            is_artist: false,
        },
        published: Some("Baru saja".into()),
        like_count: None,
        reply_count: None,
        hearted: false,
        pinned: false,
        reply_params: None,
        reply_placeholder: None,
    })
}

#[tauri::command]
pub async fn post_comment_reply(
    text: String,
    params: String,
    endpoint: Option<String>,
    lang: Option<String>,
    store: tauri::State<'_, crate::Store>,
) -> Result<CommentItem, String> {
    post_comment_reply_core(text, params, endpoint, lang, &store).await
}

pub(crate) async fn post_comment_reply_core(
    text: String,
    params: String,
    endpoint: Option<String>,
    lang: Option<String>,
    store: &crate::Store,
) -> Result<CommentItem, String> {
    let body_text = text.trim();
    if body_text.is_empty() {
        return Err("Balasan tidak boleh kosong.".into());
    }
    if body_text.chars().count() > 2000 {
        return Err("Balasan terlalu panjang (maks. 2000 karakter).".into());
    }
    let cookie = load_active_cookie(&store)
        .ok_or_else(|| "Masuk ke akun YouTube Music terlebih dahulu untuk membalas.".to_string())?;
    let ep = if endpoint.as_deref() == Some("ytm") {
        "ytm"
    } else {
        "web"
    };
    let hl = lang.as_deref().unwrap_or("id");

    let resp = post_innertube(
        ep,
        "comment/create_comment_reply",
        json!({
            "context": client_context(ep, hl),
            "createReplyParams": params,
            "commentText": body_text
        }),
        Some(&cookie),
    )
    .await?;

    if let Some(created) = parse_written_comment(&resp) {
        return Ok(created);
    }

    let status = crate::ytm_auth::ytm_status_core(store).ok();
    Ok(CommentItem {
        id: format!(
            "local-reply-{}",
            std::time::SystemTime::now()
                .duration_since(std::time::UNIX_EPOCH)
                .map(|d| d.as_millis())
                .unwrap_or(0)
        ),
        text: body_text.to_owned(),
        author: CommentAuthor {
            name: status
                .as_ref()
                .and_then(|s| s.handle.clone().or_else(|| s.name.clone()))
                .unwrap_or_else(|| "Kamu".into()),
            channel_id: None,
            avatar: status.and_then(|s| s.avatar),
            verified: false,
            is_creator: false,
            is_artist: false,
        },
        published: Some("Baru saja".into()),
        like_count: None,
        reply_count: None,
        hearted: false,
        pinned: false,
        reply_params: None,
        reply_placeholder: None,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_entity_comment_thread_and_composer() {
        let sample = json!({
            "onResponseReceivedEndpoints": [
                {
                    "reloadContinuationItemsCommand": {
                        "continuationItems": [
                            {
                                "commentsHeaderRenderer": {
                                    "commentsCount": { "runs": [{ "text": "1.2K" }] },
                                    "createRenderer": {
                                        "commentSimpleboxRenderer": {
                                            "placeholderText": { "runs": [{ "text": "Tambahkan komentar..." }] },
                                            "submitButton": {
                                                "buttonRenderer": {
                                                    "serviceEndpoint": {
                                                        "createCommentEndpoint": {
                                                            "createCommentParams": "CREATE_PARAMS_XYZ"
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    },
                                    "sortMenu": {
                                        "sortFilterSubMenuRenderer": {
                                            "subMenuItems": [
                                                {
                                                    "title": "Top",
                                                    "selected": true,
                                                    "continuation": { "reloadContinuationData": { "continuation": "tok-top" } }
                                                }
                                            ]
                                        }
                                    }
                                }
                            },
                            {
                                "commentThreadRenderer": {
                                    "renderingPriority": "RENDERING_PRIORITY_PINNED_COMMENT",
                                    "commentViewModel": {
                                        "commentViewModel": {
                                            "commentKey": "ck-1",
                                            "toolbarStateKey": "ts-1",
                                            "commentId": "c1"
                                        }
                                    }
                                }
                            }
                        ]
                    }
                }
            ],
            "frameworkUpdates": {
                "entityBatchUpdate": {
                    "mutations": [
                        {
                            "entityKey": "ck-1",
                            "payload": {
                                "commentEntityPayload": {
                                    "properties": {
                                        "commentId": "c1",
                                        "content": { "content": "Lagunya mantap banget!" },
                                        "publishedTime": "2 days ago"
                                    },
                                    "author": {
                                        "displayName": "@pendengar",
                                        "channelId": "UC123",
                                        "avatarThumbnailUrl": "https://example.com/a.jpg",
                                        "isVerified": true,
                                        "isCreator": false,
                                        "isArtist": false
                                    },
                                    "toolbar": {
                                        "likeCountNotliked": "420",
                                        "replyCount": "5"
                                    }
                                }
                            }
                        },
                        {
                            "entityKey": "ts-1",
                            "payload": {
                                "engagementToolbarStateEntityPayload": {
                                    "heartState": "TOOLBAR_HEART_STATE_HEARTED"
                                }
                            }
                        }
                    ]
                }
            }
        });

        let page = parse_comments_page(&sample, true, "ytm", true);
        assert_eq!(page.state, "ok");
        assert_eq!(page.create_params.as_deref(), Some("CREATE_PARAMS_XYZ"));
        assert_eq!(page.composer_placeholder.as_deref(), Some("Tambahkan komentar..."));
        assert_eq!(page.threads.len(), 1);
    }
}
