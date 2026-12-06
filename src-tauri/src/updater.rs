use serde::Serialize;
use std::sync::atomic::{AtomicU64, AtomicU8, Ordering};

pub const GITHUB_REPO: &str = "muhammadrifaldi65/sela_music_player";
pub const RELEASES_PAGE_URL: &str = "https://github.com/muhammadrifaldi65/sela_music_player/releases";

const STAGE_IDLE: u8 = 0;
const STAGE_DOWNLOADING: u8 = 1;
const STAGE_LAUNCHING: u8 = 2;

static DOWNLOAD_STAGE: AtomicU8 = AtomicU8::new(STAGE_IDLE);
static DOWNLOADED_BYTES: AtomicU64 = AtomicU64::new(0);
static TOTAL_BYTES: AtomicU64 = AtomicU64::new(0);

#[derive(Clone, Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct UpdateCheckResult {
    pub current_version: String,
    pub latest_version: String,
    pub update_available: bool,
    pub release_name: String,
    pub release_url: String,
    pub download_url: Option<String>,
    pub asset_name: Option<String>,
    pub asset_size_bytes: Option<u64>,
    pub notes: Option<String>,
    pub published_at: Option<String>,
}

#[derive(Clone, Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct UpdateDownloadProgress {
    pub stage: &'static str,
    pub downloaded_bytes: u64,
    pub total_bytes: u64,
}

pub fn parse_semver(raw: &str) -> Option<(u64, u64, u64)> {
    let cleaned = raw.trim().trim_start_matches(['v', 'V']);
    let core = cleaned.split(['-', '+', ' ']).next()?;
    let mut parts = core.split('.');
    let major = parts.next()?.parse().ok()?;
    let minor = parts.next().unwrap_or("0").parse().ok()?;
    let patch = parts.next().unwrap_or("0").parse().ok()?;
    Some((major, minor, patch))
}

pub fn is_trusted_url(url: &str) -> bool {
    let Ok(parsed) = url::Url::parse(url) else {
        return false;
    };
    if parsed.scheme() != "https" {
        return false;
    }
    let Some(host) = parsed.host_str() else {
        return false;
    };
    let host_lower = host.to_ascii_lowercase();
    if host_lower == "github.com" {
        return parsed
            .path()
            .to_ascii_lowercase()
            .starts_with(&format!("/{}/", GITHUB_REPO.to_ascii_lowercase()));
    }
    matches!(
        host_lower.as_str(),
        "objects.githubusercontent.com"
            | "release-assets.githubusercontent.com"
            | "github-releases.githubusercontent.com"
            | "selamusic.rifaldi.my.id"
    )
}

#[derive(Debug, Clone)]
struct AssetCandidate {
    name: String,
    url: String,
    size: Option<u64>,
}

fn select_asset(assets: &[AssetCandidate], for_android: bool) -> Option<AssetCandidate> {
    let trusted: Vec<&AssetCandidate> = assets
        .iter()
        .filter(|a| is_trusted_url(&a.url))
        .collect();
    if for_android {
        // Prefer universal or arm64 APK, otherwise any .apk
        trusted
            .iter()
            .find(|a| {
                let n = a.name.to_ascii_lowercase();
                n.ends_with(".apk") && (n.contains("universal") || n.contains("arm64"))
            })
            .or_else(|| trusted.iter().find(|a| a.name.to_ascii_lowercase().ends_with(".apk")))
            .copied()
            .cloned()
    } else {
        // Prefer NSIS setup .exe, then any .exe, then .msi
        trusted
            .iter()
            .find(|a| {
                let n = a.name.to_ascii_lowercase();
                n.ends_with(".exe") && (n.contains("setup") || n.contains("installer"))
            })
            .or_else(|| trusted.iter().find(|a| a.name.to_ascii_lowercase().ends_with(".exe")))
            .or_else(|| trusted.iter().find(|a| a.name.to_ascii_lowercase().ends_with(".msi")))
            .copied()
            .cloned()
    }
}

fn extract_assets(json: &serde_json::Value) -> Vec<AssetCandidate> {
    json.get("assets")
        .and_then(|v| v.as_array())
        .map(|arr| {
            arr.iter()
                .filter_map(|item| {
                    let name = item.get("name")?.as_str()?.to_string();
                    let url = item.get("browser_download_url")?.as_str()?.to_string();
                    let size = item.get("size").and_then(|s| s.as_u64());
                    Some(AssetCandidate { name, url, size })
                })
                .collect()
        })
        .unwrap_or_default()
}

