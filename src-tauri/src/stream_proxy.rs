//! Local loopback chunked-range streaming proxy for `googlevideo.com` URLs on Desktop.
//!
//! Mirrors BitChord's `ChunkedDataSource` strategy:
//! - YouTube's `ANDROID_VR` direct audio URLs reject unbounded `GET` requests with HTTP 403
//!   (which previously forced `libmpv` to fail and fall back to 3-4s `yt-dlp.exe`), and
//!   throttle long continuous reads.
//! - Fetching bounded `&range=start-end` slices (512 KiB chunks) over our warm HTTP/2
//!   `reqwest` connection pool returns HTTP 200 at full line rate (~1.8–5 MB/s) with zero 403s.
//! - The initial 128 KiB head chunk (~8 seconds of Opus audio) is pre-fetched once during
//!   URL verification and served to `libmpv` from RAM in <1 ms for near-instant audio start.

use std::{
    collections::HashMap,
    io::{BufRead, BufReader, Write},
    net::{TcpListener, TcpStream},
    sync::{
        atomic::{AtomicU64, Ordering},
        Arc, LazyLock, Mutex,
    },
    time::Duration,
};

const HEAD_CHUNK_BYTES: u64 = 128 * 1024;
const STREAM_CHUNK_BYTES: u64 = 512 * 1024;
const MAX_ENTRIES: usize = 24;

#[derive(Clone)]
struct StreamEntry {
    url: String,
    user_agent: String,
    content_length: u64,
    content_type: String,
    head_chunk: Arc<Vec<u8>>,
}

struct ProxyState {
    port: u16,
    entries: Arc<Mutex<HashMap<u64, StreamEntry>>>,
}

static PROXY: LazyLock<Option<ProxyState>> = LazyLock::new(start_server);
static NEXT_TOKEN: AtomicU64 = AtomicU64::new(1);

fn start_server() -> Option<ProxyState> {
    let listener = TcpListener::bind(("127.0.0.1", 0)).ok()?;
    let port = listener.local_addr().ok()?.port();
    let entries: Arc<Mutex<HashMap<u64, StreamEntry>>> = Arc::new(Mutex::new(HashMap::new()));
    let rt = tokio::runtime::Handle::try_current().ok();
    let entries_clone = Arc::clone(&entries);

    std::thread::Builder::new()
        .name("sela-stream-proxy".into())
        .spawn(move || {
            let fallback_rt = if rt.is_none() {
                tokio::runtime::Builder::new_multi_thread()
                    .worker_threads(2)
                    .enable_all()
                    .build()
                    .ok()
            } else {
                None
            };
            let handle = rt.or_else(|| fallback_rt.as_ref().map(|r| r.handle().clone()));
            let Some(handle) = handle else { return };

            for stream in listener.incoming().flatten() {
                let entries_req = Arc::clone(&entries_clone);
                let handle_req = handle.clone();
                let _ = std::thread::Builder::new()
                    .name("sela-proxy-conn".into())
                    .spawn(move || {
                        let _ = handle_connection(stream, entries_req, handle_req);
                    });
            }
        })
        .ok()?;

    Some(ProxyState { port, entries })
}

pub fn parse_clen(url: &str) -> Option<u64> {
    let parsed = url::Url::parse(url).ok()?;
    let host = parsed.host_str()?;
    if !host.ends_with("googlevideo.com") {
        return None;
    }
    parsed
        .query_pairs()
        .find(|(k, _)| k == "clen")
        .and_then(|(_, v)| v.parse::<u64>().ok())
        .filter(|&n| n > 0)
}

fn ranged_url(base: &str, start: u64, end: u64) -> String {
    if base.contains('?') {
        format!("{base}&range={start}-{end}")
    } else {
        format!("{base}?range={start}-{end}")
    }
}

/// Probes and pre-buffers the first 128 KiB of a `googlevideo.com` URL in one round-trip,
/// then registers it with the local chunked-range proxy and returns a `http://127.0.0.1:<port>/s/<id>` URL.
pub async fn register_ranged_stream(
    url: &str,
    user_agent: &str,
    mime_type: &str,
) -> Option<String> {
    let total = parse_clen(url)?;
    let proxy = PROXY.as_ref()?;

    let head_end = (HEAD_CHUNK_BYTES.min(total)).saturating_sub(1);
    let probe_url = ranged_url(url, 0, head_end);
    let resp = crate::http_client()
        .get(&probe_url)
        .header("User-Agent", user_agent)
        .timeout(Duration::from_secs(3))
        .send()
        .await
        .ok()?;
    let code = resp.status().as_u16();
    if code != 200 && code != 206 {
        return None;
    }
    let bytes = resp.bytes().await.ok()?;
    if bytes.is_empty() {
        return None;
    }

    let clean_ct = mime_type
        .split(';')
        .next()
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .unwrap_or("audio/webm")
        .to_string();

    let token = NEXT_TOKEN.fetch_add(1, Ordering::Relaxed);
    {
        let mut map = proxy.entries.lock().ok()?;
        if map.len() >= MAX_ENTRIES {
            let min_keep = token.saturating_sub(MAX_ENTRIES as u64 / 2);
            map.retain(|&k, _| k >= min_keep);
        }
        map.insert(
            token,
            StreamEntry {
                url: url.to_string(),
                user_agent: user_agent.to_string(),
                content_length: total,
                content_type: clean_ct,
                head_chunk: Arc::new(bytes.to_vec()),
            },
        );
    }

    Some(format!("http://127.0.0.1:{}/s/{token}", proxy.port))
}

