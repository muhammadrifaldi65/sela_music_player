use crate::{
    home,
    library::Track,
    preferences,
    recommendations,
    Store,
};
use rusqlite::{params, Connection, OptionalExtension};
use serde::Serialize;
use serde_json::{json, Value};
use std::{
    collections::{HashMap, HashSet},
    time::{SystemTime, UNIX_EPOCH},
};

#[derive(Clone, Copy, Serialize)]
pub struct RegionInfo {
    pub code: &'static str,
    pub label: &'static str,
    pub label_en: &'static str,
    pub language: &'static str,
}

pub const REGIONS: [RegionInfo; 8] = [
    RegionInfo { code: "ID", label: "Indonesia", label_en: "Indonesia", language: "id" },
    RegionInfo { code: "US", label: "Amerika Serikat", label_en: "United States", language: "en" },
    RegionInfo { code: "JP", label: "Jepang", label_en: "Japan", language: "ja" },
    RegionInfo { code: "KR", label: "Korea Selatan", label_en: "South Korea", language: "ko" },
    RegionInfo { code: "GB", label: "Inggris", label_en: "United Kingdom", language: "en" },
    RegionInfo { code: "MY", label: "Malaysia", label_en: "Malaysia", language: "ms" },
    RegionInfo { code: "SG", label: "Singapura", label_en: "Singapore", language: "en" },
    RegionInfo { code: "AU", label: "Australia", label_en: "Australia", language: "en" },
];

pub const DEFAULT_REGION: &str = "ID";

#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
pub enum Vibe {
    Slow,
    Pop,
    Indie,
    Rnb,
    Rock,
    HipHop,
    Edm,
    Dangdut,
    Kpop,
    Jazz,
}

const ALL_VIBES: [Vibe; 10] = [
    Vibe::Slow,
    Vibe::Pop,
    Vibe::Indie,
    Vibe::Rnb,
    Vibe::Rock,
    Vibe::HipHop,
    Vibe::Edm,
    Vibe::Dangdut,
    Vibe::Kpop,
    Vibe::Jazz,
];

impl Vibe {
    pub fn id(self) -> &'static str {
        match self {
            Vibe::Slow => "slow",
            Vibe::Pop => "pop",
            Vibe::Indie => "indie",
            Vibe::Rnb => "rnb",
            Vibe::Rock => "rock",
            Vibe::HipHop => "hip-hop",
            Vibe::Edm => "edm",
            Vibe::Dangdut => "dangdut",
            Vibe::Kpop => "k-pop",
            Vibe::Jazz => "jazz",
        }
    }

    pub fn label(self) -> &'static str {
        match self {
            Vibe::Slow => "Slow & Ballad",
            Vibe::Pop => "Pop",
            Vibe::Indie => "Indie",
            Vibe::Rnb => "R&B & Soul",
            Vibe::Rock => "Rock",
            Vibe::HipHop => "Hip-Hop & Rap",
            Vibe::Edm => "Electronic & EDM",
            Vibe::Dangdut => "Dangdut & Koplo",
            Vibe::Kpop => "K-Pop",
            Vibe::Jazz => "Jazz & Klasik",
        }
    }

    pub fn from_genre_id(id: &str) -> Option<Self> {
        match id {
            "pop" => Some(Vibe::Pop),
            "rock" | "metal" => Some(Vibe::Rock),
            "indie" => Some(Vibe::Indie),
            "jazz" | "classical" => Some(Vibe::Jazz),
            "rnb" => Some(Vibe::Rnb),
            "hip-hop" => Some(Vibe::HipHop),
            "edm" => Some(Vibe::Edm),
            "dangdut" => Some(Vibe::Dangdut),
            "k-pop" => Some(Vibe::Kpop),
            "reggae" => Some(Vibe::Slow),
            _ => None,
        }
    }

    fn queries_for_region(self, region: &str) -> &'static [&'static str] {
        match (self, region) {
            (Vibe::Slow, "ID") => &[
                "lagu slow galau santai indonesia",
                "lagu ballad akustik sedih indonesia",
                "musik chill malam slow pop indonesia",
            ],
            (Vibe::Slow, "MY") => &[
                "lagu jiwang slow melayu santai",
                "lagu akustik ballad malaysia",
            ],
            (Vibe::Slow, "JP") => &[
                "japanese slow ballad acoustic",
                "j-pop chill mellow night",
            ],
            (Vibe::Slow, "KR") => &[
                "korean slow ballad ost chill",
                "k-indie acoustic mellow",
            ],
            (Vibe::Slow, _) => &[
                "slow ballad chill acoustic songs",
                "mellow late night slow r&b",
                "soft acoustic heartbreak songs",
            ],
            (Vibe::Pop, "ID") => &[
                "pop indonesia terbaru hits",
                "lagu pop hits indonesia populer",
            ],
            (Vibe::Pop, "JP") => &["j-pop hits popular", "japanese pop official"],
            (Vibe::Pop, "KR") => &["korean pop hits", "k-pop chart popular"],
            (Vibe::Pop, "MY") => &["pop melayu malaysia hits", "lagu pop malaysia terbaru"],
            (Vibe::Pop, _) => &["pop hits official audio", "top pop music new"],
            (Vibe::Indie, "ID") => &[
                "musik indie indonesia populer",
                "lagu folk indie senja indonesia",
            ],
            (Vibe::Indie, "JP") => &["japanese indie rock chill", "j-indie city pop"],
            (Vibe::Indie, "KR") => &["korean indie band chill", "k-indie acoustic"],
            (Vibe::Indie, _) => &["indie alternative official audio", "indie folk bedroom pop"],
            (Vibe::Rnb, "ID") => &["r&b indonesia smooth chill", "soul pop indonesia"],
            (Vibe::Rnb, _) => &["smooth r&b soul songs", "neo soul chill vibes"],
            (Vibe::Rock, "ID") => &["band rock indonesia populer", "musik rock alternatif indonesia"],
            (Vibe::Rock, "JP") => &["j-rock anime band official", "japanese rock hits"],
            (Vibe::Rock, _) => &["alternative rock official song", "classic modern rock hits"],
            (Vibe::HipHop, "ID") => &["hip hop rap indonesia terbaru", "rap indonesia populer"],
            (Vibe::HipHop, "KR") => &["k-hiphop korean rap", "k-rap chill beats"],
            (Vibe::HipHop, _) => &["hip hop rap official song", "chill hip hop melodic rap"],
            (Vibe::Edm, "ID") => &["electronic dance remix indonesia", "musik dj chill electronic"],
            (Vibe::Edm, _) => &["electronic chill house music", "melodic edm official audio"],
            (Vibe::Dangdut, _) => &[
                "dangdut koplo terbaru resmi",
                "lagu jawa populer santai",
                "musik dangdut ambyar populer",
            ],
            (Vibe::Kpop, _) => &["k-pop official audio hits", "korean pop new release"],
            (Vibe::Jazz, "ID") => &["jazz indonesia akustik santai", "bossa nova chill indonesia"],
            (Vibe::Jazz, _) => &["smooth jazz cafe chill", "modern jazz instrumental"],
        }
    }
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct VibeShare {
    pub id: String,
    pub label: String,
    pub share: u8,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct DiscoveryProfile {
    pub region: String,
    pub region_label: String,
    pub regions: &'static [RegionInfo],
    pub activity_reset_at: i64,
    pub activity_count: usize,
    pub liked_count: usize,
    pub personalized: bool,
    pub top_vibes: Vec<VibeShare>,
    pub feedback: HashMap<String, i8>,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct DiscoveryFeed {
    pub items: Vec<Track>,
    pub profile: DiscoveryProfile,
    pub core_label: String,
    pub explore_label: String,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub ytm_account: Option<String>,
}

pub fn initialize(db: &Connection) -> rusqlite::Result<()> {
    db.execute_batch(
        "CREATE TABLE IF NOT EXISTS discovery_profile(
            id INTEGER PRIMARY KEY CHECK(id=1),
            region TEXT NOT NULL DEFAULT 'ID',
            activity_reset_at INTEGER NOT NULL DEFAULT 0
        );
        INSERT OR IGNORE INTO discovery_profile(id, region, activity_reset_at) VALUES(1, 'ID', 0);
        CREATE TABLE IF NOT EXISTS track_feedback(
            video_id TEXT PRIMARY KEY,
            signal INTEGER NOT NULL CHECK(signal IN (-1, 1)),
            title TEXT NOT NULL,
            artist TEXT,
            updated_at INTEGER NOT NULL DEFAULT(unixepoch())
        );",
    )
}

fn now_secs() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_secs() as i64)
        .unwrap_or(0)
}