fn sanitize_notes(raw: &str) -> Option<String> {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return None;
    }
    let clean: String = trimmed.chars().take(1200).collect();
    Some(clean)
}

#[tauri::command]
pub async fn check_app_update(app: tauri::AppHandle) -> Result<UpdateCheckResult, String> {
    let current_version = app.package_info().version.to_string();
    let current_tuple = parse_semver(&current_version).unwrap_or((0, 0, 0));
    let for_android = cfg!(target_os = "android");

    let client = reqwest::Client::builder()
        .timeout(std::time::Duration::from_secs(10))
        .user_agent(format!("SelaMusicPlayer/{current_version}"))
        .build()
        .map_err(|e| e.to_string())?;

    // Primary source: GitHub Releases API for muhammadrifaldi65/sela_music_player
    let gh_url = format!("https://api.github.com/repos/{GITHUB_REPO}/releases/latest");
    if let Ok(resp) = client
        .get(&gh_url)
        .header("Accept", "application/vnd.github+json")
        .send()
        .await
    {
        if resp.status().is_success() {
            if let Ok(json) = resp.json::<serde_json::Value>().await {
                if let Some(tag) = json.get("tag_name").and_then(|v| v.as_str()) {
                    let latest_clean = tag.trim().trim_start_matches(['v', 'V']).to_string();
                    if let Some(latest_tuple) = parse_semver(&latest_clean) {
                        let release_url = json
                            .get("html_url")
                            .and_then(|v| v.as_str())
                            .filter(|u| is_trusted_url(u))
                            .unwrap_or(RELEASES_PAGE_URL)
                            .to_string();
                        let release_name = json
                            .get("name")
                            .and_then(|v| v.as_str())
                            .map(str::trim)
                            .filter(|s| !s.is_empty())
                            .map(str::to_string)
                            .unwrap_or_else(|| format!("Sela v{latest_clean}"));
                        let assets = extract_assets(&json);
                        let matched = select_asset(&assets, for_android);
                        let notes = json
                            .get("body")
                            .and_then(|v| v.as_str())
                            .and_then(sanitize_notes);
                        let published_at = json
                            .get("published_at")
                            .and_then(|v| v.as_str())
                            .map(str::to_string);

                        return Ok(UpdateCheckResult {
                            current_version,
                            latest_version: latest_clean,
                            update_available: latest_tuple > current_tuple,
                            release_name,
                            release_url,
                            download_url: matched.as_ref().map(|a| a.url.clone()),
                            asset_name: matched.as_ref().map(|a| a.name.clone()),
                            asset_size_bytes: matched.and_then(|a| a.size),
                            notes,
                            published_at,
                        });
                    }
                }
            }
        }
    }

    // Fallback: Sela website manifest (optional mirror)
    if let Ok(resp) = client
        .get("https://selamusic.rifaldi.my.id/version.json")
        .send()
        .await
    {
        if resp.status().is_success() {
            if let Ok(json) = resp.json::<serde_json::Value>().await {
                if let Some(latest_raw) = json
                    .get("version")
                    .or_else(|| json.get("tag_name"))
                    .and_then(|v| v.as_str())
                {
                    let latest_clean = latest_raw.trim().trim_start_matches(['v', 'V']).to_string();
                    if let Some(latest_tuple) = parse_semver(&latest_clean) {
                        let release_url = json
                            .get("url")
                            .or_else(|| json.get("html_url"))
                            .and_then(|v| v.as_str())
                            .filter(|u| is_trusted_url(u))
                            .unwrap_or(RELEASES_PAGE_URL)
                            .to_string();
                        let dl_key = if for_android { "androidUrl" } else { "windowsUrl" };
                        let download_url = json
                            .get(dl_key)
                            .and_then(|v| v.as_str())
                            .filter(|u| is_trusted_url(u))
                            .map(str::to_string);
                        let notes = json
                            .get("notes")
                            .or_else(|| json.get("body"))
                            .and_then(|v| v.as_str())
                            .and_then(sanitize_notes);
                        return Ok(UpdateCheckResult {
                            current_version,
                            latest_version: latest_clean.clone(),
                            update_available: latest_tuple > current_tuple,
                            release_name: format!("Sela v{latest_clean}"),
                            release_url,
                            download_url,
                            asset_name: None,
                            asset_size_bytes: None,
                            notes,
                            published_at: None,
                        });
                    }
                }
            }
        }
    }

    Ok(UpdateCheckResult {
        current_version: current_version.clone(),
        latest_version: current_version,
        update_available: false,
        release_name: String::new(),
        release_url: RELEASES_PAGE_URL.into(),
        download_url: None,
        asset_name: None,
        asset_size_bytes: None,
        notes: None,
        published_at: None,
    })
}

