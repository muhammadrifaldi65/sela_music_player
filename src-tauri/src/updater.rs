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

/// Extracts a `major.minor.patch` version number from any release tag, title, or filename
/// (e.g. `"v0.4.0"`, `"Sela_0.3.0_x64-setup For windows & Android"`, `"sela.0.1.3.apk"`).
pub fn extract_semver_from_text(raw: &str) -> Option<(String, (u64, u64, u64))> {
    let bytes = raw.as_bytes();
    let len = bytes.len();
    let mut i = 0;
    while i < len {
        if bytes[i].is_ascii_digit() {
            // Ensure we are at a token boundary (not in the middle of e.g. "x64" or "arm64")
            let prev_ok = i == 0
                || matches!(
                    bytes[i - 1],
                    b'v' | b'V' | b' ' | b'_' | b'-' | b'.' | b'/' | b'(' | b'['
                );
            if prev_ok {
                let start = i;
                let mut j = i;
                while j < len && bytes[j].is_ascii_digit() {
                    j += 1;
                }
                if j < len && bytes[j] == b'.' {
                    let major_str = &raw[start..j];
                    let minor_start = j + 1;
                    let mut k = minor_start;
                    while k < len && bytes[k].is_ascii_digit() {
                        k += 1;
                    }
                    if k > minor_start {
                        let minor_str = &raw[minor_start..k];
                        let mut patch_str = "0";
                        let mut end = k;
                        if k < len && bytes[k] == b'.' {
                            let patch_start = k + 1;
                            let mut m = patch_start;
                            while m < len && bytes[m].is_ascii_digit() {
                                m += 1;
                            }
                            if m > patch_start {
                                patch_str = &raw[patch_start..m];
                                end = m;
                            }
                        }
                        if let (Ok(maj), Ok(min), Ok(pat)) = (
                            major_str.parse::<u64>(),
                            minor_str.parse::<u64>(),
                            patch_str.parse::<u64>(),
                        ) {
                            // Prefer 3-part semver (X.Y.Z) when present; skip bare 2-part if followed by non-boundary
                            let after_ok = end == len || !bytes[end].is_ascii_digit();
                            if after_ok && (end > k || maj < 100) {
                                return Some((format!("{maj}.{min}.{pat}"), (maj, min, pat)));
                            }
                        }
                    }
                }
            }
        }
        i += 1;
    }
    None
}

fn resolve_release_version(
    json: &serde_json::Value,
    assets: &[AssetCandidate],
    matched: Option<&AssetCandidate>,
) -> Option<(String, (u64, u64, u64))> {
    if let Some(tag) = json.get("tag_name").and_then(|v| v.as_str()) {
        if let Some(t) = parse_semver(tag) {
            return Some((format!("{}.{}.{}", t.0, t.1, t.2), t));
        }
        if let Some(found) = extract_semver_from_text(tag) {
            return Some(found);
        }
    }
    if let Some(name) = json.get("name").and_then(|v| v.as_str()) {
        if let Some(found) = extract_semver_from_text(name) {
            return Some(found);
        }
    }
    if let Some(asset) = matched {
        if let Some(found) = extract_semver_from_text(&asset.name) {
            return Some(found);
        }
    }
    for asset in assets {
        if let Some(found) = extract_semver_from_text(&asset.name) {
            return Some(found);
        }
    }
    None
}

fn parse_github_release(
    json: &serde_json::Value,
    current_version: &str,
    current_tuple: (u64, u64, u64),
    for_android: bool,
) -> Option<((u64, u64, u64), UpdateCheckResult)> {
    if json.get("draft").and_then(|v| v.as_bool()) == Some(true) {
        return None;
    }
    let assets = extract_assets(json);
    let matched = select_asset(&assets, for_android);
    let (latest_clean, latest_tuple) =
        resolve_release_version(json, &assets, matched.as_ref())?;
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
    let notes = json
        .get("body")
        .and_then(|v| v.as_str())
        .and_then(sanitize_notes);
    let published_at = json
        .get("published_at")
        .and_then(|v| v.as_str())
        .map(str::to_string);

    Some((
        latest_tuple,
        UpdateCheckResult {
            current_version: current_version.to_string(),
            latest_version: latest_clean,
            update_available: latest_tuple > current_tuple,
            release_name,
            release_url,
            download_url: matched.as_ref().map(|a| a.url.clone()),
            asset_name: matched.as_ref().map(|a| a.name.clone()),
            asset_size_bytes: matched.and_then(|a| a.size),
            notes,
            published_at,
        },
    ))
}