pub fn valid_region(code: &str) -> bool {
    REGIONS.iter().any(|r| r.code == code)
}

pub fn region_info(code: &str) -> RegionInfo {
    REGIONS
        .iter()
        .copied()
        .find(|r| r.code == code)
        .unwrap_or(REGIONS[0])
}

pub fn read_region_and_reset(db: &Connection) -> Result<(String, i64), String> {
    let row: Option<(String, i64)> = db
        .query_row(
            "SELECT region, activity_reset_at FROM discovery_profile WHERE id=1",
            [],
            |r| Ok((r.get(0)?, r.get(1)?)),
        )
        .optional()
        .map_err(|e| e.to_string())?;
    let (region, reset_at) = row.unwrap_or_else(|| (DEFAULT_REGION.to_string(), 0));
    Ok((
        if valid_region(&region) {
            region
        } else {
            DEFAULT_REGION.to_string()
        },
        reset_at.max(0),
    ))
}

fn read_feedback_map(db: &Connection) -> Result<HashMap<String, i8>, String> {
    let mut stmt = db
        .prepare("SELECT video_id, signal FROM track_feedback")
        .map_err(|e| e.to_string())?;
    let rows = stmt
        .query_map([], |r| Ok((r.get::<_, String>(0)?, r.get::<_, i8>(1)?)))
        .map_err(|e| e.to_string())?;
    let mut map = HashMap::new();
    for item in rows {
        let (id, sig) = item.map_err(|e| e.to_string())?;
        map.insert(id, sig);
    }
    Ok(map)
}

/// Infer vibe weights from track title and artist/channel metadata.
pub fn infer_vibes(title: &str, artist: Option<&str>) -> Vec<(Vibe, f64)> {
    let text = format!("{} {}", title, artist.unwrap_or("")).to_lowercase();
    let mut hits: Vec<(Vibe, f64)> = Vec::new();

    let rules: [(Vibe, &[&str]); 10] = [
        (
            Vibe::Slow,
            &[
                "slow", "ballad", "galau", "sedih", "acoustic", "akustik", "unplugged", "chill",
                "lofi", "lo-fi", "ambient", "piano", "senja", "rindu", "patah hati", "kenangan",
                "heartbreak", "soft", "mellow", "sad", "stripped", "sleep", "slowed", "reverb",
                "tulus", "mahalini", "bernadya", "nadin amizah", "fiersa besari", "raisa",
                "yura yunita", "rizky febian", "fabio asher", "lyodra", "tiara andini",
                "adele", "lana del rey", "gigi perez", "billie eilish", "laufey", "sam smith",
                "ed sheeran", "lewis capaldi", "joji",
            ],
        ),
        (
            Vibe::Dangdut,
            &[
                "dangdut", "koplo", "campursari", "jawa", "ambyar", "pantura", "tarling",
                "denny caknan", "happy asmara", "guyon waton", "ndarboy", "ndx", "aftershine",
                "jeyma monica", "gilga sahid", "maulana ardiansyah", "via vallen", "nellakharisma",
            ],
        ),
        (
            Vibe::Kpop,
            &[
                "k-pop", "kpop", "korean", "bts", "blackpink", "newjeans", "aespa", "ive",
                "twice", "stray kids", "seventeen", "jungkook", "jimin", "le sserafim",
                "txt", "enhypen", "babymonster", "illit", "bigbang", "exo", "smtown", "hybe",
            ],
        ),
        (
            Vibe::Indie,
            &[
                "indie", "folk", "alternative", "alt", "bedroom", "shoegaze", "dream pop",
                "hindia", "feast", "payung teduh", "fourtwnty", "banda neira", "efek rumah kaca",
                "suara kayu", "barasuara", "reality club", "pamungkas", "lomba sihir",
                "arctic monkeys", "clairo", "men i trust", "mac demarco", "tame impala",
                "vampire weekend", "the 1975", "cigarettes after sex", "beach house",
            ],
        ),
        (
            Vibe::Rnb,
            &[
                "r&b", "rnb", "soul", "groove", "neo soul", "smooth", "sza", "the weeknd",
                "frank ocean", "daniel caesar", "h.e.r.", "khalid", "brent faiyaz", "niki",
                "rich brian", "afgan", "isayana", "marion jola", "bruno mars", "giveon",
            ],
        ),
        (
            Vibe::Rock,
            &[
                "rock", "metal", "punk", "grunge", "guitar", "heavy", "ac/dc", "metallica",
                "nirvana", "queen", "linkin park", "one ok rock", "sheila on 7", "dewa 19",
                "slank", "peterpan", "noah", "unguu", "padi", "d'masiv", "nina",
                "radiohead", "coldplay", "green day", "foo fighters", "my chemical romance",
            ],
        ),
        (
            Vibe::HipHop,
            &[
                "hip hop", "hip-hop", "rap", "trap", "drill", "freestyle", "cypher", "kendrick",
                "drake", "travis scott", "kanye", "eminem", "j. cole", "playboi carti",
                "21 savage", "metro boomin", "tuan tigabelas", "ramengvrl", "saykoji",
            ],
        ),
        (
            Vibe::Edm,
            &[
                "edm", "remix", "dj ", "house", "techno", "electronic", "synth", "bass",
                "club", "alan walker", "marshmello", "calvin harris", "martin garrix",
                "avicii", "kygo", "illenium", "fred again", "weird genius", "alffy rev",
            ],
        ),
        (
            Vibe::Jazz,
            &[
                "jazz", "bossa", "sax", "blues", "classical", "orchestra", "symphony",
                "violin", "cello", "indra lesmana", "maliq", "d'essentials", "norah jones",
                "frank sinatra", "nat king cole", "chet baker",
            ],
        ),
        (
            Vibe::Pop,
            &[
                "pop", "official", "taylor swift", "sabrina carpenter", "ariana grande",
                "dua lipa", "olivia rodrigo", "justin bieber", "charlie puth", "katy perry",
                "lady gaga", "rossa", "judika", "tiara", "andmesh", "maudy ayunda",
            ],
        ),
    ];

    for (vibe, keywords) in rules {
        let mut score = 0.0f64;
        for kw in keywords {
            if text.contains(kw) {
                score += if vibe == Vibe::Pop && *kw == "official" {
                    0.25
                } else {
                    1.0
                };
            }
        }
        if score > 0.0 {
            hits.push((vibe, score.min(3.0)));
        }
    }
    hits
}