#[tauri::command]
pub fn update_download_progress() -> UpdateDownloadProgress {
    let stage = match DOWNLOAD_STAGE.load(Ordering::Relaxed) {
        STAGE_DOWNLOADING => "downloading",
        STAGE_LAUNCHING => "launching",
        _ => "idle",
    };
    UpdateDownloadProgress {
        stage,
        downloaded_bytes: DOWNLOADED_BYTES.load(Ordering::Relaxed),
        total_bytes: TOTAL_BYTES.load(Ordering::Relaxed),
    }
}

#[cfg(not(target_os = "android"))]
#[tauri::command]
pub async fn download_and_install_update(
    download_url: String,
    version: String,
    app: tauri::AppHandle,
) -> Result<(), String> {
    use tokio::io::AsyncWriteExt;

    if !is_trusted_url(&download_url) {
        return Err("URL pembaruan tidak berasal dari sumber resmi Sela.".into());
    }
    if DOWNLOAD_STAGE
        .compare_exchange(
            STAGE_IDLE,
            STAGE_DOWNLOADING,
            Ordering::SeqCst,
            Ordering::SeqCst,
        )
        .is_err()
    {
        return Err("Proses unduhan pembaruan sedang berjalan.".into());
    }
    DOWNLOADED_BYTES.store(0, Ordering::Relaxed);
    TOTAL_BYTES.store(0, Ordering::Relaxed);

    struct ResetGuard;
    impl Drop for ResetGuard {
        fn drop(&mut self) {
            DOWNLOAD_STAGE.store(STAGE_IDLE, Ordering::SeqCst);
        }
    }
    let _guard = ResetGuard;

    let safe_ver: String = version
        .chars()
        .filter(|c| c.is_ascii_alphanumeric() || *c == '.' || *c == '-' || *c == '_')
        .take(32)
        .collect();
    let safe_ver = if safe_ver.is_empty() {
        "latest".to_string()
    } else {
        safe_ver
    };
    let ext = if download_url.to_ascii_lowercase().ends_with(".msi") {
        "msi"
    } else {
        "exe"
    };
    let part_path = std::env::temp_dir().join(format!("sela-update-{safe_ver}.{ext}.part"));
    let final_path = std::env::temp_dir().join(format!("sela-update-{safe_ver}.{ext}"));

    let client = reqwest::Client::builder()
        .timeout(std::time::Duration::from_secs(600))
        .user_agent("SelaMusicPlayer/Updater")
        .build()
        .map_err(|e| e.to_string())?;

    let mut resp = client
        .get(&download_url)
        .send()
        .await
        .map_err(|e| format!("Gagal mengunduh pembaruan: {e}"))?;
    if !resp.status().is_success() {
        return Err(format!("Server mengembalikan status HTTP {}.", resp.status()));
    }
    if !is_trusted_url(resp.url().as_str()) {
        return Err("Pengalihan unduhan tidak berasal dari domain GitHub resmi.".into());
    }

    let max_bytes = 350u64 * 1024 * 1024;
    if let Some(len) = resp.content_length() {
        if len > max_bytes {
            return Err("Ukuran installer melebihi batas aman.".into());
        }
        TOTAL_BYTES.store(len, Ordering::Relaxed);
    }

    let mut file = tokio::fs::File::create(&part_path)
        .await
        .map_err(|e| format!("Gagal membuat berkas sementara: {e}"))?;
    let mut downloaded = 0u64;
    let mut header_checked = false;

    while let Some(chunk) = resp
        .chunk()
        .await
        .map_err(|e| format!("Unduhan terputus: {e}"))?
    {
        if !header_checked && ext == "exe" && chunk.len() >= 2 {
            if &chunk[0..2] != b"MZ" {
                let _ = tokio::fs::remove_file(&part_path).await;
                return Err("File unduhan bukan installer Windows (.exe) yang valid.".into());
            }
            header_checked = true;
        }
        downloaded += chunk.len() as u64;
        if downloaded > max_bytes {
            let _ = tokio::fs::remove_file(&part_path).await;
            return Err("Ukuran unduhan melebihi batas aman.".into());
        }
        file.write_all(&chunk)
            .await
            .map_err(|e| format!("Gagal menulis installer: {e}"))?;
        DOWNLOADED_BYTES.store(downloaded, Ordering::Relaxed);
    }

    file.flush().await.map_err(|e| e.to_string())?;
    drop(file);

    if downloaded < 1024 * 100 {
        let _ = tokio::fs::remove_file(&part_path).await;
        return Err("Berkas installer terlalu kecil atau rusak.".into());
    }

    let _ = tokio::fs::remove_file(&final_path).await;
    tokio::fs::rename(&part_path, &final_path)
        .await
        .map_err(|e| format!("Gagal menyiapkan installer: {e}"))?;

    DOWNLOAD_STAGE.store(STAGE_LAUNCHING, Ordering::SeqCst);

    #[cfg(windows)]
    {
        if ext == "msi" {
            std::process::Command::new("msiexec")
                .args(["/i", &final_path.to_string_lossy()])
                .spawn()
                .map_err(|e| format!("Gagal membuka installer MSI: {e}"))?;
        } else {
            std::process::Command::new(&final_path)
                .spawn()
                .map_err(|e| format!("Gagal menjalankan installer: {e}"))?;
        }
    }

    tokio::time::sleep(std::time::Duration::from_millis(450)).await;
    app.exit(0);
    Ok(())
}

