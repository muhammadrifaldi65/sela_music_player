import { useTranslation, t as tr, errorText } from "./i18n";
import { useEffect, useRef, useState } from "react";
import { invoke } from "@tauri-apps/api/core";
import { playPlaylist, playTrack, playback, type Entry } from "./playback";
import { useOfflineIds } from "./offlineStore";
import { openChannel } from "./ChannelView";
import { showToast } from "./toast";
export function PlaylistTracks({
  playlist,
}: {
  playlist: { id: number; name: string };
}) {
  const { t: tr, locale } = useTranslation();
  const offlineIds = useOfflineIds();
  const [entries, setEntries] = useState<Entry[]>([]),
    [error, setError] = useState(""),
    [notice, setNotice] = useState(""),
    [filter, setFilter] = useState(""),
    [busy, setBusy] = useState(false),
    [loading, setLoading] = useState(true),
    [playing, setPlaying] = useState(playback.loading),
    [batchOffline, setBatchOffline] = useState<{ done: number; total: number } | null>(null);
  const cancelBatchRef = useRef(false);
  useEffect(() => {
    let active = true;
    let request = 0;
    async function update() {
      const version = ++request;
      try {
        const rows = await invoke<Entry[]>("playlist_tracks", {
          playlistId: playlist.id,
        });
        if (active && version === request) {
          setEntries(rows);
          setError("");
        }
      } catch (e) {
        if (active && version === request) setError(errorText(e));
      } finally {
        if (active && version === request) setLoading(false);
      }
    }
    void update();
    const changed = () => void update();
    const playbackChanged = () => setPlaying(playback.loading);
    window.addEventListener("library-changed", changed);
    window.addEventListener("playback-changed", playbackChanged);
    return () => {
      active = false;
      window.removeEventListener("library-changed", changed);
      window.removeEventListener("playback-changed", playbackChanged);
    };
  }, [playlist.id]);
  async function move(from: number, to: number) {
    if (busy || from < 0 || to < 0 || to >= entries.length || from === to)
      return;
    const next = [...entries];
    const [entry] = next.splice(from, 1);
    next.splice(to, 0, entry);
    setBusy(true);
    try {
      await invoke("reorder_tracks", {
        playlistId: playlist.id,
        ids: next.map((e) => e.entry_id),
      });
      setEntries(next);
      setError("");
      window.dispatchEvent(new Event("library-changed"));
    } catch (e) {
      setError(errorText(e));
    } finally {
      setBusy(false);
    }
  }
  async function sortBy(by: "title" | "artist" | "newest") {
    if (busy || entries.length < 2) return;
    setBusy(true);
    setError("");
    setNotice("");
    try {
      const next = await invoke<Entry[]>("sort_playlist", {
        playlistId: playlist.id,
        by,
      });
      setEntries(next);
      setNotice(tr("Urutan playlist diperbarui."));
      window.dispatchEvent(new Event("library-changed"));
    } catch (e) {
      setError(errorText(e));
    } finally {
      setBusy(false);
    }
  }
  async function deduplicate() {
    if (busy || entries.length < 2) return;
    setBusy(true);
    setError("");
    setNotice("");
    try {
      const removed = await invoke<number>("deduplicate_playlist", {
        playlistId: playlist.id,
      });
      const rows = await invoke<Entry[]>("playlist_tracks", {
        playlistId: playlist.id,
      });
      setEntries(rows);
      setNotice(
        removed > 0
          ? tr("{count} lagu duplikat dihapus.", { count: removed })
          : tr("Tidak ada lagu duplikat di playlist ini."),
      );
      if (removed > 0) window.dispatchEvent(new Event("library-changed"));
    } catch (e) {
      setError(errorText(e));
    } finally {
      setBusy(false);
    }
  }
  async function playShuffled() {
    if (!entries.length || busy || playing) return;
    setError("");
    try {
      const shuffled = await invoke<Entry[]>("play_playlist_shuffled", {
        playlistId: playlist.id,
      });
      window.dispatchEvent(new Event("queue-changed"));
      if (shuffled[0]) {
        await playTrack(shuffled[0].track, shuffled[0].entry_id);
      }
      showToast(tr("Memutar playlist secara acak."));
    } catch (e) {
      setError(errorText(e));
    }
  }
  async function downloadAllOffline() {
    if (batchOffline) {
      cancelBatchRef.current = true;
      return;
    }
    const uniqueTracks = entries
      .map((e) => e.track)
      .filter((t, idx, arr) => arr.findIndex((x) => x.id === t.id) === idx)
      .filter((t) => !offlineIds.has(t.id));
    if (uniqueTracks.length === 0) {
      showToast(tr("Semua lagu di playlist ini sudah tersimpan offline."));
      return;
    }
    cancelBatchRef.current = false;
    setBatchOffline({ done: 0, total: uniqueTracks.length });
    let saved = 0;
    for (let i = 0; i < uniqueTracks.length; i += 1) {
      if (cancelBatchRef.current) break;
      const track = uniqueTracks[i];
      try {
        await invoke("save_offline_track", {
          track: { ...track, channel: track.channel ?? null },
        });
        saved += 1;
        window.dispatchEvent(new Event("offline-changed"));
      } catch {
        // continue with remaining tracks
      }
      setBatchOffline({ done: i + 1, total: uniqueTracks.length });
    }
    setBatchOffline(null);
    showToast(
      cancelBatchRef.current
        ? tr("Unduhan playlist dihentikan ({saved} lagu tersimpan).", { saved })
        : tr("{saved} lagu disimpan offline.", { saved }),
    );
  }
  const query = filter.trim().toLowerCase();
  const visibleEntries = query
    ? entries.filter(
        (e) =>
          e.track.title.toLowerCase().includes(query) ||
          (e.track.channel ?? "").toLowerCase().includes(query),
      )
    : entries;
  return (
    <section
      className="playlist-detail"
      aria-label={tr("Isi playlist {name}", { name: playlist.name })}
      aria-busy={loading || busy}
    >
      <div className="playlist-hero">
        {entries[0] ? (
          <img
            src={`https://i.ytimg.com/vi/${entries[0].track.id}/hqdefault.jpg`}
            alt=""
          />
        ) : (
          <div className="cover" aria-hidden="true">
            {playlist.name.slice(0, 1)}
          </div>
        )}
        <div>
          <p className="playlist-hero-eyebrow">{tr("Playlist pribadi")}</p>
          <h2>{playlist.name}</h2>
          <p>
            {tr("{count} lagu · tersimpan di perangkat", {
              count: entries.length,
            })}
          </p>
          <div className="playlist-hero-actions">
            <button
              className="playlist-play-all"
              disabled={!entries.length || playing || busy || loading}
              onClick={() =>
                void playPlaylist(playlist.id)
                  .then(() => setError(""))
                  .catch((e) => setError(errorText(e)))
              }
            >
              <svg width="14" height="14" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true">
                <path d="M8 5v14l11-7z" />
              </svg>
              {tr("Putar semua")}
            </button>
            {entries.length >= 2 && (
              <button
                type="button"
                className="secondary-action-btn"
                disabled={playing || busy || loading}
                onClick={() => void playShuffled()}
              >
                {tr("Acak & putar")}
              </button>
            )}
            {entries.length > 0 && (
              <button
                type="button"
                className="secondary-action-btn"
                disabled={loading}
                onClick={() => void downloadAllOffline()}
              >
                {batchOffline
                  ? tr("Mengunduh {done}/{total}… (Batal)", {
                      done: batchOffline.done,
                      total: batchOffline.total,
                    })
                  : tr("Unduh semua offline")}
              </button>
            )}
            {entries.length >= 2 && (
              <div className="playlist-organize-bar">
                <button
                  type="button"
                  disabled={busy}
                  onClick={() => void sortBy("title")}
                >
                  {tr("Urutkan A–Z")}
                </button>
                <button
                  type="button"
                  disabled={busy}
                  onClick={() => void sortBy("artist")}
                >
                  {tr("Urutkan Artis")}
                </button>
                <button
                  type="button"
                  disabled={busy}
                  onClick={() => void sortBy("newest")}
                >
                  {tr("Terbaru")}
                </button>
                <button
                  type="button"
                  disabled={busy}
                  onClick={() => void deduplicate()}
                >
                  {tr("Hapus duplikat")}
                </button>
              </div>
            )}
          </div>
        </div>
      </div>
      {entries.length > 4 && (
        <div className="special-filter-bar">
          <input
            type="search"
            value={filter}
            onChange={(e) => setFilter(e.target.value)}
            placeholder={tr("Cari lagu di dalam playlist…")}
            aria-label={tr("Cari lagu di dalam playlist…")}
          />
        </div>
      )}
      {notice && (
        <p className="home-notice" role="status">
          {notice}
        </p>
      )}
      {loading ? (
        <p role="status">{tr("Memuat lagu…")}</p>
      ) : (
        !entries.length && (
          <p>
            {tr("Tambahkan lagu dari pencarian untuk mengisi playlist ini.")}
          </p>
        )
      )}
      <ol className="playlist-song-list">
        {visibleEntries.map((entry, index) => (
          <li
            key={entry.entry_id}
            draggable={!busy}
            onDragStart={(e) =>
              e.dataTransfer.setData("text/plain", String(entry.entry_id))
            }
            onDragOver={(e) => e.preventDefault()}
            onDrop={(e) => {
              e.preventDefault();
              const from = entries.findIndex(
                (r) =>
                  r.entry_id === Number(e.dataTransfer.getData("text/plain")),
              );
              void move(from, index);
            }}
          >
            <span className="song-index">{index + 1}</span>
            <img
              src={`https://i.ytimg.com/vi/${entry.track.id}/mqdefault.jpg`}
              alt=""
            />
            <button
              className="song-title"
              onClick={() =>
                void playTrack(entry.track).catch((e) => setError(errorText(e)))
              }
            >
              <strong>
                {entry.track.title}
                {offlineIds.has(entry.track.id) && (
                  <span className="offline-dot-badge" title={tr("Tersedia offline")}>
                    ↓
                  </span>
                )}
              </strong>
              <span>{entry.track.channel ?? "YouTube"}</span>
            </button>
            <details>
              <summary
                aria-label={tr("Tindakan untuk {title}", {
                  title: entry.track.title,
                })}
              >
                •••
              </summary>
              <div className="song-actions">
                <button
                  disabled={busy || index === 0}
                  onClick={() => void move(index, index - 1)}
                >
                  {tr("Pindah ke atas")}
                </button>
                <button
                  disabled={busy || index === entries.length - 1}
                  onClick={() => void move(index, index + 1)}
                >
                  {tr("Pindah ke bawah")}
                </button>
                <button
                  onClick={async (event) => {
                    const menu = event.currentTarget.closest("details");
                    if (menu) menu.open = false;
                    try {
                      setNotice(
                        tr("Menyiapkan radio dari “{title}”…", {
                          title: entry.track.title,
                        }),
                      );
                      const radioEntries = await invoke<Entry[]>("start_song_radio", {
                        track: entry.track,
                      });
                      window.dispatchEvent(new Event("queue-changed"));
                      if (radioEntries[0]) {
                        await playTrack(
                          radioEntries[0].track,
                          radioEntries[0].entry_id,
                        );
                      }
                      setNotice(
                        tr("Radio dimulai dari “{title}” ({count} lagu).", {
                          title: entry.track.title,
                          count: radioEntries.length,
                        }),
                      );
                    } catch (e) {
                      setError(errorText(e));
                    }
                  }}
                >
                  {tr("Mulai radio dari lagu ini")}
                </button>
                {entry.track.channel && (
                  <button
                    onClick={(event) => {
                      const menu = event.currentTarget.closest("details");
                      if (menu) menu.open = false;
                      openChannel(entry.track.channel, entry.track.id);
                    }}
                  >
                    {tr("Lihat channel uploader")}
                  </button>
                )}
                <button
                  onClick={async (event) => {
                    const menu = event.currentTarget.closest("details");
                    if (menu) menu.open = false;
                    try {
                      setNotice(
                        tr("Menyimpan {title} ke offline…", {
                          title: entry.track.title,
                        }),
                      );
                      await invoke("save_offline_track", {
                        track: {
                          ...entry.track,
                          channel: entry.track.channel ?? null,
                        },
                      });
                      window.dispatchEvent(new Event("offline-changed"));
                      showToast(
                        tr("Tersimpan offline: {title}", {
                          title: entry.track.title,
                        }),
                      );
                      setNotice("");
                    } catch (e) {
                      setNotice("");
                      setError(errorText(e));
                    }
                  }}
                >
                  {tr("Simpan offline")}
                </button>
                <button
                  onClick={async (event) => {
                    const menu = event.currentTarget.closest("details");
                    if (menu) menu.open = false;
                    try {
                      await invoke("enqueue_next", { track: entry.track });
                      window.dispatchEvent(new Event("queue-changed"));
                    } catch (e) {
                      setError(errorText(e));
                    }
                  }}
                >
                  {tr("Putar berikutnya")}
                </button>
                <button
                  onClick={async () => {
                    try {
                      await invoke("enqueue", { track: entry.track });
                      window.dispatchEvent(new Event("queue-changed"));
                    } catch (e) {
                      setError(errorText(e));
                    }
                  }}
                >
                  {tr("Tambah ke antrean")}
                </button>
                <button
                  disabled={busy}
                  onClick={async () => {
                    setBusy(true);
                    try {
                      await invoke("remove_track", { entryId: entry.entry_id });
                      setEntries((rows) =>
                        rows.filter((r) => r.entry_id !== entry.entry_id),
                      );
                      setError("");
                      window.dispatchEvent(new Event("library-changed"));
                    } catch (e) {
                      setError(errorText(e));
                    } finally {
                      setBusy(false);
                    }
                  }}
                >
                  {tr("Hapus dari playlist")}
                </button>
              </div>
            </details>
          </li>
        ))}
      </ol>
      {error && <p role="alert">{error}</p>}
    </section>
  );
}