fn extract_topic_tokens(title: &str, artist: Option<&str>) -> Vec<String> {
    let combined = format!("{} {}", title, artist.unwrap_or("")).to_lowercase();
    let mut tokens = Vec::new();
    for raw in combined.split(|c: char| !c.is_alphanumeric()) {
        if raw.len() < 3 || raw.len() > 24 || raw.chars().all(|c| c.is_ascii_digit()) {
            continue;
        }
        if matches!(
            raw,
            "official"
                | "video"
                | "audio"
                | "music"
                | "lyric"
                | "lyrics"
                | "lirik"
                | "feat"
                | "from"
                | "with"
                | "the"
                | "and"
                | "for"
                | "you"
                | "lagu"
                | "full"
                | "album"
                | "version"
                | "topic"
                | "vevo"
                | "channel"
                | "prod"
                | "remix"
        ) {
            continue;
        }
        if !tokens.iter().any(|t: &String| t == raw) {
            tokens.push(raw.to_string());
        }
    }
    tokens
}

struct TasteModel {
    vibe_weights: HashMap<Vibe, f64>,
    artist_weights: HashMap<String, f64>,
    token_weights: HashMap<String, f64>,
    seed_tracks: Vec<(Track, f64)>,
    recent_ids: HashSet<String>,
    disliked_ids: HashSet<String>,
    liked_ids: HashSet<String>,
    feedback_map: HashMap<String, i8>,
    activity_count: usize,
    liked_count: usize,
    personalized: bool,
    dominant: Vibe,
    secondary: Vibe,
    explore_vibe: Vibe,
    top_vibes: Vec<VibeShare>,
}

