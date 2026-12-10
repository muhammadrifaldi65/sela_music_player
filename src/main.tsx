import { I18nProvider, useTranslation, errorText } from "./i18n";
import React, { useEffect, useState } from "react";
import { createRoot } from "react-dom/client";
import { invoke } from "@tauri-apps/api/core";
import "./styles.css";
import { Search } from "./Search";
import { Transport } from "./Transport";
import { PlaylistTracks } from "./PlaylistTracks";
import { RenamePlaylist } from "./RenamePlaylist";
import { Queue } from "./Queue";
import { Home, History } from "./Discovery";
import { NowPlaying } from "./NowPlaying";
import { CommunityPlaylists } from "./CommunityPlaylists";
import { Discord } from "./Discord";
import { PreferenceGate } from "./Genres";
import { Settings } from "./SettingsDialog";
import { ImportPlaylistDialog } from "./ImportPlaylistDialog";
import { EqualizerDialog } from "./EqualizerDialog";
import { SleepTimerDialog } from "./SleepTimerDialog";
import { SyncDialog } from "./SyncDialog";
import { ShortcutsDialog } from "./ShortcutsDialog";
import { WhatsNewDialog, shouldShowWhatsNew } from "./WhatsNewDialog";
import {
  UpdateDialog,
  isUpdateVersionSkipped,
  type UpdateCheckResult,
} from "./UpdateDialog";
import { LikedSongs } from "./LikedSongs";
import { OfflineTracks } from "./OfflineTracks";
import { KaraokeView } from "./KaraokeView";
import { ChannelView, type ChannelTarget } from "./ChannelView";
import { LocalFolder } from "./LocalFolder";
import { SmartMixes } from "./SmartMixes";
import { CommandPalette } from "./CommandPalette";
import { DriveMode } from "./DriveMode";
import { MiniPlayer } from "./MiniPlayer";
import { SelaIcon } from "./SelaIcon";
import { ToastHost, showToast } from "./toast";
import { useSettings } from "./settings";
import { platform } from "./playback";
import { initializeLyrics } from "./lyricState";
import { initializeSleepTimer } from "./sleepTimer";
import { initializeCrossfade } from "./crossfade";
import { initializeLastSession } from "./lastSession";
import { initializeKeyboardShortcuts } from "./shortcuts";
import { initializeOfflineStore } from "./offlineStore";
import { initializeAbLoop } from "./abLoop";

initializeLyrics();
initializeSleepTimer();
initializeCrossfade();
initializeLastSession();
initializeKeyboardShortcuts();
initializeOfflineStore();
initializeAbLoop();

type Playlist = {
  id: number;
  name: string;
  cover_video_id?: string | null;
  track_count?: number;
};

function NavIcon({ id }: { id: string }) {
  switch (id) {
    case "home":
      return (
        <svg viewBox="0 0 24 24" aria-hidden="true">
          <path d="M3.5 10.5 12 3.5l8.5 7V19a1.8 1.8 0 0 1-1.8 1.8h-4.4v-5.6a1.3 1.3 0 0 0-1.3-1.3h-2a1.3 1.3 0 0 0-1.3 1.3v5.6H5.3A1.8 1.8 0 0 1 3.5 19v-8.5Z" />
        </svg>
      );
    case "search":
      return (
        <svg viewBox="0 0 24 24" aria-hidden="true">
          <circle cx="10.75" cy="10.75" r="6.75" />
          <path d="m15.8 15.8 4.45 4.45" />
        </svg>
      );
    case "community":
      return (
        <svg viewBox="0 0 24 24" aria-hidden="true">
          <circle cx="9" cy="8" r="3.2" />
          <path d="M3.5 19.2c.5-3 2.8-4.7 5.5-4.7s5 1.7 5.5 4.7" />
          <circle cx="16.4" cy="9.2" r="2.4" />
          <path d="M16.2 14.7c2.1.2 3.9 1.5 4.3 4.1" />
        </svg>
      );
    case "history":
      return (
        <svg viewBox="0 0 24 24" aria-hidden="true">
          <circle cx="12" cy="12" r="8.25" />
          <path d="M12 7.5V12l3.2 2" />
        </svg>
      );
    default:
      return (
        <svg viewBox="0 0 24 24" aria-hidden="true">
          <rect x="4" y="5" width="16" height="14" rx="2.5" />
          <path d="M10.5 15V9.5l5-1.1V14" />
          <circle cx="9.2" cy="15.2" r="1.3" fill="currentColor" stroke="none" />
          <circle cx="14.2" cy="14.1" r="1.3" fill="currentColor" stroke="none" />
        </svg>
      );
  }
}

