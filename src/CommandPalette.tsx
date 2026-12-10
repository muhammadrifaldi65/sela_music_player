import { useEffect, useMemo, useRef, useState } from "react";
import { invoke } from "@tauri-apps/api/core";
import { useTranslation } from "./i18n";
import { playTrack, type Track } from "./playback";
import { showToast } from "./toast";

type PlaylistItem = {
  id: number;
  name: string;
  track_count?: number;
};

type LocalAudioTrack = {
  path: string;
  title: string;
  folder: string;
  format: string;
  lossless: boolean;
};

let cachedLocalTracks: LocalAudioTrack[] = [];
let cachedLocalAt = 0;

type PaletteEntry = {
  id: string;
  kind: "playlist" | "liked" | "offline" | "local" | "action" | "youtube";
  title: string;
  subtitle: string;
  badge: string;
  run: () => void | Promise<void>;
};

export function CommandPalette({
  open,
  onClose,
  isDesktop,
  playlists,
  onOpenPlaylist,
  onNavigate,
  onOpenYoutubeSearch,
}: {
  open: boolean;
  onClose: () => void;
  isDesktop: boolean;
  playlists: PlaylistItem[];
  onOpenPlaylist: (id: number) => void;
  onNavigate: (page: string) => void;
  onOpenYoutubeSearch: (query: string) => void;
}) {
  const { t } = useTranslation();
  const dialogRef = useRef<HTMLDialogElement>(null);
  const inputRef = useRef<HTMLInputElement>(null);
  const [query, setQuery] = useState("");
  const [activeIndex, setActiveIndex] = useState(0);
  const [liked, setLiked] = useState<Track[]>([]);
  const [offline, setOffline] = useState<Track[]>([]);
  const [localTracks, setLocalTracks] = useState<LocalAudioTrack[]>([]);

  useEffect(() => {
    const dialog = dialogRef.current;
    if (!dialog) return;
    if (open && !dialog.open) {
      dialog.showModal();
      setQuery("");
      setActiveIndex(0);
      requestAnimationFrame(() => inputRef.current?.focus());
    }
    if (!open && dialog.open) {
      dialog.close();
    }
  }, [open]);

  useEffect(() => {
    if (!open) return;
    let alive = true;
    void invoke<Track[]>("liked_tracks")
      .then((rows) => {
        if (alive) setLiked(rows.slice(0, 80));
      })
      .catch(() => {});
    void invoke<{ track: Track }[]>("offline_tracks")
      .then((rows) => {
        if (alive) setOffline(rows.map((r) => r.track).slice(0, 80));
      })
      .catch(() => {});
    if (isDesktop) {
      const now = Date.now();
      if (cachedLocalTracks.length > 0 && now - cachedLocalAt < 45_000) {
        setLocalTracks(cachedLocalTracks);
      } else {
        void invoke<{ tracks: LocalAudioTrack[] }>("scan_local_library")
          .then((snap) => {
            const slice = snap.tracks.slice(0, 120);
            cachedLocalTracks = slice;
            cachedLocalAt = Date.now();
            if (alive) setLocalTracks(slice);
          })
          .catch(() => {});
      }
    }
    return () => {
      alive = false;
    };
  }, [open, isDesktop]);

  const results = useMemo<PaletteEntry[]>(() => {
    const q = query.trim().toLowerCase();
    const out: PaletteEntry[] = [];

    const actions: PaletteEntry[] = [
      {
        id: "act-home",
        kind: "action",
        title: t("Beranda"),
        subtitle: t("Rekomendasi adaptif & trending server wilayah"),
        badge: t("Navigasi"),
        run: () => onNavigate("home"),
      },
      {
        id: "act-smart-mixes",
        kind: "action",
        title: t("Mix Pintar"),
        subtitle: t("Campuran otomatis dari riwayat & lagu disukai"),
        badge: t("Koleksi"),
        run: () => onNavigate("smartmix"),
      },
      {
        id: "act-liked",
        kind: "action",
        title: t("Lagu yang Disukai"),
        subtitle: t("Koleksi lagu favoritmu"),
        badge: t("Koleksi"),
        run: () => onNavigate("liked"),
      },
      {
        id: "act-offline",
        kind: "action",
        title: t("Unduhan Offline"),
        subtitle: t("Putar musik tersimpan tanpa internet"),
        badge: t("Koleksi"),
        run: () => onNavigate("offline"),
      },
      ...(isDesktop
        ? [
            {
              id: "act-local",
              kind: "action" as const,
              title: t("Folder Musik Lokal"),
              subtitle: t("File FLAC, WAV, MP3 di komputer ini"),
              badge: "LOSSLESS",
              run: () => onNavigate("local"),
            },
            {
              id: "act-karaoke",
              kind: "action" as const,
              title: t("Layar Video Karaoke"),
              subtitle: t("Mode layar besar untuk video karaoke + kurangi vokal"),
              badge: t("Aksi"),
              run: () => window.dispatchEvent(new Event("open-karaoke")),
            },
          ]
        : []),
      {
        id: "act-drive",
        kind: "action",
        title: t("Mode Fokus / Berkendara"),
        subtitle: t("Tampilan tombol besar kontras tinggi agar aman di jalan"),
        badge: t("Aksi"),
        run: () => window.dispatchEvent(new Event("open-drive-mode")),
      },
      {
        id: "act-sleep",
        kind: "action",
        title: t("Timer Tidur"),
        subtitle: t("Hentikan musik otomatis dengan fade-out halus"),
        badge: t("Aksi"),
        run: () => window.dispatchEvent(new Event("open-sleep-timer")),
      },
      {
        id: "act-sync",
        kind: "action",
        title: t("Sinkronisasi Wi-Fi Lokal"),
        subtitle: t("Transfer playlist & selera musik antar Desktop dan Android"),
        badge: t("Aksi"),
        run: () => window.dispatchEvent(new Event("open-sync-dialog")),
      },
    ];

    if (q) {
      out.push({
        id: "yt-search",
        kind: "youtube",
        title: t("Cari “{query}” di YouTube Music", { query: query.trim() }),
        subtitle: t("Tekan Enter untuk membuka hasil pencarian penuh"),
        badge: "YouTube",
        run: () => onOpenYoutubeSearch(query.trim()),
      });
    }

    for (const pl of playlists) {
      if (!q || pl.name.toLowerCase().includes(q)) {
        out.push({
          id: `pl-${pl.id}`,
          kind: "playlist",
          title: pl.name,
          subtitle: t("{count} lagu", { count: pl.track_count ?? 0 }),
          badge: "Playlist",
          run: () => onOpenPlaylist(pl.id),
        });
      }
    }

    if (q) {
      for (const track of liked) {
        if (
          track.title.toLowerCase().includes(q) ||
          (track.channel ?? "").toLowerCase().includes(q)
        ) {
          out.push({
            id: `liked-${track.id}`,
            kind: "liked",
            title: track.title,
            subtitle: track.channel ?? "YouTube Music",
            badge: t("Disukai"),
            run: () => void playTrack(track),
          });
        }
      }
      for (const track of offline) {
        if (
          track.title.toLowerCase().includes(q) ||
          (track.channel ?? "").toLowerCase().includes(q)
        ) {
          if (!out.some((e) => e.id === `liked-${track.id}`)) {
            out.push({
              id: `off-${track.id}`,
              kind: "offline",
              title: track.title,
              subtitle: track.channel ?? "Offline",
              badge: "Offline",
              run: () => void playTrack(track),
            });
          }
        }
      }
      for (const item of localTracks) {
        if (
          item.title.toLowerCase().includes(q) ||
          item.folder.toLowerCase().includes(q) ||
          item.format.toLowerCase().includes(q)
        ) {
          out.push({
            id: `local-${item.path}`,
            kind: "local",
            title: item.title,
            subtitle: `${item.folder} · ${item.format}`,
            badge: item.lossless ? "LOSSLESS" : item.format,
            run: async () => {
              await invoke("play_local_file", { path: item.path });
              showToast(`${item.format} · ${item.title}`);
            },
          });
        }
      }
    }

    for (const act of actions) {
      if (
        !q ||
        act.title.toLowerCase().includes(q) ||
        act.subtitle.toLowerCase().includes(q)
      ) {
        out.push(act);
      }
    }

    return out.slice(0, 14);
  }, [
    query,
    playlists,
    liked,
    offline,
    localTracks,
    isDesktop,
    t,
    onNavigate,
    onOpenPlaylist,
    onOpenYoutubeSearch,
  ]);

  useEffect(() => {
    setActiveIndex(0);
  }, [query]);

  function execute(entry: PaletteEntry | undefined) {
    if (!entry) return;
    onClose();
    void entry.run();
  }

  return (
    <dialog
      ref={dialogRef}
      className="command-palette"
      aria-label={t("Pencarian Cepat")}
      onClose={onClose}
      onCancel={(e) => {
        e.preventDefault();
        onClose();
      }}
      onClick={(e) => {
        if (e.target === dialogRef.current) onClose();
      }}
    >
      <div className="palette-input-row">
        <svg
          width="18"
          height="18"
          viewBox="0 0 24 24"
          fill="none"
          stroke="currentColor"
          strokeWidth="2"
          strokeLinecap="round"
          strokeLinejoin="round"
          aria-hidden="true"
        >
          <circle cx="11" cy="11" r="7" />
          <path d="m20 20-4.35-4.35" />
        </svg>
        <input
          ref={inputRef}
          type="search"
          value={query}
          placeholder={t("Cari playlist, lagu lokal, aksi cepat, atau ketik lagu YouTube…")}
          onChange={(e) => setQuery(e.target.value)}
          onKeyDown={(e) => {
            if (e.key === "ArrowDown") {
              e.preventDefault();
              setActiveIndex((i) => Math.min(results.length - 1, i + 1));
            } else if (e.key === "ArrowUp") {
              e.preventDefault();
              setActiveIndex((i) => Math.max(0, i - 1));
            } else if (e.key === "Enter") {
              e.preventDefault();
              execute(results[activeIndex] ?? results[0]);
            }
          }}
        />
        <kbd>Esc</kbd>
      </div>

      <ul className="palette-list" role="listbox">
        {results.map((entry, idx) => (
          <li key={entry.id}>
            <button
              type="button"
              role="option"
              aria-selected={idx === activeIndex}
              className={idx === activeIndex ? "palette-item is-active" : "palette-item"}
              onMouseEnter={() => setActiveIndex(idx)}
              onClick={() => execute(entry)}
            >
              <span className="palette-item-copy">
                <strong>{entry.title}</strong>
                <small>{entry.subtitle}</small>
              </span>
              <span
                className={
                  entry.badge === "LOSSLESS"
                    ? "palette-badge is-lossless"
                    : "palette-badge"
                }
              >
                {entry.badge}
              </span>
            </button>
          </li>
        ))}
      </ul>
    </dialog>
  );
}