fn build_taste_model(db: &Connection, reset_at: i64, now: i64, rotation: usize) -> Result<TasteModel, String> {
    let feedback_map = read_feedback_map(db)?;

    // History after reset checkpoint
    let mut stmt = db
        .prepare(
            "SELECT video_id, title, artist, played_at
             FROM history
             WHERE played_at >= ?1
             ORDER BY played_at DESC, id DESC
             LIMIT 400",
        )
        .map_err(|e| e.to_string())?;
    let history_rows = stmt
        .query_map([reset_at], |r| {
            Ok((
                r.get::<_, String>(0)?,
                r.get::<_, String>(1)?,
                r.get::<_, Option<String>>(2)?,
                r.get::<_, i64>(3)?,
            ))
        })
        .map_err(|e| e.to_string())?
        .collect::<Result<Vec<_>, _>>()
        .map_err(|e| e.to_string())?;

    // Feedback tracks (explicit likes / dislikes)
    let mut fb_stmt = db
        .prepare("SELECT video_id, signal, title, artist FROM track_feedback ORDER BY updated_at DESC")
        .map_err(|e| e.to_string())?;
    let fb_rows = fb_stmt
        .query_map([], |r| {
            Ok((
                r.get::<_, String>(0)?,
                r.get::<_, i8>(1)?,
                r.get::<_, String>(2)?,
                r.get::<_, Option<String>>(3)?,
            ))
        })
        .map_err(|e| e.to_string())?
        .collect::<Result<Vec<_>, _>>()
        .map_err(|e| e.to_string())?;

    let liked_count = fb_rows.iter().filter(|f| f.1 > 0).count();
    let activity_count = history_rows.len() + liked_count;
    // After a user-initiated Reset Home, treat Home as default until new listens/likes arrive.
    let reset_default_idle = reset_at > 0 && activity_count == 0;
    let personalized = activity_count > 0;

    let mut vibe_weights: HashMap<Vibe, f64> = ALL_VIBES.iter().map(|&v| (v, 0.05)).collect();
    let mut artist_weights: HashMap<String, f64> = HashMap::new();
    let mut token_weights: HashMap<String, f64> = HashMap::new();
    let mut track_scores: HashMap<String, (Track, f64)> = HashMap::new();
    let mut recent_ids = HashSet::new();
    let mut disliked_ids = HashSet::new();
    let mut liked_ids = HashSet::new();

    // Baseline genre preferences selected by user
    for genre_id in preferences::selected(db) {
        if let Some(vibe) = Vibe::from_genre_id(&genre_id) {
            *vibe_weights.entry(vibe).or_insert(0.0) += if personalized { 1.1 } else { 2.5 };
        }
    }

    // Include saved playlists if we aren't sitting idle right after a Reset Home
    if !reset_default_idle {
        let mut pl_stmt = db
            .prepare("SELECT video_id, title, channel FROM playlist_entries ORDER BY id DESC LIMIT 200")
            .map_err(|e| e.to_string())?;
        let pl_rows = pl_stmt
            .query_map([], |r| {
                Ok((
                    r.get::<_, String>(0)?,
                    r.get::<_, String>(1)?,
                    r.get::<_, Option<String>>(2)?,
                ))
            })
            .map_err(|e| e.to_string())?
            .collect::<Result<Vec<_>, _>>()
            .map_err(|e| e.to_string())?;

        for (idx, (id, title, channel)) in pl_rows.into_iter().enumerate() {
            let weight = if personalized { 1.6 } else { 0.8 } * (1.0 / (1.0 + idx as f64 * 0.02));
            for (vibe, hit) in infer_vibes(&title, channel.as_deref()) {
                *vibe_weights.entry(vibe).or_insert(0.0) += weight * hit;
            }
            if let Some(ch) = channel.as_deref() {
                let norm = recommendations::artist(ch);
                if !norm.is_empty() {
                    *artist_weights.entry(norm).or_insert(0.0) += weight * 0.8;
                }
            }
            track_scores
                .entry(id.clone())
                .and_modify(|e| e.1 += weight * 0.8)
                .or_insert_with(|| {
                    (
                        Track {
                            id,
                            title,
                            channel,
                        },
                        weight * 0.8,
                    )
                });
        }
    }

    // Exponential time-decay learning over listening history
    for (idx, (id, title, artist, played_at)) in history_rows.iter().enumerate() {
        if idx < 8 {
            recent_ids.insert(id.clone());
        }
        let age_days = ((now - *played_at).max(0) as f64) / 86_400.0;
        let decay = 1.0 + 3.0 * (-age_days / 10.0).exp();
        for (vibe, hit) in infer_vibes(title, artist.as_deref()) {
            *vibe_weights.entry(vibe).or_insert(0.0) += decay * hit;
        }
        for tok in extract_topic_tokens(title, artist.as_deref()) {
            *token_weights.entry(tok).or_insert(0.0) += decay * 0.45;
        }
        if let Some(ch) = artist.as_deref() {
            let norm = recommendations::artist(ch);
            if !norm.is_empty() {
                *artist_weights.entry(norm).or_insert(0.0) += decay * 1.3;
            }
        }
        track_scores
            .entry(id.clone())
            .and_modify(|e| e.1 += decay)
            .or_insert_with(|| {
                (
                    Track {
                        id: id.clone(),
                        title: title.clone(),
                        channel: artist.clone(),
                    },
                    decay,
                )
            });
    }

    // Explicit like / dislike signals (strongest YouTube-style ML taste feedback)
    for (id, signal, title, artist) in fb_rows {
        if signal > 0 {
            liked_ids.insert(id.clone());
            for (vibe, hit) in infer_vibes(&title, artist.as_deref()) {
                *vibe_weights.entry(vibe).or_insert(0.0) += 6.0 * hit;
            }
            for tok in extract_topic_tokens(&title, artist.as_deref()) {
                *token_weights.entry(tok).or_insert(0.0) += 2.2;
            }
            if let Some(ch) = artist.as_deref() {
                let norm = recommendations::artist(ch);
                if !norm.is_empty() {
                    *artist_weights.entry(norm).or_insert(0.0) += 5.0;
                }
            }
            track_scores
                .entry(id.clone())
                .and_modify(|e| e.1 += 7.5)
                .or_insert_with(|| (Track { id, title, channel: artist }, 7.5));
        } else {
            disliked_ids.insert(id.clone());
            for (vibe, hit) in infer_vibes(&title, artist.as_deref()) {
                let entry = vibe_weights.entry(vibe).or_insert(0.0);
                *entry = (*entry - 2.6 * hit).max(0.02);
            }
            for tok in extract_topic_tokens(&title, artist.as_deref()) {
                *token_weights.entry(tok).or_insert(0.0) -= 1.8;
            }
            if let Some(ch) = artist.as_deref() {
                let norm = recommendations::artist(ch);
                if !norm.is_empty() {
                    *artist_weights.entry(norm).or_insert(0.0) -= 5.5;
                }
            }
            track_scores.remove(&id);
        }
    }

    let mut ranked_vibes: Vec<(Vibe, f64)> = vibe_weights.iter().map(|(&v, &w)| (v, w)).collect();
    ranked_vibes.sort_by(|a, b| b.1.total_cmp(&a.1));

    let dominant = ranked_vibes.first().map(|v| v.0).unwrap_or(Vibe::Pop);
    let secondary = ranked_vibes.get(1).map(|v| v.0).unwrap_or(Vibe::Indie);

    // Choose a rotating contrasting/adjacent exploration vibe outside the top 1 (and ideally outside top 2 when diverse)
    let explore_pool: Vec<Vibe> = ranked_vibes
        .iter()
        .skip(2)
        .take(5)
        .map(|v| v.0)
        .collect();
    let explore_vibe = if explore_pool.is_empty() {
        secondary
    } else {
        explore_pool[rotation % explore_pool.len()]
    };

    let top_sum: f64 = ranked_vibes.iter().take(4).map(|v| v.1.max(0.0)).sum::<f64>().max(0.001);
    let top_vibes = ranked_vibes
        .iter()
        .take(3)
        .filter(|v| v.1 > 0.1)
        .map(|(vibe, weight)| VibeShare {
            id: vibe.id().to_string(),
            label: vibe.label().to_string(),
            share: (((weight / top_sum) * 100.0).round() as i64).clamp(1, 99) as u8,
        })
        .collect();

    let mut seed_tracks: Vec<(Track, f64)> = track_scores
        .into_values()
        .filter(|(t, _)| !disliked_ids.contains(&t.id))
        .collect();
    seed_tracks.sort_by(|a, b| b.1.total_cmp(&a.1));

    Ok(TasteModel {
        vibe_weights,
        artist_weights,
        token_weights,
        seed_tracks,
        recent_ids,
        disliked_ids,
        liked_ids,
        feedback_map,
        activity_count,
        liked_count,
        personalized,
        dominant,
        secondary,
        explore_vibe,
        top_vibes,
    })
}