function App() {
  const { t: tr } = useTranslation();
  useSettings();
  const [settingsOpen, setSettingsOpen] = useState(false);
  const [eqOpen, setEqOpen] = useState(false);
  const [sleepOpen, setSleepOpen] = useState(false);
  const [syncOpen, setSyncOpen] = useState(false);
  const [shortcutsOpen, setShortcutsOpen] = useState(false);
  const [whatsNewOpen, setWhatsNewOpen] = useState(() => shouldShowWhatsNew());
  const [availableUpdate, setAvailableUpdate] =
    useState<UpdateCheckResult | null>(null);
  const [karaokeOpen, setKaraokeOpen] = useState(false);
  const [paletteOpen, setPaletteOpen] = useState(false);
  const [driveOpen, setDriveOpen] = useState(false);
  const [channelTarget, setChannelTarget] = useState<ChannelTarget | null>(null);
  const [previousPage, setPreviousPage] = useState("home");
  const [miniMode, setMiniMode] = useState(false);
  const [isDesktop, setIsDesktop] = useState(true);
  const [importOpen, setImportOpen] = useState(false);
  const [importNotice, setImportNotice] = useState("");

  useEffect(() => {
    void platform
      .then((value) => {
        document.documentElement.dataset.platform = value;
        const isDesk = value !== "android";
        setIsDesktop(isDesk);
        if (!isDesk) {
          const savedQuality = localStorage.getItem("sela.audioQuality");
          if (savedQuality && ["saver", "standard", "highest"].includes(savedQuality)) {
            void invoke("set_mobile_audio_quality", { quality: savedQuality }).catch(() => {});
          }
        }
      })
      .catch(() => {});
  }, []);

  useEffect(() => {
    const preventContextMenu = (event: MouseEvent) => event.preventDefault();
    document.addEventListener("contextmenu", preventContextMenu);
    return () => document.removeEventListener("contextmenu", preventContextMenu);
  }, []);

  const [compact, setCompact] = useState(
    () => localStorage.getItem("sidebar-compact") === "true",
  );
  const [items, setItems] = useState<Playlist[]>([]),
    [name, setName] = useState(""),
    [error, setError] = useState(""),
    [page, setPage] = useState("home"),
    [queueOpen, setQueueOpen] = useState(false),
    [selected, setSelected] = useState<number | null>(null),
    [mobileRegion, setMobileRegion] = useState("Indonesia"),
    [mobileCreateOpen, setMobileCreateOpen] = useState(false);

  async function refresh() {
    const lists = await invoke<Playlist[]>("playlists");
    setItems(lists);
    setSelected((id) => (lists.some((p) => p.id === id) ? id : null));
  }

  useEffect(() => {
    const changed = () => void refresh().catch((e) => setError(errorText(e)));
    changed();
    window.addEventListener("library-changed", changed);
    const syncRegion = (event?: Event) => {
      const detail = (event as CustomEvent<string> | undefined)?.detail;
      if (detail) {
        setMobileRegion(detail);
        return;
      }
      void invoke<{ regionLabel?: string }>("get_discovery_profile")
        .then((p) => {
          if (p.regionLabel) setMobileRegion(p.regionLabel);
        })
        .catch(() => {});
    };
    syncRegion();
    window.addEventListener("region-changed", syncRegion);
    return () => {
      window.removeEventListener("library-changed", changed);
      window.removeEventListener("region-changed", syncRegion);
    };
  }, []);

  useEffect(() => {
    const toggle = () => setQueueOpen((v) => !v);
    const key = (event: KeyboardEvent) => {
      if (document.querySelector("dialog[open]")) return;
      if (event.key === "Escape") setQueueOpen(false);
      if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === "k") {
        event.preventDefault();
        setPaletteOpen((v) => !v);
      }
    };
    window.addEventListener("keydown", key);
    window.addEventListener("toggle-queue", toggle);
    return () => {
      window.removeEventListener("keydown", key);
      window.removeEventListener("toggle-queue", toggle);
    };
  }, []);

  useEffect(() => {
    const open = (event: Event) => {
      setSelected((event as CustomEvent<number>).detail);
      setPage("library");
    };
    const openSleep = () => setSleepOpen(true);
    const openSync = () => setSyncOpen(true);
    const openShortcuts = () => setShortcutsOpen(true);
    const openWhatsNew = () => setWhatsNewOpen(true);
    const openUpdate = (event: Event) => {
      const detail = (event as CustomEvent<UpdateCheckResult>).detail;
      if (detail?.updateAvailable) setAvailableUpdate(detail);
    };
    const openKaraoke = () => {
      if (document.body.classList.contains("now-playing-open")) {
        window.dispatchEvent(new Event("toggle-now-playing"));
      }
      setDriveOpen(false);
      setKaraokeOpen(true);
    };
    const openDrive = () => {
      if (document.body.classList.contains("now-playing-open")) {
        window.dispatchEvent(new Event("toggle-now-playing"));
      }
      setKaraokeOpen(false);
      setDriveOpen(true);
    };
    const openChannelPage = (event: Event) => {
      const detail = (event as CustomEvent<ChannelTarget>).detail;
      if (!detail?.name) return;
      if (document.body.classList.contains("now-playing-open")) {
        window.dispatchEvent(new Event("toggle-now-playing"));
      }
      setKaraokeOpen(false);
      setChannelTarget(detail);
      setPage((cur) => {
        if (cur !== "channel") setPreviousPage(cur);
        return "channel";
      });
    };
    window.addEventListener("open-playlist", open);
    window.addEventListener("open-sleep-timer", openSleep);
    window.addEventListener("open-sync-dialog", openSync);
    window.addEventListener("open-shortcuts-dialog", openShortcuts);
    window.addEventListener("open-whats-new", openWhatsNew);
    window.addEventListener("open-update-dialog", openUpdate);
    window.addEventListener("open-karaoke", openKaraoke);
    window.addEventListener("open-drive-mode", openDrive);
    window.addEventListener("open-channel", openChannelPage);
    return () => {
      window.removeEventListener("open-playlist", open);
      window.removeEventListener("open-sleep-timer", openSleep);
      window.removeEventListener("open-sync-dialog", openSync);
      window.removeEventListener("open-shortcuts-dialog", openShortcuts);
      window.removeEventListener("open-whats-new", openWhatsNew);
      window.removeEventListener("open-update-dialog", openUpdate);
      window.removeEventListener("open-karaoke", openKaraoke);
      window.removeEventListener("open-drive-mode", openDrive);
      window.removeEventListener("open-channel", openChannelPage);
    };
  }, []);

  useEffect(() => {
    // Silent background update check against GitHub Releases 3.5s after launch
    const timer = setTimeout(() => {
      void invoke<UpdateCheckResult>("check_app_update")
        .then((res) => {
          if (res.updateAvailable && !isUpdateVersionSkipped(res.latestVersion)) {
            setAvailableUpdate(res);
          }
        })
        .catch(() => {});
    }, 3500);
    return () => clearTimeout(timer);
  }, []);

  useEffect(() => {
    const win = window as Window & { __selaHandleBack?: () => boolean };
    win.__selaHandleBack = () => {
      if (driveOpen) { setDriveOpen(false); return true; }
      if (paletteOpen) { setPaletteOpen(false); return true; }
      if (availableUpdate) { setAvailableUpdate(null); return true; }
      if (whatsNewOpen) { setWhatsNewOpen(false); return true; }
      if (shortcutsOpen) { setShortcutsOpen(false); return true; }
      if (syncOpen) { setSyncOpen(false); return true; }
      if (sleepOpen) { setSleepOpen(false); return true; }
      if (importOpen) { setImportOpen(false); return true; }
      if (eqOpen) { setEqOpen(false); return true; }
      if (settingsOpen) { setSettingsOpen(false); return true; }
      if (document.querySelector("dialog[open]")) {
        const openDialog = document.querySelector<HTMLDialogElement>("dialog[open]");
        openDialog?.close();
        return true;
      }
      if (document.body.classList.contains("now-playing-open")) {
        window.dispatchEvent(new Event("toggle-now-playing"));
        return true;
      }
      if (queueOpen) {
        setQueueOpen(false);
        return true;
      }
      if (page === "channel") {
        setChannelTarget(null);
        setPage(previousPage || "home");
        return true;
      }
      if (page === "library" && selected !== null) {
        setSelected(null);
        return true;
      }
      if (page !== "home") {
        setPage("home");
        return true;
      }
      return false;
    };
    return () => {
      delete win.__selaHandleBack;
    };
  }, [driveOpen, paletteOpen, availableUpdate, whatsNewOpen, shortcutsOpen, syncOpen, sleepOpen, importOpen, eqOpen, settingsOpen, queueOpen, page, selected]);

  function openPlaylist(id: number) {
    setSelected(id);
    setPage("library");
  }

  function goToSearch() {
    if (isDesktop) {
      setPaletteOpen(true);
    } else {
      setPage("search");
      requestAnimationFrame(() => document.getElementById("search")?.focus());
    }
  }

  function openYoutubeSearch(query: string) {
    setPage("search");
    setTimeout(() => {
      window.dispatchEvent(new CustomEvent("open-search-query", { detail: query }));
    }, 40);
  }

  async function create(e: React.FormEvent) {
    e.preventDefault();
    try {
      const id = await invoke<number>("create_playlist", { name });
      setName("");
      setError("");
      await refresh();
      openPlaylist(id);
      window.dispatchEvent(new Event("library-changed"));
    } catch (e) {
      setError(errorText(e));
    }
  }

  async function remove(playlist: Playlist) {
    if (!confirm(tr("Hapus playlist “{name}”?", { name: playlist.name })))
      return;
    try {
      await invoke("delete_playlist", { id: playlist.id });
      await refresh();
      window.dispatchEvent(new Event("library-changed"));
    } catch (e) {
      setError(errorText(e));
    }
  }

  async function toggleMiniPlayer(next: boolean) {
    try {
      await invoke("set_mini_player", { enabled: next });
      setMiniMode(next);
      if (next) {
        setQueueOpen(false);
        setSettingsOpen(false);
        setEqOpen(false);
      }
    } catch (e) {
      setError(errorText(e));
    }
  }

  const list = items.find((p) => p.id === selected);

  if (miniMode) {
    return <MiniPlayer onExit={() => void toggleMiniPlayer(false)} />;
  }

  return (
    <>
      <div className={compact ? "shell sidebar-compact" : "shell"}>
        <aside>
          <div className="brand-row" data-tauri-drag-region>
            <div className="brand-mark" data-tauri-drag-region>
              <SelaIcon size={28} className="brand-sela-icon" />
              <h1>
                Sela<span>By PGM Community</span>
              </h1>
            </div>
            <button
              className="nav-toggle"
              aria-label={tr("Ringkas navigasi")}
              aria-expanded={!compact}
              onClick={() => {
                setCompact(!compact);
                localStorage.setItem("sidebar-compact", String(!compact));
              }}
            >
              <svg viewBox="0 0 24 24" aria-hidden="true">
                <rect x="3" y="4" width="18" height="16" rx="3" />
                <path d="M9 4v16M5.7 8.5h1.1M5.7 12h1.1M5.7 15.5h1.1" />
              </svg>
            </button>
          </div>

          <button
            type="button"
            className="sidebar-search-btn"
            onClick={goToSearch}
            aria-label={tr("Cari musik")}
          >
            <svg viewBox="0 0 24 24" aria-hidden="true">
              <circle cx="11" cy="11" r="7" />
              <path d="m20 20-4.35-4.35" />
            </svg>
            <span>{tr("Cari")}</span>
            <kbd>Ctrl+K</kbd>
          </button>

          <p className="nav-section-label">{tr("Navigasi")}</p>
          <nav aria-label={tr("Navigasi")}>
            {Object.entries({
              home: "Home",
              search: "Cari musik",
              community: "Komunitas",
              history: "Riwayat",
              library: "Playlist saya",
            }).map(([id, label]) => (
              <button
                key={id}
                title={tr(label)}
                aria-label={tr(label)}
                onClick={() => {
                  setPage(id);
                  if (id === "library") setSelected(null);
                }}
                aria-current={
                  page === id && (id !== "library" || !list)
                    ? "page"
                    : undefined
                }
              >
                <NavIcon id={id} />
                <span className="nav-label">{tr(label)}</span>
              </button>
            ))}
          </nav>

          <nav className="sidebar-playlists" aria-label={tr("Playlist saya")}>
            <p className="nav-section-label">{tr("Playlist saya")}</p>
            <div className="sidebar-playlists-list">
              <button
                title={tr("Lagu yang Disukai")}
                onClick={() => {
                  setSelected(null);
                  setPage("liked");
                }}
                aria-current={page === "liked" ? "page" : undefined}
              >
                <span className="sidebar-playlist-dot sidebar-pin-liked" aria-hidden="true">
                  <svg viewBox="0 0 24 24" fill="currentColor" stroke="none">
                    <path d="M12 21.35l-1.45-1.32C5.4 15.36 2 12.28 2 8.5 2 5.42 4.42 3 7.5 3c1.74 0 3.41.81 4.5 2.09C13.09 3.81 14.76 3 16.5 3 19.58 3 22 5.42 22 8.5c0 3.78-3.4 6.86-8.55 11.54L12 21.35Z" />
                  </svg>
                </span>
                <span className="sidebar-playlist-name">{tr("Lagu yang Disukai")}</span>
              </button>
              <button
                title={tr("Unduhan Offline")}
                onClick={() => {
                  setSelected(null);
                  setPage("offline");
                }}
                aria-current={page === "offline" ? "page" : undefined}
              >
                <span className="sidebar-playlist-dot sidebar-pin-offline" aria-hidden="true">
                  <svg viewBox="0 0 24 24">
                    <path d="M12 4v11" />
                    <path d="m7.5 10.5 4.5 4.5 4.5-4.5" />
                    <path d="M5 19h14" />
                  </svg>
                </span>
                <span className="sidebar-playlist-name">{tr("Unduhan Offline")}</span>
              </button>
              <button
                title={tr("Mix Pintar")}
                onClick={() => {
                  setSelected(null);
                  setPage("smartmix");
                }}
                aria-current={page === "smartmix" ? "page" : undefined}
              >
                <span className="sidebar-playlist-dot sidebar-pin-mix" aria-hidden="true">
                  <svg viewBox="0 0 24 24">
                    <path d="M12 3l1.6 3.8L17.5 8.5l-3.9 1.6L12 14l-1.6-3.9-3.9-1.6 3.9-1.7L12 3Z" />
                  </svg>
                </span>
                <span className="sidebar-playlist-name">{tr("Mix Pintar")}</span>
              </button>
              {isDesktop && (
                <button
                  title={tr("Folder Musik Lokal")}
                  onClick={() => {
                    setSelected(null);
                    setPage("local");
                  }}
                  aria-current={page === "local" ? "page" : undefined}
                >
                  <span className="sidebar-playlist-dot sidebar-pin-local" aria-hidden="true">
                    <svg viewBox="0 0 24 24">
                      <path d="M4 7a2 2 0 0 1 2-2h4l2 2h6a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V7Z" />
                    </svg>
                  </span>
                  <span className="sidebar-playlist-name">{tr("Folder Lokal")}</span>
                </button>
              )}
              {items.map((p) => (
                <button
                  key={p.id}
                  title={p.name}
                  onClick={() => openPlaylist(p.id)}
                  aria-current={
                    page === "library" && selected === p.id
                      ? "page"
                      : undefined
                  }
                >
                  <span className="sidebar-playlist-dot" aria-hidden="true">
                    {p.cover_video_id ? (
                      <img
                        className="sidebar-playlist-thumb"
                        src={`https://i.ytimg.com/vi/${p.cover_video_id}/mqdefault.jpg`}
                        alt=""
                        loading="lazy"
                      />
                    ) : (
                      <svg viewBox="0 0 24 24">
                        <path d="M4 7h10M4 12h7M4 17h7" />
                        <path d="M15.5 16.5V9.2l4.5-1v6.8" />
                        <circle cx="14" cy="16.8" r="1.7" fill="currentColor" stroke="none" />
                        <circle cx="18.5" cy="15.4" r="1.7" fill="currentColor" stroke="none" />
                      </svg>
                    )}
                  </span>
                  <span className="sidebar-playlist-name">{p.name}</span>
                </button>
              ))}
            </div>
          </nav>

          <p className="privacy">
            {tr("Tersimpan di perangkat ini.")}
            <br />
            {tr("Akun eksternal opsional.")}
          </p>
        </aside>

        <main>
          <header className="mobile-header">
            <div className="mobile-brand">
              <span className="mobile-brand-badge">
                <SelaIcon size={24} />
              </span>
              <div className="mobile-brand-copy">
                <strong>Sela</strong>
                <span>{mobileRegion}</span>
              </div>
            </div>
            <div className="header-actions">
              <Discord controlsOnly />
              <button
                type="button"
                className="mobile-header-icon"
                aria-label={tr("Segarkan Home")}
                title={tr("Segarkan Home")}
                onClick={() => {
                  window.dispatchEvent(new Event("sela-refresh-home"));
                  void refresh().catch(() => {});
                }}
              >
                <svg viewBox="0 0 24 24" aria-hidden="true">
                  <path d="M21 12a9 9 0 1 1-2.64-6.36" />
                  <path d="M21 3v6h-6" />
                </svg>
              </button>
              <button
                className="settings-open"
                aria-label={tr("Pengaturan")}
                title={tr("Pengaturan")}
                onClick={() => setSettingsOpen(true)}
              >
                <svg viewBox="0 0 24 24" aria-hidden="true">
                  <circle cx="12" cy="12" r="3" />
                  <path d="M19.4 15a1.65 1.65 0 0 0 .33 1.82l.06.06a2 2 0 1 1-2.83 2.83l-.06-.06a1.65 1.65 0 0 0-1.82-.33 1.65 1.65 0 0 0-1 1.51V21a2 2 0 1 1-4 0v-.09A1.65 1.65 0 0 0 9 19.4a1.65 1.65 0 0 0-1.82.33l-.06.06a2 2 0 1 1-2.83-2.83l.06-.06a1.65 1.65 0 0 0 .33-1.82 1.65 1.65 0 0 0-1.51-1H3a2 2 0 1 1 0-4h.09A1.65 1.65 0 0 0 4.6 9a1.65 1.65 0 0 0-.33-1.82l-.06-.06a2 2 0 1 1 2.83-2.83l.06.06a1.65 1.65 0 0 0 1.82.33H9a1.65 1.65 0 0 0 1-1.51V3a2 2 0 1 1 4 0v.09a1.65 1.65 0 0 0 1 1.51 1.65 1.65 0 0 0 1.82-.33l.06-.06a2 2 0 1 1 2.83 2.83l-.06.06a1.65 1.65 0 0 0-.33 1.82V9c.26.6.79 1 1.51 1H21a2 2 0 1 1 0 4h-.09a1.65 1.65 0 0 0-1.51 1Z" />
                </svg>
                <span className="settings-open-label">{tr("Pengaturan")}</span>
              </button>
            </div>
          </header>

          <div hidden={page !== "home"}>{page === "home" && <Home />}</div>
          <div hidden={page !== "search"}>
            <Search />
          </div>
          <div hidden={page !== "history"}>
            <History />
          </div>
          {page === "community" && <CommunityPlaylists />}
          {page === "liked" && <LikedSongs />}
          {page === "offline" && <OfflineTracks />}
          {page === "smartmix" && <SmartMixes />}
          {page === "local" && isDesktop && <LocalFolder />}
          {page === "channel" && channelTarget && (
            <ChannelView
              target={channelTarget}
              onBack={() => {
                setChannelTarget(null);
                setPage(previousPage || "home");
              }}
            />
          )}

          <div hidden={page !== "library"}>
            {error && <p role="alert">{error}</p>}
            {list ? (
              <>
                <button
                  className="playlist-back-btn"
                  onClick={() => setSelected(null)}
                >
                  ‹ {tr("Kembali ke playlist")}
                </button>
                <PlaylistTracks key={list.id} playlist={list} />
                <div className="playlist-management">
                  <RenamePlaylist
                    key={`${list.id}:${list.name}`}
                    id={list.id}
                    name={list.name}
                    onSaved={refresh}
                  />
                  <button onClick={() => void remove(list)}>
                    {tr("Hapus playlist")}
                  </button>
                </div>
              </>
            ) : (
              <>
                <div
                  className={
                    mobileCreateOpen
                      ? "library-header is-mobile-create-open"
                      : "library-header"
                  }
                >
                  <div className="library-title-row">
                    <div>
                      <h2>{tr("Playlist saya")}</h2>
                      <p className="library-subtitle">
                        {tr("Tersimpan di perangkat ini · {count} playlist", {
                          count: items.length,
                        })}
                      </p>
                    </div>
                    <button
                      type="button"
                      className="mobile-new-playlist-btn"
                      onClick={() => setMobileCreateOpen((v) => !v)}
                    >
                      {mobileCreateOpen ? tr("Tutup") : `+ ${tr("Baru")}`}
                    </button>
                  </div>
                  <div className="library-header-tools">
                    <form className="library-create-form" onSubmit={create}>
                      <label htmlFor="name">{tr("Nama playlist")}</label>
                      <div className="form-row">
                        <input
                          id="name"
                          value={name}
                          onChange={(e) => setName(e.target.value)}
                          required
                          maxLength={120}
                          placeholder={tr("Perjalanan pulang")}
                        />
                        <button className="primary-button" type="submit">
                          {tr("Buat playlist")}
                        </button>
                      </div>
                    </form>
                    <button
                      type="button"
                      className="import-external-trigger"
                      onClick={() => {
                        setImportNotice("");
                        setImportOpen(true);
                      }}
                    >
                      <svg
                        width="16"
                        height="16"
                        viewBox="0 0 24 24"
                        fill="none"
                        stroke="currentColor"
                        strokeWidth="2"
                        strokeLinecap="round"
                        strokeLinejoin="round"
                        aria-hidden="true"
                      >
                        <path d="M12 3v12m0 0-4-4m4 4 4-4" />
                        <path d="M4 17v2a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2v-2" />
                      </svg>
                      {tr("Impor Spotify / YT Music")}
                    </button>
                    <button
                      type="button"
                      className="import-external-trigger"
                      onClick={() => {
                        void invoke<string | null>("open_local")
                          .then((opened) => {
                            if (opened) {
                              showToast(
                                tr("Memutar file lokal: {name}", {
                                  name: opened,
                                }),
                              );
                            }
                          })
                          .catch((e) => setError(errorText(e)));
                      }}
                    >
                      <svg
                        width="16"
                        height="16"
                        viewBox="0 0 24 24"
                        fill="none"
                        stroke="currentColor"
                        strokeWidth="2"
                        strokeLinecap="round"
                        strokeLinejoin="round"
                        aria-hidden="true"
                      >
                        <path d="M4 7a2 2 0 0 1 2-2h4l2 2h6a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V7Z" />
                      </svg>
                      {tr("Putar file lokal")}
                    </button>
                  </div>
                </div>
                {importNotice && (
                  <p className="home-notice" role="status">
                    {importNotice}
                  </p>
                )}

                <div className="special-shortcuts">
                  <button
                    type="button"
                    className="special-shortcut-card special-shortcut-liked"
                    onClick={() => setPage("liked")}
                  >
                    <span className="special-shortcut-icon" aria-hidden="true">♥</span>
                    <span>
                      <strong>{tr("Lagu yang Disukai")}</strong>
                      <small>{tr("Koleksi otomatis dari lagu favoritmu")}</small>
                    </span>
                  </button>
                  <button
                    type="button"
                    className="special-shortcut-card special-shortcut-offline"
                    onClick={() => setPage("offline")}
                  >
                    <span className="special-shortcut-icon" aria-hidden="true">↓</span>
                    <span>
                      <strong>{tr("Unduhan Offline")}</strong>
                      <small>{tr("Putar audio tersimpan tanpa internet")}</small>
                    </span>
                  </button>
                  <button
                    type="button"
                    className="special-shortcut-card special-shortcut-mix"
                    onClick={() => setPage("smartmix")}
                  >
                    <span className="special-shortcut-icon" aria-hidden="true">✦</span>
                    <span>
                      <strong>{tr("Mix Pintar")}</strong>
                      <small>{tr("Top 25 & mix suasana hati otomatis")}</small>
                    </span>
                  </button>
                  {isDesktop && (
                    <button
                      type="button"
                      className="special-shortcut-card special-shortcut-local"
                      onClick={() => setPage("local")}
                    >
                      <span className="special-shortcut-icon" aria-hidden="true">♪</span>
                      <span>
                        <strong>{tr("Folder Lokal")}</strong>
                        <small>{tr("Koleksi FLAC, WAV & MP3 lokal")}</small>
                      </span>
                    </button>
                  )}
                </div>

                {!items.length && (
                  <p>
                    {tr(
                      "Belum ada playlist. Buat koleksi pertama untuk menyimpan lagu favorit.",
                    )}
                  </p>
                )}

                <section aria-label="Playlist" className="playlists">
                  {items.map((p) => (
                    <article key={p.id}>
                      <button
                        className="playlist-card-open"
                        onClick={() => openPlaylist(p.id)}
                        aria-label={tr("Buka playlist {name}", {
                          name: p.name,
                        })}
                      >
                        <span className="cover" aria-hidden="true">
                          {p.cover_video_id ? (
                            <img
                              src={`https://i.ytimg.com/vi/${p.cover_video_id}/hqdefault.jpg`}
                              alt=""
                              loading="lazy"
                            />
                          ) : (
                            <svg viewBox="0 0 80 80">
                              <path d="M32 54V24l28-6v30M32 30l28-6" />
                              <ellipse cx="24" cy="55" rx="8" ry="6" />
                              <ellipse cx="52" cy="49" rx="8" ry="6" />
                            </svg>
                          )}
                        </span>
                        <span className="playlist-card-copy">
                          <h3>{p.name}</h3>
                          <span>
                            {p.track_count
                              ? tr("{count} lagu", { count: p.track_count })
                              : tr("Buka playlist")}
                          </span>
                        </span>
                        <span className="playlist-card-chevron" aria-hidden="true">›</span>
                      </button>
                      <div className="playlist-card-actions">
                        <RenamePlaylist
                          key={`${p.id}:${p.name}`}
                          id={p.id}
                          name={p.name}
                          onSaved={refresh}
                        />
                        <button onClick={() => void remove(p)}>
                          {tr("Hapus playlist")}
                        </button>
                      </div>
                    </article>
                  ))}
                </section>
              </>
            )}
          </div>
        </main>
      </div>

      <div className={queueOpen ? "queue-container open" : "queue-container"}>
        <div className="queue-drawer-bar">
          <button className="queue-close" onClick={() => setQueueOpen(false)}>
            × {tr("Tutup antrean")}
          </button>
        </div>
        <Queue />
      </div>

      <Transport
        queueOpen={queueOpen}
        onOpenSettings={() => setSettingsOpen(true)}
        onOpenEqualizer={isDesktop ? () => setEqOpen(true) : undefined}
        onOpenKaraoke={isDesktop ? () => setKaraokeOpen(true) : undefined}
        onOpenSleepTimer={() => setSleepOpen(true)}
        onToggleMiniPlayer={
          isDesktop ? () => void toggleMiniPlayer(true) : undefined
        }
      />
      {isDesktop && (
        <KaraokeView
          open={karaokeOpen}
          onClose={() => setKaraokeOpen(false)}
        />
      )}
      <DriveMode open={driveOpen} onClose={() => setDriveOpen(false)} />
      <CommandPalette
        open={paletteOpen}
        onClose={() => setPaletteOpen(false)}
        isDesktop={isDesktop}
        playlists={items}
        onOpenPlaylist={(id) => openPlaylist(id)}
        onNavigate={(next) => setPage(next)}
        onOpenYoutubeSearch={(q) => openYoutubeSearch(q)}
      />
      {settingsOpen && <Settings onClose={() => setSettingsOpen(false)} />}
      {eqOpen && <EqualizerDialog onClose={() => setEqOpen(false)} />}
      <SleepTimerDialog open={sleepOpen} onClose={() => setSleepOpen(false)} />
      <SyncDialog open={syncOpen} onClose={() => setSyncOpen(false)} />
      <ShortcutsDialog
        open={shortcutsOpen}
        onClose={() => setShortcutsOpen(false)}
      />
      <WhatsNewDialog
        open={whatsNewOpen}
        onClose={() => setWhatsNewOpen(false)}
      />
      <UpdateDialog
        update={availableUpdate}
        isDesktop={isDesktop}
        onClose={() => setAvailableUpdate(null)}
      />
      <ToastHost />
      {importOpen && (
        <ImportPlaylistDialog
          onClose={() => setImportOpen(false)}
          onImported={(result) => {
            setImportOpen(false);
            setImportNotice(
              result.skipped > 0
                ? tr("“{name}” diimpor: {imported} lagu ({skipped} dilewati).", {
                    name: result.name,
                    imported: result.imported,
                    skipped: result.skipped,
                  })
                : tr("“{name}” diimpor: {imported} lagu.", {
                    name: result.name,
                    imported: result.imported,
                  }),
            );
            void refresh().then(() => openPlaylist(result.id));
          }}
        />
      )}
    </>
  );
}

createRoot(document.getElementById("root")!).render(
  <I18nProvider>
    <PreferenceGate>
      <App />
      <NowPlaying />
    </PreferenceGate>
  </I18nProvider>,
);