pub fn is_trusted_update_url(url: &str) -> bool {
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

pub fn is_trusted_url(url: &str) -> bool {
    if is_trusted_update_url(url) {
        return true;
    }
    let Ok(parsed) = url::Url::parse(url) else {
        return false;
    };
    if parsed.scheme() != "https" {
        return false;
    }
    let Some(host) = parsed.host_str() else {
        return false;
    };
    matches!(
        host.to_ascii_lowercase().as_str(),
        "www.youtube.com" | "music.youtube.com"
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
        .filter(|a| is_trusted_update_url(&a.url))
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
    check_app_update_core(current_version, cfg!(target_os = "android")).await
}

pub(crate) async fn check_app_update_core(
    current_version: String,
    for_android: bool,
) -> Result<UpdateCheckResult, String> {
    let current_tuple = parse_semver(&current_version).unwrap_or((0, 0, 0));

    let client = crate::http_client();
    let ua = format!("SelaMusicPlayer/{current_version}");

    // Primary source: GitHub Releases list (handles custom tag names like "seleMusicplayer"
    // by also reading version numbers from release titles and .exe/.apk asset filenames)
    let gh_list_url = format!("https://api.github.com/repos/{GITHUB_REPO}/releases?per_page=15");
    if let Ok(resp) = client
        .get(&gh_list_url)
        .header("User-Agent", &ua)
        .header("Accept", "application/vnd.github+json")
        .send()
        .await
    {
        if resp.status().is_success() {
            if let Ok(serde_json::Value::Array(releases)) = resp.json::<serde_json::Value>().await {
                let mut best: Option<((u64, u64, u64), bool, UpdateCheckResult)> = None;
                for rel in &releases {
                    if let Some((ver, res)) =
                        parse_github_release(rel, &current_version, current_tuple, for_android)
                    {
                        let has_asset = res.download_url.is_some();
                        let better = match &best {
                            None => true,
                            Some((bver, bhas, _)) => {
                                ver > *bver || (ver == *bver && has_asset && !*bhas)
                            }
                        };
                        if better {
                            best = Some((ver, has_asset, res));
                        }
                    }
                }
                if let Some((_, _, res)) = best {
                    return Ok(res);
                }
            }
        }
    }

    // Secondary GitHub endpoint: /releases/latest
    let gh_url = format!("https://api.github.com/repos/{GITHUB_REPO}/releases/latest");
    if let Ok(resp) = client
        .get(&gh_url)
        .header("User-Agent", &ua)
        .header("Accept", "application/vnd.github+json")
        .send()
        .await
    {
        if resp.status().is_success() {
            if let Ok(json) = resp.json::<serde_json::Value>().await {
                if let Some((_, res)) =
                    parse_github_release(&json, &current_version, current_tuple, for_android)
                {
                    return Ok(res);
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

#[cfg(target_os = "android")]
pub(crate) async fn download_apk_to_dir(
    download_url: String,
    version: String,
    target_dir: std::path::PathBuf,
) -> Result<String, String> {
    use tokio::io::AsyncWriteExt;

    if !is_trusted_update_url(&download_url) {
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

    tokio::fs::create_dir_all(&target_dir)
        .await
        .map_err(|e| format!("Gagal menyiapkan folder pembaruan: {e}"))?;
    let part_path = target_dir.join(format!("sela-update-{safe_ver}.apk.part"));
    let final_path = target_dir.join(format!("sela-update-{safe_ver}.apk"));

    if let Ok(meta) = tokio::fs::metadata(&final_path).await {
        if meta.is_file() && meta.len() >= 1024 * 100 {
            let valid_zip = tokio::fs::read(&final_path)
                .await
                .ok()
                .and_then(|bytes| bytes.get(0..4).map(|h| h == b"PK\x03\x04"))
                .unwrap_or(false);
            if valid_zip {
                TOTAL_BYTES.store(meta.len(), Ordering::Relaxed);
                DOWNLOADED_BYTES.store(meta.len(), Ordering::Relaxed);
                DOWNLOAD_STAGE.store(STAGE_LAUNCHING, Ordering::SeqCst);
                return Ok(final_path.to_string_lossy().into_owned());
            } else {
                let _ = tokio::fs::remove_file(&final_path).await;
            }
        }
    }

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
    if !is_trusted_update_url(resp.url().as_str()) {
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
    let mut header_buf: Vec<u8> = Vec::with_capacity(8);
    let mut header_checked = false;

    while let Some(chunk) = resp
        .chunk()
        .await
        .map_err(|e| format!("Unduhan terputus: {e}"))?
    {
        if !header_checked {
            let need = 4usize.saturating_sub(header_buf.len());
            let take = need.min(chunk.len());
            header_buf.extend_from_slice(&chunk[..take]);
            if header_buf.len() >= 4 {
                if &header_buf[0..4] != b"PK\x03\x04" {
                    let _ = tokio::fs::remove_file(&part_path).await;
                    return Err("File unduhan bukan paket Android (.apk) yang valid.".into());
                }
                header_checked = true;
            }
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

    if downloaded < 1024 * 100 || !header_checked {
        let _ = tokio::fs::remove_file(&part_path).await;
        return Err("Berkas installer terlalu kecil atau rusak.".into());
    }

    let _ = tokio::fs::remove_file(&final_path).await;
    tokio::fs::rename(&part_path, &final_path)
        .await
        .map_err(|e| format!("Gagal menyiapkan installer: {e}"))?;
    DOWNLOAD_STAGE.store(STAGE_LAUNCHING, Ordering::SeqCst);
    Ok(final_path.to_string_lossy().into_owned())
}

#[tauri::command]
pub async fn download_and_install_update(
    download_url: String,
    version: String,
    app: tauri::AppHandle,
) -> Result<String, String> {
    #[cfg(target_os = "android")]
    use tauri::Manager;
    use tokio::io::AsyncWriteExt;

    if !is_trusted_update_url(&download_url) {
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

    #[cfg(target_os = "android")]
    let ext = "apk";
    #[cfg(not(target_os = "android"))]
    let ext = if download_url.to_ascii_lowercase().ends_with(".msi") {
        "msi"
    } else {
        "exe"
    };

    #[cfg(target_os = "android")]
    let target_dir = {
        let dir = app
            .path()
            .app_cache_dir()
            .map_err(|e| format!("Gagal mengakses cache aplikasi: {e}"))?
            .join("updates");
        tokio::fs::create_dir_all(&dir)
            .await
            .map_err(|e| format!("Gagal menyiapkan folder pembaruan: {e}"))?;
        dir
    };
    #[cfg(not(target_os = "android"))]
    let target_dir = std::env::temp_dir();

    let part_path = target_dir.join(format!("sela-update-{safe_ver}.{ext}.part"));
    let final_path = target_dir.join(format!("sela-update-{safe_ver}.{ext}"));

    // On Android, if the APK for this exact version is already cached & valid (e.g. right after
    // granting "Install unknown apps" permission), launch the system installer immediately.
    #[cfg(target_os = "android")]
    let reuse_cached = {
        if let Ok(meta) = tokio::fs::metadata(&final_path).await {
            if meta.is_file() && meta.len() >= 1024 * 100 {
                let valid_zip = tokio::fs::read(&final_path)
                    .await
                    .ok()
                    .and_then(|bytes| bytes.get(0..4).map(|h| h == b"PK\x03\x04"))
                    .unwrap_or(false);
                if valid_zip {
                    TOTAL_BYTES.store(meta.len(), Ordering::Relaxed);
                    DOWNLOADED_BYTES.store(meta.len(), Ordering::Relaxed);
                    true
                } else {
                    let _ = tokio::fs::remove_file(&final_path).await;
                    false
                }
            } else {
                false
            }
        } else {
            false
        }
    };
    #[cfg(not(target_os = "android"))]
    let reuse_cached = false;

    if !reuse_cached {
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
        if !is_trusted_update_url(resp.url().as_str()) {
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
        let mut header_buf: Vec<u8> = Vec::with_capacity(8);
        let mut header_checked = false;

        while let Some(chunk) = resp
            .chunk()
            .await
            .map_err(|e| format!("Unduhan terputus: {e}"))?
        {
            if !header_checked {
                let need = 4usize.saturating_sub(header_buf.len());
                let take = need.min(chunk.len());
                header_buf.extend_from_slice(&chunk[..take]);
                if header_buf.len() >= 4 {
                    let valid_magic = match ext {
                        "exe" => &header_buf[0..2] == b"MZ",
                        "msi" => &header_buf[0..4] == b"\xD0\xCF\x11\xE0",
                        "apk" => &header_buf[0..4] == b"PK\x03\x04",
                        _ => false,
                    };
                    if !valid_magic {
                        let _ = tokio::fs::remove_file(&part_path).await;
                        return Err(match ext {
                            "apk" => "File unduhan bukan paket Android (.apk) yang valid.".into(),
                            "msi" => "File unduhan bukan installer MSI yang valid.".into(),
                            _ => "File unduhan bukan installer Windows (.exe) yang valid.".into(),
                        });
                    }
                    header_checked = true;
                }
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

        if downloaded < 1024 * 100 || !header_checked {
            let _ = tokio::fs::remove_file(&part_path).await;
            return Err("Berkas installer terlalu kecil atau rusak.".into());
        }

        let _ = tokio::fs::remove_file(&final_path).await;
        tokio::fs::rename(&part_path, &final_path)
            .await
            .map_err(|e| format!("Gagal menyiapkan installer: {e}"))?;
    }

    DOWNLOAD_STAGE.store(STAGE_LAUNCHING, Ordering::SeqCst);

    #[cfg(target_os = "android")]
    {
        let status = crate::mobile::install_apk_update(&app, &final_path).await?;
        return Ok(status);
    }

    #[cfg(windows)]
    {
        use std::os::windows::process::CommandExt;
        const CREATE_NO_WINDOW: u32 = 0x0800_0000;
        let current_exe = std::env::current_exe().unwrap_or_default();

        // Launch silent in-place update + automatic relaunch of the new Sela version
        // using env vars + -FilePath/-LiteralPath (100% immune to shell metacharacter injection).
        let script = if ext == "msi" {
            "Start-Sleep -Milliseconds 900; \
             $p = Start-Process -FilePath 'msiexec.exe' -ArgumentList @('/i', $env:SELA_UPDATER_FILE, '/qb') -Wait -PassThru; \
             if ($p.ExitCode -eq 0 -and $env:SELA_APP_EXE -and (Test-Path -LiteralPath $env:SELA_APP_EXE)) { \
               Start-Process -FilePath $env:SELA_APP_EXE \
             }; \
             Remove-Item -LiteralPath $env:SELA_UPDATER_FILE -Force -ErrorAction SilentlyContinue"
        } else {
            "Start-Sleep -Milliseconds 900; \
             $p = Start-Process -FilePath $env:SELA_UPDATER_FILE -ArgumentList '/S' -Wait -PassThru; \
             if ($p.ExitCode -eq 0 -and $env:SELA_APP_EXE -and (Test-Path -LiteralPath $env:SELA_APP_EXE)) { \
               Start-Process -FilePath $env:SELA_APP_EXE \
             }; \
             Remove-Item -LiteralPath $env:SELA_UPDATER_FILE -Force -ErrorAction SilentlyContinue"
        };

        let spawned = std::process::Command::new("powershell.exe")
            .args([
                "-NoProfile",
                "-NonInteractive",
                "-WindowStyle",
                "Hidden",
                "-Command",
                script,
            ])
            .env("SELA_UPDATER_FILE", &final_path)
            .env("SELA_APP_EXE", &current_exe)
            .creation_flags(CREATE_NO_WINDOW)
            .spawn();

        if spawned.is_err() {
            // Fallback: directly run the installer if powershell is unavailable
            if ext == "msi" {
                std::process::Command::new("msiexec")
                    .args(["/i", &final_path.to_string_lossy(), "/qb"])
                    .spawn()
                    .map_err(|e| format!("Gagal membuka installer MSI: {e}"))?;
            } else {
                std::process::Command::new(&final_path)
                    .arg("/S")
                    .spawn()
                    .map_err(|e| format!("Gagal menjalankan installer: {e}"))?;
            }
        }
    }

    #[cfg(not(target_os = "android"))]
    {
        tokio::time::sleep(std::time::Duration::from_millis(450)).await;
        app.exit(0);
        Ok("installing".into())
    }
}

#[cfg(not(target_os = "android"))]
#[tauri::command]
pub async fn open_external_url(url: String) -> Result<(), String> {
    if !is_trusted_url(&url) {
        return Err("Tautan tidak diizinkan.".into());
    }
    #[cfg(windows)]
    {
        use std::ffi::OsStr;
        use std::os::windows::ffi::OsStrExt;
        use windows::core::PCWSTR;
        use windows::Win32::UI::Shell::ShellExecuteW;
        use windows::Win32::UI::WindowsAndMessaging::SW_SHOWNORMAL;

        let verb: Vec<u16> = OsStr::new("open").encode_wide().chain(Some(0)).collect();
        let target: Vec<u16> = OsStr::new(&url).encode_wide().chain(Some(0)).collect();
        let res = unsafe {
            ShellExecuteW(
                None,
                PCWSTR(verb.as_ptr()),
                PCWSTR(target.as_ptr()),
                PCWSTR::null(),
                PCWSTR::null(),
                SW_SHOWNORMAL,
            )
        };
        if (res.0 as isize) <= 32 {
            return Err("Gagal membuka tautan di browser.".into());
        }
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
        assert_eq!(
            extract_semver_from_text("Sela_0.3.0_x64-setup For windows & Android"),
            Some(("0.3.0".into(), (0, 3, 0)))
        );
        assert_eq!(
            extract_semver_from_text("sela.0.1.3.apk"),
            Some(("0.1.3".into(), (0, 1, 3)))
        );
        assert_eq!(extract_semver_from_text("seleMusicplayer"), None);
    }

    #[test]
    fn resolves_version_from_title_or_asset_when_tag_is_non_semver() {
        let rel = serde_json::json!({
            "tag_name": "seleMusicplayer",
            "name": "Sela_0.4.0_x64-setup For windows & Android",
            "html_url": "https://github.com/muhammadrifaldi65/sela_music_player/releases/tag/seleMusicplayer",
            "draft": false,
            "assets": [
                {
                    "name": "Sela_0.4.0_x64-setup.exe",
                    "browser_download_url": "https://github.com/muhammadrifaldi65/sela_music_player/releases/download/seleMusicplayer/Sela_0.4.0_x64-setup.exe",
                    "size": 52000000
                },
                {
                    "name": "Sela_0.4.0_arm64.apk",
                    "browser_download_url": "https://github.com/muhammadrifaldi65/sela_music_player/releases/download/seleMusicplayer/Sela_0.4.0_arm64.apk",
                    "size": 31000000
                }
            ]
        });
        let (ver, win_res) = parse_github_release(&rel, "0.3.0", (0, 3, 0), false).unwrap();
        assert_eq!(ver, (0, 4, 0));
        assert!(win_res.update_available);
        assert_eq!(win_res.latest_version, "0.4.0");
        assert_eq!(win_res.asset_name.as_deref(), Some("Sela_0.4.0_x64-setup.exe"));

        let (_, apk_res) = parse_github_release(&rel, "0.3.0", (0, 3, 0), true).unwrap();
        assert!(apk_res.update_available);
        assert_eq!(apk_res.asset_name.as_deref(), Some("Sela_0.4.0_arm64.apk"));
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
        assert!(is_trusted_update_url(
            "https://github.com/muhammadrifaldi65/sela_music_player/releases/download/v0.2.1/Sela_0.2.1_x64-setup.exe"
        ));
        assert!(!is_trusted_update_url("https://www.youtube.com/watch?v=dQw4w9WgXcQ"));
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