async fn search_regional_songs(
    client: &reqwest::Client,
    query: &str,
    region: &str,
    limit: usize,
) -> Vec<Track> {
    let Ok(response) = client
        .post("https://music.youtube.com/youtubei/v1/search?prettyPrint=false")
        .json(&json!({
            "context": {
                "client": {
                    "clientName": "WEB_REMIX",
                    "clientVersion": "1.20261012.01.00",
                    "hl": "en",
                    "gl": region
                }
            },
            "query": query,
            "params": "EgWKAQIIAWoKEAkQBRAKEAMQBA%3D%3D"
        }))
        .send()
        .await
    else {
        return Vec::new();
    };
    let Ok(ok) = response.error_for_status() else {
        return Vec::new();
    };
    let Ok(value) = ok.json::<Value>().await else {
        return Vec::new();
    };
    let Some(sections) = value
        .pointer("/contents/tabbedSearchResultsRenderer/tabs/0/tabRenderer/content/sectionListRenderer/contents")
        .and_then(Value::as_array)
    else {
        return Vec::new();
    };
    let mut tracks = Vec::new();
    for section in sections {
        if let Some(items) = section
            .pointer("/musicShelfRenderer/contents")
            .and_then(Value::as_array)
        {
            home::append_tracks_into(items, &mut tracks, limit);
        }
    }
    tracks
}

#[derive(Clone, Copy, PartialEq, Eq)]
enum CandidateBucket {
    Core,
    Explore,
    Regional,
}

struct Candidate {
    track: Track,
    score: f64,
}

fn stable_jitter(id: &str, rotation: usize) -> f64 {
    let mut hash: u64 = 14695981039346656037 ^ (rotation as u64).wrapping_mul(1099511628211);
    for b in id.bytes() {
        hash ^= b as u64;
        hash = hash.wrapping_mul(1099511628211);
    }
    (hash % 1000) as f64 / 1000.0
}

fn score_and_mix_candidates(
    model: &TasteModel,
    core_pool: Vec<(Track, f64)>,
    explore_pool: Vec<Track>,
    regional_pool: Vec<Track>,
    rotation: usize,
    limit: usize,
) -> Vec<Track> {
    let mut seen_ids = HashSet::new();
    let mut seen_titles = HashSet::new();
    let mut scored_core = Vec::new();
    let mut scored_explore = Vec::new();
    let mut scored_regional = Vec::new();

    let norm_artist = |track: &Track| -> String {
        let a = track.channel.as_deref().unwrap_or("");
        recommendations::artist(a)
    };

    let mut accept = |track: &Track| -> bool {
        if model.disliked_ids.contains(&track.id) {
            return false;
        }
        if !seen_ids.insert(track.id.clone()) {
            return false;
        }
        let (_, song_key) = recommendations::identity(track);
        if !song_key.is_empty() && !seen_titles.insert(song_key) {
            return false;
        }
        true
    };

    for (track, source_prior) in core_pool {
        if !accept(&track) {
            continue;
        }
        let vibes = infer_vibes(&track.title, track.channel.as_deref());
        let vibe_score: f64 = vibes
            .iter()
            .map(|(v, h)| model.vibe_weights.get(v).copied().unwrap_or(0.0) * h)
            .sum();
        let artist_key = norm_artist(&track);
        let artist_score = model.artist_weights.get(&artist_key).copied().unwrap_or(0.0);
        let topic_score: f64 = extract_topic_tokens(&track.title, track.channel.as_deref())
            .into_iter()
            .map(|tok| model.token_weights.get(&tok).copied().unwrap_or(0.0))
            .sum::<f64>()
            .clamp(-4.0, 8.0);
        let penalty = if model.recent_ids.contains(&track.id) {
            4.5
        } else {
            0.0
        };
        let liked_boost = if model.liked_ids.contains(&track.id) {
            1.4
        } else {
            0.0
        };
        let score = source_prior
            + vibe_score * 1.4
            + artist_score * 1.25
            + topic_score * 0.75
            + liked_boost
            + stable_jitter(&track.id, rotation) * 1.4
            - penalty;
        scored_core.push(Candidate {
            track,
            score,
        });
    }

    for track in explore_pool {
        if !accept(&track) {
            continue;
        }
        let artist_key = norm_artist(&track);
        let artist_score = model.artist_weights.get(&artist_key).copied().unwrap_or(0.0);
        let novelty = if model.recent_ids.contains(&track.id) {
            -4.0
        } else {
            2.0
        };
        let score = 2.5
            + novelty
            + artist_score * 0.4
            + stable_jitter(&track.id, rotation + 7) * 1.8;
        scored_explore.push(Candidate {
            track,
            score,
        });
    }

    for (idx, track) in regional_pool.into_iter().enumerate() {
        if !accept(&track) {
            continue;
        }
        let vibes = infer_vibes(&track.title, track.channel.as_deref());
        let vibe_score: f64 = vibes
            .iter()
            .map(|(v, h)| model.vibe_weights.get(v).copied().unwrap_or(0.0) * h)
            .sum();
        let novelty = if model.recent_ids.contains(&track.id) {
            -4.0
        } else {
            1.6
        };
        let rank_prior = (20usize.saturating_sub(idx)) as f64 * 0.12;
        let score = 1.5
            + rank_prior
            + novelty
            + vibe_score * 0.6
            + stable_jitter(&track.id, rotation + 13) * 1.6;
        scored_regional.push(Candidate {
            track,
            score,
        });
    }

    scored_core.sort_by(|a, b| b.score.total_cmp(&a.score));
    scored_explore.sort_by(|a, b| b.score.total_cmp(&a.score));
    scored_regional.sort_by(|a, b| b.score.total_cmp(&a.score));

    // Blend ratio: 70% core taste (7 of 10 slots), 20% cross-genre serendipity (2 of 10 slots), 10% regional hit (1 of 10 slots)
    let mut artist_counts: HashMap<String, usize> = HashMap::new();
    let mut out = Vec::with_capacity(limit);
    let mut i_core = 0usize;
    let mut i_exp = 0usize;
    let mut i_reg = 0usize;

    let take_next = |list: &[Candidate],
                     cursor: &mut usize,
                     artist_counts: &mut HashMap<String, usize>|
     -> Option<Track> {
        while *cursor < list.len() {
            let cand = &list[*cursor];
            *cursor += 1;
            let key = norm_artist(&cand.track);
            let count = if key.is_empty() {
                0
            } else {
                *artist_counts.get(&key).unwrap_or(&0)
            };
            if count >= 2 {
                continue;
            }
            if !key.is_empty() {
                *artist_counts.entry(key).or_insert(0) += 1;
            }
            return Some(cand.track.clone());
        }
        None
    };

    let pattern = [
        CandidateBucket::Core,
        CandidateBucket::Core,
        CandidateBucket::Core,
        CandidateBucket::Explore,
        CandidateBucket::Core,
        CandidateBucket::Core,
        CandidateBucket::Regional,
        CandidateBucket::Core,
        CandidateBucket::Core,
        CandidateBucket::Explore,
    ];

    let mut step = 0usize;
    while out.len() < limit && (i_core < scored_core.len() || i_exp < scored_explore.len() || i_reg < scored_regional.len()) {
        let slot = pattern[step % pattern.len()];
        step += 1;
        let picked = match slot {
            CandidateBucket::Core => take_next(&scored_core, &mut i_core, &mut artist_counts)
                .or_else(|| take_next(&scored_explore, &mut i_exp, &mut artist_counts))
                .or_else(|| take_next(&scored_regional, &mut i_reg, &mut artist_counts)),
            CandidateBucket::Explore => take_next(&scored_explore, &mut i_exp, &mut artist_counts)
                .or_else(|| take_next(&scored_core, &mut i_core, &mut artist_counts))
                .or_else(|| take_next(&scored_regional, &mut i_reg, &mut artist_counts)),
            CandidateBucket::Regional => take_next(&scored_regional, &mut i_reg, &mut artist_counts)
                .or_else(|| take_next(&scored_core, &mut i_core, &mut artist_counts))
                .or_else(|| take_next(&scored_explore, &mut i_exp, &mut artist_counts)),
        };
        if let Some(track) = picked {
            out.push(track);
        } else {
            break;
        }
    }

    out
}