#[cfg(not(target_os = "android"))]
#[tauri::command]
pub async fn open_external_url(url: String) -> Result<(), String> {
    if !is_trusted_url(&url) {
        return Err("Tautan tidak diizinkan.".into());
    }
    #[cfg(windows)]
    {
        std::process::Command::new("cmd")
            .args(["/C", "start", "", &url])
            .spawn()
            .map_err(|e| e.to_string())?;
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_semver_tags_and_compares_versions() {
        assert_eq!(parse_semver("v0.2.0"), Some((0, 2, 0)));
        assert_eq!(parse_semver("0.2.1-beta.1"), Some((0, 2, 1)));
        assert!(parse_semver("v0.2.1").unwrap() > parse_semver("0.2.0").unwrap());
        assert!(parse_semver("v1.0.0").unwrap() > parse_semver("0.9.9").unwrap());
        assert_eq!(parse_semver("invalid"), None);
    }

    #[test]
    fn validates_trusted_github_and_sela_urls_only() {
        assert!(is_trusted_url(
            "https://github.com/muhammadrifaldi65/sela_music_player/releases/download/v0.2.1/Sela_0.2.1_x64-setup.exe"
        ));
        assert!(is_trusted_url(
            "https://objects.githubusercontent.com/github-production-release-asset/123"
        ));
        assert!(is_trusted_url("https://selamusic.rifaldi.my.id/version.json"));
        assert!(!is_trusted_url("http://github.com/muhammadrifaldi65/sela_music_player/releases"));
        assert!(!is_trusted_url("https://github.com/otheruser/evil/releases/download/v1/a.exe"));
        assert!(!is_trusted_url("https://evil.example.com/Sela.exe"));
    }

    #[test]
    fn selects_correct_platform_asset_from_release() {
        let assets = vec![
            AssetCandidate {
                name: "Sela_0.2.1_universal.apk".into(),
                url: "https://github.com/muhammadrifaldi65/sela_music_player/releases/download/v0.2.1/Sela_0.2.1_universal.apk".into(),
                size: Some(32_000_000),
            },
            AssetCandidate {
                name: "Sela_0.2.1_x64-setup.exe".into(),
                url: "https://github.com/muhammadrifaldi65/sela_music_player/releases/download/v0.2.1/Sela_0.2.1_x64-setup.exe".into(),
                size: Some(55_000_000),
            },
        ];
        assert_eq!(
            select_asset(&assets, false).unwrap().name,
            "Sela_0.2.1_x64-setup.exe"
        );
        assert_eq!(
            select_asset(&assets, true).unwrap().name,
            "Sela_0.2.1_universal.apk"
        );
    }
}
