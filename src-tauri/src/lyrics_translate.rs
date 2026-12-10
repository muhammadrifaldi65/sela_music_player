use serde::Serialize;
use serde_json::Value;
use std::collections::HashMap;
use std::sync::{Mutex, OnceLock};

#[derive(Clone, Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct TranslatedLine {
    pub original: String,
    pub translated: String,
    pub romanized: Option<String>,
}

static CACHE: OnceLock<Mutex<HashMap<String, Vec<TranslatedLine>>>> = OnceLock::new();

fn cache() -> &'static Mutex<HashMap<String, Vec<TranslatedLine>>> {
    CACHE.get_or_init(|| Mutex::new(HashMap::new()))
}

fn has_non_latin_script(text: &str) -> bool {
    text.chars().any(|c| {
        let u = c as u32;
        (0x3040..=0x30ff).contains(&u) // Hiragana / Katakana
            || (0x4e00..=0x9fff).contains(&u) // CJK Han
            || (0xac00..=0xd7af).contains(&u) // Hangul
            || (0x0400..=0x04ff).contains(&u) // Cyrillic
            || (0x0600..=0x06ff).contains(&u) // Arabic
            || (0x0e00..=0x0e7f).contains(&u) // Thai
    })
}

async fn translate_batch(
    client: &reqwest::Client,
    lines: &[String],
    target_lang: &str,
) -> Result<Vec<TranslatedLine>, String> {
    if lines.is_empty() {
        return Ok(Vec::new());
    }
    let joined = lines.join("\n");
    let url = format!(
        "https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&tl={}&dt=t&dt=rm&q={}",
        target_lang,
        url::form_urlencoded::byte_serialize(joined.as_bytes()).collect::<String>()
    );
    let resp = client
        .get(&url)
        .send()
        .await
        .map_err(|e| format!("Gagal menghubungi layanan terjemahan: {e}"))?;
    if !resp.status().is_success() {
        return Err(format!("Layanan terjemahan menolak permintaan ({}).", resp.status()));
    }
    let json: Value = resp
        .json()
        .await
        .map_err(|_| "Respons terjemahan tidak valid.".to_string())?;

    let mut translated_joined = String::new();
    let mut romanized_joined = String::new();
    if let Some(segments) = json.get(0).and_then(Value::as_array) {
        for seg in segments {
            if let Some(arr) = seg.as_array() {
                if let Some(tr) = arr.first().and_then(Value::as_str) {
                    translated_joined.push_str(tr);
                }
                if let Some(rm) = arr.get(3).and_then(Value::as_str) {
                    romanized_joined.push_str(rm);
                }
            }
        }
    }

    let tr_parts: Vec<&str> = translated_joined.split('\n').collect();
    let rm_parts: Vec<&str> = if romanized_joined.trim().is_empty() {
        Vec::new()
    } else {
        romanized_joined.split('\n').collect()
    };

    Ok(lines
        .iter()
        .enumerate()
        .map(|(i, orig)| {
            let tr = tr_parts
                .get(i)
                .map(|s| s.trim().to_string())
                .unwrap_or_else(|| orig.clone());
            let rom = rm_parts
                .get(i)
                .map(|s| s.trim().to_string())
                .filter(|s| !s.is_empty() && has_non_latin_script(orig));
            TranslatedLine {
                original: orig.clone(),
                translated: tr,
                romanized: rom,
            }
        })
        .collect())
}

#[tauri::command]
pub async fn translate_lyric_lines(
    track_id: String,
    lines: Vec<String>,
    target_lang: String,
) -> Result<Vec<TranslatedLine>, String> {
    let lang = match target_lang.as_str() {
        "en" => "en",
        _ => "id",
    };
    if lines.is_empty() {
        return Ok(Vec::new());
    }
    if lines.len() > 240 {
        return Err("Jumlah baris lirik terlalu banyak untuk diterjemahkan.".into());
    }
    let cache_key = format!("{track_id}:{lang}:{}", lines.len());
    if let Ok(guard) = cache().lock() {
        if let Some(hit) = guard.get(&cache_key) {
            return Ok(hit.clone());
        }
    }

    let client = crate::http_client();

    // Translate in clean 28-line chunks to stay well under URL length limits
    let mut output = Vec::with_capacity(lines.len());
    for chunk in lines.chunks(28) {
        let mut batch = translate_batch(client, chunk, lang).await?;
        output.append(&mut batch);
    }

    if let Ok(mut guard) = cache().lock() {
        if guard.len() > 40 {
            guard.clear();
        }
        guard.insert(cache_key, output.clone());
    }
    Ok(output)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn detects_non_latin_scripts_for_romanization() {
        assert!(has_non_latin_script("夜に駆ける"));
        assert!(has_non_latin_script("사랑해"));
        assert!(!has_non_latin_script("Move Along (From Antares)"));
    }
}
