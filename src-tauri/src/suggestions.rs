use serde_json::Value;
use std::sync::OnceLock;
use std::time::Duration;

fn http_client() -> &'static reqwest::Client {
    static CLIENT: OnceLock<reqwest::Client> = OnceLock::new();
    CLIENT.get_or_init(|| {
        reqwest::Client::builder()
            .timeout(Duration::from_secs(4))
            .user_agent("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
            .build()
            .unwrap_or_else(|_| reqwest::Client::new())
    })
}

pub fn parse_suggestions(body: &Value) -> Vec<String> {
    let Some(items) = body.as_array().and_then(|arr| arr.get(1)).and_then(|v| v.as_array()) else {
        return Vec::new();
    };
    let mut out = Vec::new();
    for item in items {
        let Some(text) = item.as_str() else {
            continue;
        };
        let cleaned = text.trim();
        if cleaned.is_empty() || cleaned.len() > 120 {
            continue;
        }
        if !out.iter().any(|existing: &String| existing.eq_ignore_ascii_case(cleaned)) {
            out.push(cleaned.to_string());
        }
        if out.len() >= 8 {
            break;
        }
    }
    out
}

#[tauri::command]
pub async fn search_suggestions(query: String) -> Result<Vec<String>, String> {
    let trimmed = query.trim();
    if trimmed.is_empty() || trimmed.chars().count() > 120 {
        return Ok(Vec::new());
    }
    let resp = http_client()
        .get("https://suggestqueries.google.com/complete/search")
        .query(&[("client", "firefox"), ("ds", "yt"), ("q", trimmed)])
        .send()
        .await
        .map_err(|_| "Gagal mengambil saran pencarian.".to_string())?;
    if !resp.status().is_success() {
        return Ok(Vec::new());
    }
    let json: Value = resp
        .json()
        .await
        .map_err(|_| "Respons saran tidak valid.".to_string())?;
    Ok(parse_suggestions(&json))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_and_deduplicates_suggest_payload() {
        let json = serde_json::json!([
            "tulus",
            ["tulus hati hati di jalan", "TULUS Hati Hati Di Jalan", "tulus monokrom", ""]
        ]);
        let parsed = parse_suggestions(&json);
        assert_eq!(parsed, vec!["tulus hati hati di jalan", "tulus monokrom"]);
    }
}
