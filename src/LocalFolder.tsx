import { useEffect, useState } from "react";
import { invoke } from "@tauri-apps/api/core";
import { errorText, useTranslation } from "./i18n";
import { showToast } from "./toast";

type LocalAudioTrack = {
  path: string;
  title: string;
  folder: string;
  format: string;
  lossless: boolean;
  sizeBytes: number;
};

type LocalLibrarySnapshot = {
  folders: string[];
  tracks: LocalAudioTrack[];
  totalBytes: number;
};

function formatSize(bytes: number): string {
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(0)} KB`;
  if (bytes < 1024 * 1024 * 1024) return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
  return `${(bytes / (1024 * 1024 * 1024)).toFixed(2)} GB`;
}

export function LocalFolder() {
  const { t } = useTranslation();
  const [data, setData] = useState<LocalLibrarySnapshot>({
    folders: [],
    tracks: [],
    totalBytes: 0,
  });
  const [loading, setLoading] = useState(true);
  const [filter, setFilter] = useState("");
  const [onlyLossless, setOnlyLossless] = useState(false);
  const [activePath, setActivePath] = useState<string | null>(null);
  const [error, setError] = useState("");

  async function scan() {
    setLoading(true);
    setError("");
    try {
      const snap = await invoke<LocalLibrarySnapshot>("scan_local_library");
      setData(snap);
    } catch (e) {
      setError(errorText(e));
    } finally {
      setLoading(false);
    }
  }

  useEffect(() => {
    void scan();
  }, []);

  async function addFolder() {
    setError("");
    try {
      const updated = await invoke<LocalLibrarySnapshot | null>("pick_local_folder");
      if (updated) {
        setData(updated);
        showToast(
          t("Folder ditambahkan ({count} file audio).", {
            count: updated.tracks.length,
          }),
        );
      }
    } catch (e) {
      setError(errorText(e));
    }
  }

  async function removeFolder(path: string) {
    try {
      const updated = await invoke<LocalLibrarySnapshot>("remove_local_folder", {
        path,
      });
      setData(updated);
      showToast(t("Folder dihapus dari daftar."));
    } catch (e) {
      setError(errorText(e));
    }
  }

  async function playQueue(list: LocalAudioTrack[], startIndex: number, shuffle = false) {
    if (!list.length) return;
    try {
      setError("");
      const name = await invoke<string>("play_local_queue", {
        paths: list.map((t) => t.path),
        startIndex,
        shuffle,
      });
      const chosen = shuffle ? null : list[startIndex];
      setActivePath(chosen?.path ?? null);
      showToast(
        shuffle
          ? t("Memutar acak {count} lagu lokal ({name})", {
              count: list.length,
              name,
            })
          : chosen?.lossless
            ? `LOSSLESS · ${chosen.format}: ${chosen.title}`
            : t("Memutar file lokal: {name}", { name }),
      );
    } catch (e) {
      setError(errorText(e));
    }
  }

  const q = filter.trim().toLowerCase();
  const visible = data.tracks.filter((item) => {
    if (onlyLossless && !item.lossless) return false;
    if (!q) return true;
    return (
      item.title.toLowerCase().includes(q) ||
      item.folder.toLowerCase().includes(q) ||
      item.format.toLowerCase().includes(q)
    );
  });

  const losslessCount = data.tracks.filter((t) => t.lossless).length;

  return (
    <section className="special-collection" aria-label={t("Folder Musik Lokal")}>
      <div className="special-hero special-hero-local">
        <div className="special-hero-badge" aria-hidden="true">
          <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.9" strokeLinecap="round" strokeLinejoin="round">
            <path d="M4 7a2 2 0 0 1 2-2h4l2 2h6a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V7Z" />
          </svg>
        </div>
        <div className="special-hero-copy">
          <span className="special-hero-eyebrow">{t("Perpustakaan Lossless & Lokal")}</span>
          <h2>{t("Folder Musik Lokal")}</h2>
          <p>
            {t("{count} file audio ({lossless} Lossless) · {size}", {
              count: data.tracks.length,
              lossless: losslessCount,
              size: formatSize(data.totalBytes),
            })}
          </p>
          <div className="special-hero-actions">
            {visible.length > 0 && (
              <>
                <button
                  type="button"
                  className="primary-button"
                  onClick={() => void playQueue(visible, 0, false)}
                >
                  ▶ {t("Putar semua")}
                </button>
                <button
                  type="button"
                  className="secondary-action-btn"
                  onClick={() => void playQueue(visible, 0, true)}
                >
                  ⇄ {t("Acak & putar")}
                </button>
              </>
            )}
            <button
              type="button"
              className={visible.length > 0 ? "secondary-action-btn" : "primary-button"}
              onClick={() => void addFolder()}
            >
              + {t("Tambah folder musik")}
            </button>
            <button
              type="button"
              className="secondary-action-btn"
              onClick={() => void scan()}
            >
              {t("Pindai ulang")}
            </button>
          </div>
        </div>
      </div>

      {data.folders.length > 0 && (
        <div className="local-folder-chips">
          {data.folders.map((folder) => (
            <span key={folder} className="local-folder-chip">
              <span title={folder}>{folder}</span>
              <button
                type="button"
                aria-label={t("Hapus folder")}
                onClick={() => void removeFolder(folder)}
              >
                ✕
              </button>
            </span>
          ))}
        </div>
      )}

      {data.tracks.length > 0 && (
        <div className="local-filter-row">
          <input
            type="search"
            value={filter}
            onChange={(e) => setFilter(e.target.value)}
            placeholder={t("Cari file FLAC, WAV, MP3…")}
            aria-label={t("Cari file FLAC, WAV, MP3…")}
          />
          <div className="home-chips">
            <button
              type="button"
              aria-pressed={!onlyLossless}
              onClick={() => setOnlyLossless(false)}
            >
              {t("Semua")}
            </button>
            <button
              type="button"
              aria-pressed={onlyLossless}
              onClick={() => setOnlyLossless(true)}
            >
              {t("Lossless saja")} ({losslessCount})
            </button>
          </div>
        </div>
      )}

      {error && <p role="alert">{error}</p>}

      {loading ? (
        <p className="empty-state">{t("Memindai folder musik lokal…")}</p>
      ) : visible.length === 0 ? (
        <div className="empty-state">
          <p>
            {data.folders.length === 0
              ? t("Tambahkan folder musik dari komputermu (FLAC, WAV, ALAC, MP3, M4A) untuk memutar koleksi lokal tanpa internet.")
              : t("Tidak ada file audio yang cocok.")}
          </p>
        </div>
      ) : (
        <ul className="collection-track-list">
          {visible.map((item, idx) => (
            <li
              key={item.path}
              className={
                activePath === item.path
                  ? "collection-track-row is-playing-local"
                  : "collection-track-row"
              }
            >
              <span className="collection-track-index">{idx + 1}</span>
              <button
                type="button"
                className="collection-track-play"
                onClick={() => void playQueue(visible, idx, false)}
              >
                <span className="local-format-tile" aria-hidden="true">
                  {item.format}
                </span>
                <span className="collection-track-meta">
                  <strong>{item.title}</strong>
                  <small>
                    {item.folder} · {formatSize(item.sizeBytes)}
                  </small>
                </span>
              </button>
              <span
                className={
                  item.lossless ? "audio-quality-pill is-lossless" : "audio-quality-pill"
                }
              >
                {item.lossless ? `LOSSLESS · ${item.format}` : item.format}
              </span>
              <span />
            </li>
          ))}
        </ul>
      )}
    </section>
  );
}
