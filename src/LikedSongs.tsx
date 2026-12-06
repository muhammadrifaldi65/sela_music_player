import { useEffect, useState } from "react";
import { invoke } from "@tauri-apps/api/core";
import { errorText, useTranslation } from "./i18n";
import { playTrack, type Entry, type Track } from "./playback";
import { PlaylistPicker } from "./PlaylistPicker";
import { submitTrackFeedback } from "./GenreDiscovery";
import { useOfflineIds } from "./offlineStore";
import { showToast } from "./toast";

export function LikedSongs() {
  const { t } = useTranslation();
  const offlineIds = useOfflineIds();
  const [tracks, setTracks] = useState<Track[]>([]);
  const [loading, setLoading] = useState(true);
  const [filter, setFilter] = useState("");
  const [notice, setNotice] = useState("");
  const [error, setError] = useState("");
  const [picker, setPicker] = useState<Track | null>(null);
  const [savingId, setSavingId] = useState<string | null>(null);

  async function load() {
    try {
      setError("");
      const rows = await invoke<Track[]>("liked_tracks");
      setTracks(rows);
    } catch (e) {
      setError(errorText(e));
    } finally {
      setLoading(false);
    }
  }

  useEffect(() => {
    void load();
    const onChanged = () => void load();
    window.addEventListener("feedback-changed", onChanged);
    window.addEventListener("library-changed", onChanged);
    return () => {
      window.removeEventListener("feedback-changed", onChanged);
      window.removeEventListener("library-changed", onChanged);
    };
  }, []);

  async function playAll(shuffle: boolean) {
    try {
      setError("");
      const entries = await invoke<Entry[]>("play_liked_tracks", { shuffle });
      window.dispatchEvent(new Event("queue-changed"));
      if (entries[0]) await playTrack(entries[0].track, entries[0].entry_id);
    } catch (e) {
      setError(errorText(e));
    }
  }

  async function saveOffline(track: Track) {
    if (savingId) return;
    setSavingId(track.id);
    setError("");
    setNotice(t("Menyimpan {title} ke offline…", { title: track.title }));
    try {
      await invoke("save_offline_track", {
        track: { ...track, channel: track.channel ?? null },
      });
      showToast(t("Tersimpan offline: {title}", { title: track.title }));
      setNotice("");
      window.dispatchEvent(new Event("offline-changed"));
    } catch (e) {
      setNotice("");
      setError(errorText(e));
    } finally {
      setSavingId(null);
    }
  }

  const query = filter.trim().toLowerCase();
  const visible = query
    ? tracks.filter(
        (item) =>
          item.title.toLowerCase().includes(query) ||
          (item.channel ?? "").toLowerCase().includes(query),
      )
    : tracks;

  return (
    <section className="special-collection" aria-label={t("Lagu yang Disukai")}>
      <div className="special-hero special-hero-liked">
        <div className="special-hero-badge" aria-hidden="true">
          <svg viewBox="0 0 24 24" fill="currentColor">
            <path d="M12 21.35l-1.45-1.32C5.4 15.36 2 12.28 2 8.5 2 5.42 4.42 3 7.5 3c1.74 0 3.41.81 4.5 2.09C13.09 3.81 14.76 3 16.5 3 19.58 3 22 5.42 22 8.5c0 3.78-3.4 6.86-8.55 11.54L12 21.35Z" />
          </svg>
        </div>
        <div className="special-hero-copy">
          <span className="special-hero-eyebrow">{t("Playlist otomatis")}</span>
          <h2>{t("Lagu yang Disukai")}</h2>
          <p>
            {t("{count} lagu favorit · Dipakai untuk melatih rekomendasi Beranda", {
              count: tracks.length,
            })}
          </p>
          <div className="special-hero-actions">
            <button
              type="button"
              className="primary-button"
              disabled={tracks.length === 0}
              onClick={() => void playAll(false)}
            >
              {t("Putar semua")}
            </button>
            <button
              type="button"
              className="secondary-action-btn"
              disabled={tracks.length < 2}
              onClick={() => void playAll(true)}
            >
              {t("Acak & putar")}
            </button>
          </div>
        </div>
      </div>

      {tracks.length > 3 && (
        <div className="special-filter-bar">
          <input
            type="search"
            value={filter}
            onChange={(e) => setFilter(e.target.value)}
            placeholder={t("Filter lagu yang disukai…")}
            aria-label={t("Filter lagu yang disukai…")}
          />
        </div>
      )}

      {notice && (
        <p className="special-notice" role="status">
          {notice}
        </p>
      )}
      {error && <p role="alert">{error}</p>}

      {loading ? (
        <p className="empty-state">{t("Memuat lagu yang disukai…")}</p>
      ) : visible.length === 0 ? (
        <div className="empty-state">
          <p>
            {tracks.length === 0
              ? t(
                  "Belum ada lagu yang disukai. Tekan tombol jempol/suka saat memutar lagu agar masuk ke sini.",
                )
              : t("Tidak ada lagu yang cocok dengan filter.")}
          </p>
        </div>
      ) : (
        <ul className="collection-track-list">
          {visible.map((track, idx) => (
            <li key={track.id} className="collection-track-row">
              <span className="collection-track-index">{idx + 1}</span>
              <button
                type="button"
                className="collection-track-play"
                onClick={() =>
                  void playTrack(track).catch((e) => setError(errorText(e)))
                }
              >
                <img
                  src={`https://i.ytimg.com/vi/${track.id}/mqdefault.jpg`}
                  alt=""
                  loading="lazy"
                />
                <span className="collection-track-meta">
                  <strong>
                    {track.title}
                    {offlineIds.has(track.id) && (
                      <span className="offline-dot-badge" title={t("Tersedia offline")}>
                        ↓
                      </span>
                    )}
                  </strong>
                  <small>{track.channel ?? t("Artis tidak diketahui")}</small>
                </span>
              </button>
              <button
                type="button"
                className="collection-unlike-btn"
                title={t("Hapus suka")}
                aria-label={t("Hapus suka")}
                onClick={() =>
                  void submitTrackFeedback(track, 0).catch((e) =>
                    setError(errorText(e)),
                  )
                }
              >
                <svg viewBox="0 0 24 24" fill="currentColor" aria-hidden="true">
                  <path d="M12 21.35l-1.45-1.32C5.4 15.36 2 12.28 2 8.5 2 5.42 4.42 3 7.5 3c1.74 0 3.41.81 4.5 2.09C13.09 3.81 14.76 3 16.5 3 19.58 3 22 5.42 22 8.5c0 3.78-3.4 6.86-8.55 11.54L12 21.35Z" />
                </svg>
              </button>
              <details
                className="track-menu"
                onKeyDown={(event) => {
                  if (event.key === "Escape") {
                    event.currentTarget.open = false;
                    event.currentTarget.querySelector("summary")?.focus();
                  }
                }}
                onBlur={(event) => {
                  if (!event.currentTarget.contains(event.relatedTarget))
                    event.currentTarget.open = false;
                }}
              >
                <summary
                  aria-label={t("Tindakan untuk {title}", {
                    title: track.title,
                  })}
                >
                  <svg
                    width="16"
                    height="16"
                    viewBox="0 0 24 24"
                    fill="currentColor"
                    aria-hidden="true"
                  >
                    <circle cx="6" cy="12" r="1.7" />
                    <circle cx="12" cy="12" r="1.7" />
                    <circle cx="18" cy="12" r="1.7" />
                  </svg>
                </summary>
                <div className="track-menu-actions">
                  <button
                    onClick={(event) => {
                      const menu = event.currentTarget.closest("details");
                      if (menu) menu.open = false;
                      void saveOffline(track);
                    }}
                  >
                    {savingId === track.id
                      ? t("Menyimpan offline…")
                      : t("Simpan offline")}
                  </button>
                  <button
                    onClick={async (event) => {
                      const menu = event.currentTarget.closest("details");
                      if (menu) menu.open = false;
                      try {
                        await invoke("enqueue_next", {
                          track: { ...track, channel: track.channel ?? null },
                        });
                        window.dispatchEvent(new Event("queue-changed"));
                        setNotice(
                          t("Akan diputar berikutnya: {title}", {
                            title: track.title,
                          }),
                        );
                      } catch (e) {
                        setError(errorText(e));
                      }
                    }}
                  >
                    {t("Putar berikutnya")}
                  </button>
                  <button
                    onClick={async (event) => {
                      const menu = event.currentTarget.closest("details");
                      if (menu) menu.open = false;
                      try {
                        const entries = await invoke<Entry[]>(
                          "start_song_radio",
                          {
                            track: {
                              ...track,
                              channel: track.channel ?? null,
                            },
                          },
                        );
                        window.dispatchEvent(new Event("queue-changed"));
                        if (entries[0])
                          await playTrack(entries[0].track, entries[0].entry_id);
                      } catch (e) {
                        setError(errorText(e));
                      }
                    }}
                  >
                    {t("Mulai radio dari lagu ini")}
                  </button>
                  <button
                    onClick={(event) => {
                      const menu = event.currentTarget.closest("details");
                      if (menu) menu.open = false;
                      setPicker(track);
                    }}
                  >
                    {t("Tambah ke playlist")}
                  </button>
                  <button
                    onClick={(event) => {
                      const menu = event.currentTarget.closest("details");
                      if (menu) menu.open = false;
                      void submitTrackFeedback(track, 0).catch((e) =>
                        setError(errorText(e)),
                      );
                    }}
                  >
                    {t("Hapus suka")}
                  </button>
                </div>
              </details>
            </li>
          ))}
        </ul>
      )}

      {picker && (
        <PlaylistPicker
          track={picker}
          onClose={() => setPicker(null)}
          onAdded={() =>
            setNotice(
              t("{title} ditambahkan ke playlist.", { title: picker.title }),
            )
          }
        />
      )}
    </section>
  );
}