fn to_profile(region: &str, reset_at: i64, model: TasteModel) -> DiscoveryProfile {
    let info = region_info(region);
    DiscoveryProfile {
        region: info.code.to_string(),
        region_label: info.label.to_string(),
        regions: &REGIONS,
        activity_reset_at: reset_at,
        activity_count: model.activity_count,
        liked_count: model.liked_count,
        personalized: model.personalized,
        top_vibes: model.top_vibes,
        feedback: model.feedback_map,
    }
}

#[tauri::command]
pub fn get_discovery_profile(store: tauri::State<Store>) -> Result<DiscoveryProfile, String> {
    get_discovery_profile_core(&store)
}

pub(crate) fn get_discovery_profile_core(store: &Store) -> Result<DiscoveryProfile, String> {
    let db = store.0.lock().map_err(|e| e.to_string())?;
    let (region, reset_at) = read_region_and_reset(&db)?;
    let model = build_taste_model(&db, reset_at, now_secs(), 0)?;
    Ok(to_profile(&region, reset_at, model))
}

#[tauri::command]
pub fn set_discovery_region(
    region: String,
    store: tauri::State<Store>,
) -> Result<DiscoveryProfile, String> {
    set_discovery_region_core(region, &store)
}

pub(crate) fn set_discovery_region_core(
    region: String,
    store: &Store,
) -> Result<DiscoveryProfile, String> {
    let code = region.trim().to_ascii_uppercase();
    if !valid_region(&code) {
        return Err("Negara tidak didukung.".into());
    }
    let db = store.0.lock().map_err(|e| e.to_string())?;
    db.execute(
        "INSERT INTO discovery_profile(id, region, activity_reset_at) VALUES(1, ?1, 0)
         ON CONFLICT(id) DO UPDATE SET region=excluded.region",
        [&code],
    )
    .map_err(|e| e.to_string())?;
    let (_, reset_at) = read_region_and_reset(&db)?;
    let model = build_taste_model(&db, reset_at, now_secs(), 0)?;
    Ok(to_profile(&code, reset_at, model))
}

#[tauri::command]
pub fn submit_track_feedback(
    track: Track,
    signal: i8,
    store: tauri::State<Store>,
) -> Result<DiscoveryProfile, String> {
    submit_track_feedback_core(track, signal, &store)
}

pub(crate) fn submit_track_feedback_core(
    track: Track,
    signal: i8,
    store: &Store,
) -> Result<DiscoveryProfile, String> {
    if !matches!(signal, -1 | 0 | 1) {
        return Err("Sinyal umpan balik tidak valid.".into());
    }
    if !crate::sources::valid_track_id(&track.id) {
        return Err("ID lagu tidak valid.".into());
    }
    let db = store.0.lock().map_err(|e| e.to_string())?;
    if signal == 0 {
        db.execute("DELETE FROM track_feedback WHERE video_id=?1", [&track.id])
            .map_err(|e| e.to_string())?;
    } else {
        db.execute(
            "INSERT INTO track_feedback(video_id, signal, title, artist, updated_at)
             VALUES(?1, ?2, ?3, ?4, unixepoch())
             ON CONFLICT(video_id) DO UPDATE SET
                signal=excluded.signal,
                title=excluded.title,
                artist=excluded.artist,
                updated_at=unixepoch()",
            params![track.id, signal, track.title, track.channel],
        )
        .map_err(|e| e.to_string())?;
    }
    let (region, reset_at) = read_region_and_reset(&db)?;
    if crate::sources::is_yt_video_id(&track.id) {
        if let Some(cookie) = crate::ytm_auth::active_cookie(&db) {
            let vid = track.id.clone();
            let fut = async move {
                crate::ytm_auth::push_feedback(&cookie, &vid, signal).await;
            };
            if let Ok(handle) = tokio::runtime::Handle::try_current() {
                handle.spawn(fut);
            } else {
                tauri::async_runtime::spawn(fut);
            }
        }
    }
    let model = build_taste_model(&db, reset_at, now_secs(), 0)?;
    Ok(to_profile(&region, reset_at, model))
}

#[tauri::command]
pub fn reset_home_activity(store: tauri::State<Store>) -> Result<DiscoveryProfile, String> {
    reset_home_activity_core(&store)
}

pub(crate) fn reset_home_activity_core(store: &Store) -> Result<DiscoveryProfile, String> {
    let mut db = store.0.lock().map_err(|e| e.to_string())?;
    let now = now_secs().max(1);
    let tx = db.transaction().map_err(|e| e.to_string())?;
    tx.execute("DELETE FROM track_feedback", [])
        .map_err(|e| e.to_string())?;
    tx.execute(
        "INSERT INTO discovery_profile(id, region, activity_reset_at) VALUES(1, ?1, ?2)
         ON CONFLICT(id) DO UPDATE SET region=excluded.region, activity_reset_at=excluded.activity_reset_at",
        params![DEFAULT_REGION, now],
    )
    .map_err(|e| e.to_string())?;
    tx.commit().map_err(|e| e.to_string())?;
    let model = build_taste_model(&db, now, now, 0)?;
    Ok(to_profile(DEFAULT_REGION, now, model))
}

#[tauri::command]
pub async fn discovery_feed(
    rotation: Option<usize>,
    store: tauri::State<'_, Store>,
) -> Result<DiscoveryFeed, String> {
    discovery_feed_core(rotation, &store).await
}