fn parse_range_header(header: &str, total: u64) -> Option<(u64, u64)> {
    let raw = header.trim().strip_prefix("bytes=")?;
    let first = raw.split(',').next()?.trim();
    let (s, e) = first.split_once('-')?;
    if s.is_empty() {
        let suffix: u64 = e.trim().parse().ok()?;
        if suffix == 0 {
            return None;
        }
        let start = total.saturating_sub(suffix);
        return Some((start, total - 1));
    }
    let start: u64 = s.trim().parse().ok()?;
    if start >= total {
        return None;
    }
    let end = if e.trim().is_empty() {
        total - 1
    } else {
        e.trim().parse::<u64>().ok()?.min(total - 1)
    };
    if end < start {
        return None;
    }
    Some((start, end))
}

fn handle_connection(
    mut stream: TcpStream,
    entries: Arc<Mutex<HashMap<u64, StreamEntry>>>,
    rt: tokio::runtime::Handle,
) -> std::io::Result<()> {
    let _ = stream.set_nodelay(true);
    let _ = stream.set_read_timeout(Some(Duration::from_secs(5)));
    let _ = stream.set_write_timeout(Some(Duration::from_secs(20)));

    let mut reader = BufReader::new(stream.try_clone()?);
    let mut request_line = String::new();
    if reader.read_line(&mut request_line)? == 0 {
        return Ok(());
    }
    let parts: Vec<&str> = request_line.split_whitespace().collect();
    if parts.len() < 2 {
        return Ok(());
    }
    let method = parts[0];
    let path = parts[1];
    let mut range_hdr: Option<String> = None;
    loop {
        let mut line = String::new();
        let n = reader.read_line(&mut line)?;
        if n == 0 || line == "\r\n" || line == "\n" {
            break;
        }
        if let Some((k, v)) = line.split_once(':') {
            if k.trim().eq_ignore_ascii_case("range") {
                range_hdr = Some(v.trim().to_string());
            }
        }
    }

    let token = path
        .strip_prefix("/s/")
        .and_then(|s| s.split('?').next())
        .and_then(|s| s.parse::<u64>().ok());

    let entry = token.and_then(|id| entries.lock().ok().and_then(|m| m.get(&id).cloned()));
    let Some(entry) = entry else {
        let _ = stream.write_all(b"HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n");
        return Ok(());
    };

    let total = entry.content_length;
    let (status_line, start, end) = if let Some(ref rh) = range_hdr {
        match parse_range_header(rh, total) {
            Some((s, e)) => ("HTTP/1.1 206 Partial Content", s, e),
            None => {
                let resp = format!(
                    "HTTP/1.1 416 Range Not Satisfiable\r\nContent-Range: bytes */{total}\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                );
                let _ = stream.write_all(resp.as_bytes());
                return Ok(());
            }
        }
    } else {
        ("HTTP/1.1 200 OK", 0, total - 1)
    };

    let len = end - start + 1;
    let mut headers = format!(
        "{status_line}\r\nContent-Type: {}\r\nContent-Length: {len}\r\nAccept-Ranges: bytes\r\nConnection: close\r\n",
        entry.content_type
    );
    if range_hdr.is_some() {
        headers.push_str(&format!("Content-Range: bytes {start}-{end}/{total}\r\n"));
    }
    headers.push_str("\r\n");
    stream.write_all(headers.as_bytes())?;
    stream.flush()?;

    if method.eq_ignore_ascii_case("HEAD") {
        return Ok(());
    }

    let mut pos = start;
    // Serve overlapping prefix straight from the pre-buffered RAM head chunk (<1 ms).
    let head_len = entry.head_chunk.len() as u64;
    if pos < head_len {
        let slice_end = (end + 1).min(head_len) as usize;
        stream.write_all(&entry.head_chunk[pos as usize..slice_end])?;
        pos = slice_end as u64;
    }

    while pos <= end {
        let chunk_end = (pos + STREAM_CHUNK_BYTES - 1).min(end);
        let chunk_url = ranged_url(&entry.url, pos, chunk_end);
        let ua = entry.user_agent.clone();

        let fetched = rt.block_on(async move {
            for attempt in 0..2 {
                let res = crate::http_client()
                    .get(&chunk_url)
                    .header("User-Agent", &ua)
                    .timeout(Duration::from_secs(10))
                    .send()
                    .await;
                if let Ok(resp) = res {
                    let code = resp.status().as_u16();
                    if code == 200 || code == 206 {
                        if let Ok(bytes) = resp.bytes().await {
                            if !bytes.is_empty() {
                                return Some(bytes);
                            }
                        }
                    }
                }
                if attempt == 0 {
                    tokio::time::sleep(Duration::from_millis(120)).await;
                }
            }
            None
        });

        let Some(bytes) = fetched else {
            break;
        };
        let remaining = (end - pos + 1) as usize;
        let to_write = bytes.len().min(remaining);
        if stream.write_all(&bytes[..to_write]).is_err() {
            // libmpv closed connection early (seek/skip/stop)
            break;
        }
        pos += to_write as u64;
    }

    let _ = stream.flush();
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_clen_from_googlevideo_only() {
        assert_eq!(
            parse_clen("https://rr1---sn-abc.googlevideo.com/videoplayback?itag=251&clen=3433755&c=ANDROID_VR"),
            Some(3_433_755)
        );
        assert_eq!(
            parse_clen("https://example.com/audio.flac?clen=1000"),
            None
        );
    }

    #[test]
    fn parses_http_range_headers_accurately() {
        assert_eq!(parse_range_header("bytes=0-1023", 5000), Some((0, 1023)));
        assert_eq!(parse_range_header("bytes=1024-", 5000), Some((1024, 4999)));
        assert_eq!(parse_range_header("bytes=-500", 5000), Some((4500, 4999)));
        assert_eq!(parse_range_header("bytes=6000-", 5000), None);
    }
}
