import { useEffect, useState } from "react";
import { invoke } from "@tauri-apps/api/core";
import { errorText, useTranslation } from "./i18n";
import { playTrack, type Entry, type Track } from "./playback";
import { showToast } from "./toast";

export type OfflineTrack = {
  id: string;
  title: string;
  channel: string | null;
  sizeBytes: number;
  savedAt: number;
};

export type OfflineLibrary = {
  items: OfflineTrack[];
  totalBytes: number;
};

function formatBytes(bytes: number): string {
  if (bytes < 1024) return `${bytes} B`;
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`;
  return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
}

export function OfflineTracks() {
  const { t } = useTranslation();
  const [library, setLibrary] = useState<OfflineLibrary>({
    items: [],
    totalBytes: 0,
  });
  const [loading, setLoading] = useState(true);
  const [filter, setFilter] = useState("");
  const [notice, setNotice] = useState("");
  const [error, setError] = useState("");

  async function load() {
    try {
      setError("");
      const data = await invoke<OfflineLibrary>("offline_tracks");
      setLibrary(data);
    } catch (e) {
      setError(errorText(e));
    } finally {
      setLoading(false);
    }
  }

  useEffect(() => {
    void load();
    const onChanged = () => void load();
    window.addEventListener("offline-changed", onChanged);
    return () => window.removeEventListener("offline-changed", onChanged);
  }, []);

  async function playAll(shuffle: boolean) {
    try {
      setError("");
      const entries = await invoke<Entry[]>("play_offline_tracks", { shuffle });
      window.dispatchEvent(new Event("queue-changed"));
      if (entries[0]) await playTrack(entries[0].track, entries[0].entry_id);
    } catch (e) {
      setError(errorText(e));
    }
  }

  async function removeItem(item: OfflineTrack) {
    try {
      setError("");
      await invoke("remove_offline_track", { videoId: item.id });
      showToast(t("Dihapus dari offline: {title}", { title: item.title }));
      window.dispatchEvent(new Event("offline-changed"));
    } catch (e) {
      setError(errorText(e));
    }
  }

  async function openLocalAudio() {
    try {
      setError("");
      const opened = await invoke<string | null>("open_local");
      if (opened) {
        showToast(t("Memutar file lokal: {name}", { name: opened }));
      }
    } catch (e) {
      setError(errorText(e));
    }
  }

  async function clearAllOffline() {
    if (!library.items.length) return;
    if (
      !confirm(
        t("Hapus semua {count} lagu offline dari perangkat ini?", {
          count: library.items.length,
        }),
      )
    )
      return;
    try {
      setError("");
      const removed = await invoke<number>("clear_all_offline_tracks");
      showToast(t("{count} file audio offline dihapus.", { count: removed }));
      window.dispatchEvent(new Event("offline-changed"));
    } catch (e) {
      setError(errorText(e));
    }
  }

  const query = filter.trim().toLowerCase();
  const visible = query
    ? library.items.filter(
        (item) =>
          item.title.toLowerCase().includes(query) ||
          (item.channel ?? "").toLowerCase().includes(query),
      )
    : library.items;

  return (
    <section className="special-collection" aria-label={t("Unduhan Offline")}>
      <div className="special-hero special-hero-offline">
        <div className="special-hero-badge" aria-hidden="true">
          <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round">
            <path d="M12 3v12" />
            <path d="m7 10 5 5 5-5" />
            <path d="M4 19h16" />
          </svg>
        </div>
        <div className="special-hero-copy">
          <span className="special-hero-eyebrow">{t("Mode Offline")}</span>
          <h2>{t("Unduhan Offline")}</h2>
          <p>
            {t("{count} lagu tersimpan ({size}) · Dapat diputar tanpa internet", {
              count: library.items.length,
              size: formatBytes(library.totalBytes),
            })}
          </p>
          <div className="special-hero-actions">
            <button
              type="button"
              className="primary-button"
              disabled={library.items.length === 0}
              onClick={() => void playAll(false)}
            >
              {t("Putar semua offline")}
            </button>
            <button
              type="button"
              className="secondary-action-btn"
              disabled={library.items.length < 2}
              onClick={() => void playAll(true)}
            >
              {t("Acak & putar")}
            </button>
            <button
              type="button"
              className="secondary-action-btn"
              onClick={() => void openLocalAudio()}
            >
              {t("Putar file lokal")}
            </button>
            {library.items.length > 0 && (
              <button
                type="button"
                className="sleep-cancel-btn"
                onClick={() => void clearAllOffline()}
              >
                {t("Hapus semua")}
              </button>
            )}
          </div>
        </div>
      </div>

      {library.items.length > 3 && (
        <div className="special-filter-bar">
          <input
            type="search"
            value={filter}
            onChange={(e) => setFilter(e.target.value)}
            placeholder={t("Filter unduhan offline…")}
            aria-label={t("Filter unduhan offline…")}
          />
        </div>
      )}

      {notice && <p className="special-notice" role="status">{notice}</p>}
      {error && <p role="alert">{error}</p>}

      {loading ? (
        <p className="empty-state">{t("Memuat daftar offline…")}</p>
      ) : visible.length === 0 ? (
        <div className="empty-state">
          <p>
            {library.items.length === 0
              ? t("Belum ada audio offline. Pilih menu titik tiga (…) pada lagu mana pun lalu klik “Simpan offline”.")
              : t("Tidak ada lagu yang cocok dengan filter.")}
          </p>
        </div>
      ) : (
        <ul className="collection-track-list">
          {visible.map((item, idx) => {
            const track: Track = {
              id: item.id,
              title: item.title,
              channel: item.channel,
            };
            return (
              <li key={item.id} className="collection-track-row">
                <span className="collection-track-index">{idx + 1}</span>
                <button
                  type="button"
                  className="collection-track-play"
                  onClick={() =>
                    void playTrack(track).catch((e) => setError(errorText(e)))
                  }
                >
                  <img
                    src={`https://i.ytimg.com/vi/${item.id}/mqdefault.jpg`}
                    alt=""
                    loading="lazy"
                  />
                  <span className="collection-track-meta">
                    <strong>{item.title}</strong>
                    <small>
                      {item.channel ?? t("Artis tidak diketahui")} ·{" "}
                      {formatBytes(item.sizeBytes)}
                    </small>
                  </span>
                </button>
                <span className="offline-pill" title={t("Tersedia offline")}>
                  {t("Offline")}
                </span>
                <button
                  type="button"
                  className="collection-remove-btn"
                  title={t("Hapus dari offline")}
                  aria-label={t("Hapus dari offline")}
                  onClick={() => void removeItem(item)}
                >
                  ✕
                </button>
              </li>
            );
          })}
        </ul>
      )}
    </section>
  );
}