pub(crate) async fn discovery_feed_core(
    rotation: Option<usize>,
    store: &Store,
) -> Result<DiscoveryFeed, String> {
    let rot = rotation.unwrap_or(0);
    let (region, reset_at, model, selected_genres, ytm_creds) = {
        let db = store.0.lock().map_err(|e| e.to_string())?;
        let (region, reset_at) = read_region_and_reset(&db)?;
        let model = build_taste_model(&db, reset_at, now_secs(), rot)?;
        let genres = preferences::selected(&db);
        let creds = crate::ytm_auth::active_cookie(&db)
            .map(|c| (c, crate::ytm_auth::active_account_name(&db)));
        (region, reset_at, model, genres, creds)
    };

    // When signed into a YouTube Music account, power FYP directly from the user's real YT Music Home algorithm!
    if let Some((ref cookie, ref account_name)) = ytm_creds {
        if let Ok(ytm_home) = crate::ytm_auth::fetch_personalized_home(cookie, &region).await {
            let mut merged: Vec<Track> = Vec::new();
            let mut seen = HashSet::new();
            let push_unique = |list: Vec<Track>, out: &mut Vec<Track>, seen: &mut HashSet<String>| {
                for t in list {
                    if seen.insert(t.id.clone()) {
                        out.push(t);
                    }
                }
            };
            push_unique(ytm_home.quick_picks, &mut merged, &mut seen);
            for (_, shelf_tracks) in ytm_home.shelves {
                push_unique(shelf_tracks, &mut merged, &mut seen);
            }
            push_unique(ytm_home.listen_again, &mut merged, &mut seen);
            if merged.len() < 18 {
                if let Some(seed) = merged.first().map(|t| t.id.clone()) {
                    let auth = crate::ytm_auth::sapisidhash_header(cookie);
                    if let Ok(radio_tracks) = recommendations::radio_with_auth(
                        &seed,
                        &region,
                        Some(cookie.as_str()),
                        auth.as_deref(),
                    )
                    .await
                    {
                        push_unique(radio_tracks, &mut merged, &mut seen);
                    }
                }
            }
            let filtered = if let Ok(db) = store.0.lock() {
                crate::blocked::filter_tracks(&db, merged)
            } else {
                merged
            };
            if !filtered.is_empty() {
                let mut items = filtered;
                if rot > 0 && items.len() > 6 {
                    let shift = (rot * 4) % items.len();
                    items.rotate_left(shift);
                }
                items.truncate(24);
                let acc_label = account_name
                    .clone()
                    .unwrap_or_else(|| "YouTube Music".to_string());
                let profile = to_profile(&region, reset_at, model);
                return Ok(DiscoveryFeed {
                    items,
                    profile,
                    core_label: "YouTube Music".into(),
                    explore_label: acc_label.clone(),
                    ytm_account: Some(acc_label),
                });
            }
        }
    }
    let _ = ytm_creds;

    let client = reqwest::Client::builder()
        .timeout(std::time::Duration::from_secs(10))
        .user_agent("Mozilla/5.0")
        .build()
        .map_err(|e| e.to_string())?;

    let core_queries = model.dominant.queries_for_region(&region);
    let core_query = core_queries[rot % core_queries.len()];

    let secondary_queries = model.secondary.queries_for_region(&region);
    let secondary_query = secondary_queries[(rot + 1) % secondary_queries.len()];

    let explore_queries = model.explore_vibe.queries_for_region(&region);
    let explore_query = explore_queries[rot % explore_queries.len()];

    // Pick up to 2 rotated YouTube seed tracks from actual user listens/likes for Watch-Next Radio expansion
    let yt_seeds: Vec<&str> = model
        .seed_tracks
        .iter()
        .map(|(t, _)| t.id.as_str())
        .filter(|id| {
            id.len() == 11
                && id
                    .bytes()
                    .all(|b| b.is_ascii_alphanumeric() || b == b'_' || b == b'-')
        })
        .take(6)
        .collect();
    let mut seed_ids: Vec<String> = Vec::new();
    if model.personalized && !yt_seeds.is_empty() {
        let pool_len = yt_seeds.len();
        let first = rot % pool_len;
        seed_ids.push(yt_seeds[first].to_string());
        if pool_len > 1 {
            let second = (rot + 1) % pool_len;
            if yt_seeds[second] != seed_ids[0] {
                seed_ids.push(yt_seeds[second].to_string());
            }
        }
    }

    // Extra baseline genre query when not yet personalized
    let fallback_genre_query = if !model.personalized && !selected_genres.is_empty() {
        let gid = &selected_genres[rot % selected_genres.len()];
        preferences::genre_query(gid).map(|(_, q)| q)
    } else {
        None
    };

    let region_r0 = region.clone();
    let seed_r0 = seed_ids.first().cloned();
    let radio_task_0 = tokio::spawn(async move {
        match seed_r0 {
            Some(id) => recommendations::radio_in(&id, &region_r0).await.unwrap_or_default(),
            None => Vec::new(),
        }
    });

    let region_r1 = region.clone();
    let seed_r1 = seed_ids.get(1).cloned();
    let radio_task_1 = tokio::spawn(async move {
        match seed_r1 {
            Some(id) => recommendations::radio_in(&id, &region_r1).await.unwrap_or_default(),
            None => Vec::new(),
        }
    });

    let c_core = client.clone();
    let reg_core = region.clone();
    let q_core = core_query.to_string();
    let core_task = tokio::spawn(async move {
        search_regional_songs(&c_core, &q_core, &reg_core, 18).await
    });

    let c_sec = client.clone();
    let reg_sec = region.clone();
    let q_sec = fallback_genre_query.unwrap_or(secondary_query).to_string();
    let secondary_task = tokio::spawn(async move {
        search_regional_songs(&c_sec, &q_sec, &reg_sec, 14).await
    });

    let c_exp = client.clone();
    let reg_exp = region.clone();
    let q_exp = explore_query.to_string();
    let explore_task = tokio::spawn(async move {
        search_regional_songs(&c_exp, &q_exp, &reg_exp, 14).await
    });

    let c_reg = client;
    let reg_reg = region.clone();
    let regional_task = tokio::spawn(async move {
        home::regional_trending_tracks(&c_reg, &reg_reg).await
    });

    let radio_0 = radio_task_0.await.unwrap_or_default();
    let radio_1 = radio_task_1.await.unwrap_or_default();
    let core_search = core_task.await.unwrap_or_default();
    let secondary_search = secondary_task.await.unwrap_or_default();
    let explore_search = explore_task.await.unwrap_or_default();
    let regional_chart = regional_task.await.unwrap_or_default();

    let mut core_pool: Vec<(Track, f64)> = Vec::new();
    for (idx, t) in radio_0.into_iter().enumerate() {
        // Tracks directly from user's top song radio carry strong vibe similarity
        core_pool.push((t, 4.2 - (idx as f64 * 0.08).min(2.0)));
    }
    for (idx, t) in radio_1.into_iter().enumerate() {
        core_pool.push((t, 3.6 - (idx as f64 * 0.08).min(2.0)));
    }
    for (idx, t) in core_search.into_iter().enumerate() {
        core_pool.push((t, 3.3 - (idx as f64 * 0.08).min(1.8)));
    }
    for (idx, t) in secondary_search.into_iter().enumerate() {
        core_pool.push((t, 2.2 - (idx as f64 * 0.08).min(1.5)));
    }

    let items = score_and_mix_candidates(
        &model,
        core_pool,
        explore_search,
        regional_chart,
        rot,
        24,
    );
    let items = if let Ok(db) = store.0.lock() {
        crate::blocked::filter_tracks(&db, items)
    } else {
        items
    };

    let core_label = model.dominant.label().to_string();
    let explore_label = model.explore_vibe.label().to_string();
    let profile = to_profile(&region, reset_at, model);

    Ok(DiscoveryFeed {
        items,
        profile,
        core_label,
        explore_label,
        ytm_account: None,
    })
}

pub fn read_liked_tracks(db: &Connection) -> Result<Vec<Track>, String> {
    let mut stmt = db
        .prepare(
            "SELECT video_id, title, artist
             FROM track_feedback
             WHERE signal = 1
             ORDER BY updated_at DESC, rowid DESC",
        )
        .map_err(|e| e.to_string())?;
    let rows = stmt
        .query_map([], |r| {
            Ok(Track {
                id: r.get(0)?,
                title: r.get(1)?,
                channel: r.get(2)?,
            })
        })
        .map_err(|e| e.to_string())?;
    rows.collect::<Result<Vec<_>, _>>().map_err(|e| e.to_string())
}

#[tauri::command]
pub fn liked_tracks(store: tauri::State<Store>) -> Result<Vec<Track>, String> {
    let db = store.0.lock().map_err(|e| e.to_string())?;
    read_liked_tracks(&db)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::{history, library, preferences};

    #[test]
    fn slow_listening_activity_learns_slow_core_with_cross_genre_mix_and_resets_cleanly() {
        let db = Connection::open_in_memory().unwrap();
        db.execute_batch("CREATE TABLE playlists(id INTEGER PRIMARY KEY, name TEXT NOT NULL);")
            .unwrap();
        library::initialize(&db).unwrap();
        history::initialize(&db).unwrap();
        preferences::initialize(&db).unwrap();
        initialize(&db).unwrap();

        let now = 1_800_000_000i64;
        // User plays multiple slow / galau / acoustic songs recently
        for (idx, (vid, title, artist)) in [
            ("slowAAAAAAA", "Tulus - Hati-Hati di Jalan (Slow Acoustic)", "Tulus"),
            ("slowBBBBBBB", "Mahalini - Sial (Lagu Galau Akustik)", "Mahalini"),
            ("slowCCCCCCC", "Lagu Slow Santai Malam", "Nadin Amizah"),
            ("slowDDDDDDD", "Acoustic Heartbreak Ballad", "Bernadya"),
        ]
        .into_iter()
        .enumerate()
        {
            db.execute(
                "INSERT INTO history(session, video_id, title, artist, played_at) VALUES(?1,?2,?3,?4,?5)",
                params![format!("s-{idx}"), vid, title, artist, now - idx as i64 * 600],
            )
            .unwrap();
        }

        let model = build_taste_model(&db, 0, now, 0).unwrap();
        assert!(model.personalized);
        assert_eq!(model.dominant, Vibe::Slow);
        assert_ne!(model.explore_vibe, Vibe::Slow);

        // Verify 70/20/10 mixer keeps slow core dominant while still including explore & regional
        let core_pool = (0..12)
            .map(|i| {
                (
                    Track {
                        id: format!("coreTrack{i:02}"),
                        title: format!("Slow Acoustic Ballad #{i}"),
                        channel: Some(format!("Slow Artist {}", i % 8)),
                    },
                    4.0,
                )
            })
            .collect();
        let explore_pool = (0..6)
            .map(|i| Track {
                id: format!("explTrack{i:02}"),
                title: format!("Upbeat Indie Funk #{i}"),
                channel: Some(format!("Indie Artist {i}")),
            })
            .collect();
        let regional_pool = (0..6)
            .map(|i| Track {
                id: format!("regnTrack{i:02}"),
                title: format!("Trending Hit #{i}"),
                channel: Some(format!("Regional Artist {i}")),
            })
            .collect();

        let mixed = score_and_mix_candidates(&model, core_pool, explore_pool, regional_pool, 0, 20);
        assert_eq!(mixed.len(), 20);
        let core_count = mixed.iter().filter(|t| t.id.starts_with("coreTrack")).count();
        let explore_count = mixed.iter().filter(|t| t.id.starts_with("explTrack")).count();
        let regional_count = mixed.iter().filter(|t| t.id.starts_with("regnTrack")).count();
        assert!(core_count >= 12 && core_count > explore_count);
        assert!(explore_count >= 2);
        assert!(regional_count >= 2);

        // Dislike excludes track permanently until reset
        db.execute(
            "INSERT INTO track_feedback(video_id, signal, title, artist) VALUES('explTrack00', -1, 'X', 'Y')",
            [],
        )
        .unwrap();
        let after_dislike = build_taste_model(&db, 0, now, 0).unwrap();
        assert!(after_dislike.disliked_ids.contains("explTrack00"));

        // Reset Home puts reset_at checkpoint in place and clears feedback & resets region to ID
        db.execute("UPDATE discovery_profile SET region='US' WHERE id=1", [])
            .unwrap();
        db.execute("DELETE FROM track_feedback", []).unwrap();
        db.execute(
            "UPDATE discovery_profile SET region='ID', activity_reset_at=?1 WHERE id=1",
            [now + 1],
        )
        .unwrap();
        let (region, reset_at) = read_region_and_reset(&db).unwrap();
        assert_eq!(region, "ID");
        assert_eq!(reset_at, now + 1);
        let reset_model = build_taste_model(&db, reset_at, now + 2, 0).unwrap();
        assert!(!reset_model.personalized);
        assert_eq!(reset_model.activity_count, 0);
        assert!(reset_model.disliked_ids.is_empty());
    }
}
