<script lang="ts">
  import { onMount } from "svelte";
  import { invoke } from "@tauri-apps/api/core";
  import { t, errorText } from "./i18n.svelte";
  import { playback, platform } from "./playback.svelte";
  import { settingsStore } from "./settings.svelte";
  import { syncAdaptiveAccentNow } from "./adaptiveAccent.svelte";
  import { showToast } from "./toast.svelte";
  import { shouldShowWhatsNew } from "./whatsNew";
  import {
    isUpdateVersionSkipped,
    type UpdateCheckResult,
  } from "./updateUtils";
  import type { ChannelTarget } from "./channelNav";

  import NavIcon from "./NavIcon.svelte";
  import SelaIcon from "./SelaIcon.svelte";
  import ToastHost from "./ToastHost.svelte";
  import Transport from "./Transport.svelte";
  import Search from "./Search.svelte";
  import Home from "./Home.svelte";
  import History from "./History.svelte";
  import CommunityPlaylists from "./CommunityPlaylists.svelte";
  import PlaylistTracks from "./PlaylistTracks.svelte";
  import RenamePlaylist from "./RenamePlaylist.svelte";
  import Queue from "./Queue.svelte";
  import Discord from "./Discord.svelte";
  import AccountMenu from "./AccountMenu.svelte";
  import SettingsDialog from "./SettingsDialog.svelte";
  import ImportPlaylistDialog from "./ImportPlaylistDialog.svelte";
  import EqualizerDialog from "./EqualizerDialog.svelte";
  import SleepTimerDialog from "./SleepTimerDialog.svelte";
  import SyncDialog from "./SyncDialog.svelte";
  import TogetherDialog from "./TogetherDialog.svelte";
  import ShortcutsDialog from "./ShortcutsDialog.svelte";
  import WhatsNewDialog from "./WhatsNewDialog.svelte";
  import UpdateDialog from "./UpdateDialog.svelte";
  import LikedSongs from "./LikedSongs.svelte";
  import OfflineTracks from "./OfflineTracks.svelte";
  import KaraokeView from "./KaraokeView.svelte";
  import FullscreenLyrics from "./FullscreenLyrics.svelte";
  import ChannelView from "./ChannelView.svelte";
  import LocalFolder from "./LocalFolder.svelte";
  import SmartMixes from "./SmartMixes.svelte";
  import CommandPalette from "./CommandPalette.svelte";
  import DriveMode from "./DriveMode.svelte";
  import MiniPlayer from "./MiniPlayer.svelte";
  import MobileDynamicIsland from "./MobileDynamicIsland.svelte";
  import ConfirmDialog from "./ConfirmDialog.svelte";
  import { askConfirm, closeConfirm, confirmState } from "./confirmStore.svelte";

  type Playlist = {
    id: number;
    name: string;
    cover_video_id?: string | null;
    track_count?: number;
  };

  let settingsOpen = $state(false);
  let eqOpen = $state(false);
  let sleepOpen = $state(false);
  let syncOpen = $state(false);
  let togetherOpen = $state(false);
  let shortcutsOpen = $state(false);
  let whatsNewOpen = $state(shouldShowWhatsNew());
  let availableUpdate = $state<UpdateCheckResult | null>(null);
  let karaokeOpen = $state(false);
  let fullscreenLyricsOpen = $state(false);
  let paletteOpen = $state(false);
  let driveOpen = $state(false);
  let channelTarget = $state<ChannelTarget | null>(null);
  let previousPage = $state("home");
  let miniMode = $state(false);
  let isDesktop = $state(true);
  let importOpen = $state(false);
  let importNotice = $state("");

  let compact = $state(localStorage.getItem("sidebar-compact") === "true");
  let items = $state<Playlist[]>([]);
  let name = $state("");
  let error = $state("");
  let page = $state("home");
  let queueOpen = $state(false);
  let selected = $state<number | null>(null);
  let mobileRegion = $state("Indonesia");
  let mobileCreateOpen = $state(false);

  const navItems = [
    ["home", "Home"],
    ["search", "Cari musik"],
    ["community", "Komunitas"],
    ["history", "Riwayat"],
    ["library", "Playlist saya"],
  ] as const;

  const list = $derived(items.find((p) => p.id === selected));
  const ambientTrackId = $derived(
    playback.current?.track.id ?? playback.state?.track?.id ?? null,
  );
  $effect(() => {
    const _id = ambientTrackId;
    const _enabled = Boolean(settingsStore.value?.appearance.adaptiveAccent);
    const _baseAccent = settingsStore.value?.appearance.accent;
    if (_enabled && _id) {
      syncAdaptiveAccentNow();
    }
  });
  const ambientStyle = $derived(
    settingsStore.value?.appearance.ambientGlow &&
      ambientTrackId &&
      !ambientTrackId.startsWith("local:") &&
      !ambientTrackId.startsWith("content:")
      ? `--ambient-artwork: url("https://i.ytimg.com/vi/${ambientTrackId}/hqdefault.jpg")`
      : undefined,
  );

  async function refresh() {
    const lists = await invoke<Playlist[]>("playlists");
    items = lists;
    selected = lists.some((p) => p.id === selected) ? selected : null;
  }

  onMount(() => {
    void platform
      .then((value) => {
        document.documentElement.dataset.platform = value;
        const isDesk = value !== "android";
        isDesktop = isDesk;
        if (!isDesk) {
          const savedQuality = localStorage.getItem("sela.audioQuality");
          if (
            savedQuality &&
            ["saver", "standard", "highest"].includes(savedQuality)
          ) {
            void invoke("set_mobile_audio_quality", {
              quality: savedQuality,
            }).catch(() => {});
          }
        }
      })
      .catch(() => {});

    const preventContextMenu = (event: MouseEvent) => event.preventDefault();
    document.addEventListener("contextmenu", preventContextMenu);

    const changed = () =>
      void refresh().catch((e) => {
        error = errorText(e);
      });
    changed();
    window.addEventListener("library-changed", changed);

    const syncRegion = (event?: Event) => {
      const detail = (event as CustomEvent<string> | undefined)?.detail;
      if (detail) {
        mobileRegion = detail;
        return;
      }
      void invoke<{ regionLabel?: string }>("get_discovery_profile")
        .then((p) => {
          if (p.regionLabel) mobileRegion = p.regionLabel;
        })
        .catch(() => {});
    };
    syncRegion();
    window.addEventListener("region-changed", syncRegion);

    const toggleQueue = () => {
      queueOpen = !queueOpen;
    };
    const key = (event: KeyboardEvent) => {
      if (document.querySelector("dialog[open]")) return;
      if (event.key === "Escape") queueOpen = false;
      if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === "k") {
        event.preventDefault();
        paletteOpen = !paletteOpen;
      }
    };
    window.addEventListener("keydown", key);
    window.addEventListener("toggle-queue", toggleQueue);

    const openPl = (event: Event) => {
      selected = (event as CustomEvent<number>).detail;
      page = "library";
    };
    const openSleep = () => (sleepOpen = true);
    const openSettings = () => (settingsOpen = true);
    const openSync = () => (syncOpen = true);
    const openShortcuts = () => (shortcutsOpen = true);
    const openWhatsNew = () => (whatsNewOpen = true);
    const openUpdate = (event: Event) => {
      const detail = (event as CustomEvent<UpdateCheckResult>).detail;
      if (detail?.updateAvailable) availableUpdate = detail;
    };
    const openKaraoke = () => {
      if (document.body.classList.contains("now-playing-open")) {
        window.dispatchEvent(new Event("toggle-now-playing"));
      }
      driveOpen = false;
      fullscreenLyricsOpen = false;
      karaokeOpen = true;
    };
    const openFullscreenLyrics = () => {
      driveOpen = false;
      karaokeOpen = false;
      fullscreenLyricsOpen = true;
    };
    const openDrive = () => {
      if (document.body.classList.contains("now-playing-open")) {
        window.dispatchEvent(new Event("toggle-now-playing"));
      }
      karaokeOpen = false;
      fullscreenLyricsOpen = false;
      driveOpen = true;
    };
    const openChannelPage = (event: Event) => {
      const detail = (event as CustomEvent<ChannelTarget>).detail;
      if (!detail?.name) return;
      if (document.body.classList.contains("now-playing-open")) {
        window.dispatchEvent(new Event("toggle-now-playing"));
      }
      karaokeOpen = false;
      channelTarget = detail;
      if (page !== "channel") previousPage = page;
      page = "channel";
    };

    window.addEventListener("open-playlist", openPl);
    window.addEventListener("open-sleep-timer", openSleep);
    window.addEventListener("open-settings-dialog", openSettings);
    window.addEventListener("open-sync-dialog", openSync);
    window.addEventListener("open-shortcuts-dialog", openShortcuts);
    window.addEventListener("open-whats-new", openWhatsNew);
    window.addEventListener("open-update-dialog", openUpdate);
    window.addEventListener("open-karaoke", openKaraoke);
    window.addEventListener("open-fullscreen-lyrics", openFullscreenLyrics);
    window.addEventListener("open-drive-mode", openDrive);
    window.addEventListener("open-channel", openChannelPage);

    const updateTimer = setTimeout(() => {
      void invoke<UpdateCheckResult>("check_app_update")
        .then((res) => {
          if (
            res.updateAvailable &&
            !isUpdateVersionSkipped(res.latestVersion)
          ) {
            availableUpdate = res;
          }
        })
        .catch(() => {});
    }, 3500);

    const win = window as Window & { __selaHandleBack?: () => boolean };
    win.__selaHandleBack = () => {
      if (confirmState.open) { closeConfirm(false); return true; }
      if (document.querySelector(".m-island-backdrop")) {
        window.dispatchEvent(new Event("close-mobile-island"));
        return true;
      }
      if (fullscreenLyricsOpen) { fullscreenLyricsOpen = false; return true; }
      if (driveOpen) { driveOpen = false; return true; }
      if (paletteOpen) { paletteOpen = false; return true; }
      if (availableUpdate) { availableUpdate = null; return true; }
      if (whatsNewOpen) { whatsNewOpen = false; return true; }
      if (shortcutsOpen) { shortcutsOpen = false; return true; }
      if (togetherOpen) { togetherOpen = false; return true; }
      if (syncOpen) { syncOpen = false; return true; }
      if (sleepOpen) { sleepOpen = false; return true; }
      if (importOpen) { importOpen = false; return true; }
      if (eqOpen) { eqOpen = false; return true; }
      if (settingsOpen) { settingsOpen = false; return true; }
      if (document.querySelector("dialog[open]")) {
        const openDialog =
          document.querySelector<HTMLDialogElement>("dialog[open]");
        openDialog?.close();
        return true;
      }
      if (document.body.classList.contains("now-playing-open")) {
        window.dispatchEvent(new Event("toggle-now-playing"));
        return true;
      }
      if (queueOpen) {
        queueOpen = false;
        return true;
      }
      if (page === "channel") {
        channelTarget = null;
        page = previousPage || "home";
        return true;
      }
      if (page === "library" && selected !== null) {
        selected = null;
        return true;
      }
      if (page !== "home") {
        page = "home";
        return true;
      }
      return false;
    };

    return () => {
      clearTimeout(updateTimer);
      delete win.__selaHandleBack;
      document.removeEventListener("contextmenu", preventContextMenu);
      window.removeEventListener("library-changed", changed);
      window.removeEventListener("region-changed", syncRegion);
      window.removeEventListener("keydown", key);
      window.removeEventListener("toggle-queue", toggleQueue);
      window.removeEventListener("open-playlist", openPl);
      window.removeEventListener("open-sleep-timer", openSleep);
      window.removeEventListener("open-settings-dialog", openSettings);
      window.removeEventListener("open-sync-dialog", openSync);
      window.removeEventListener("open-shortcuts-dialog", openShortcuts);
      window.removeEventListener("open-whats-new", openWhatsNew);
      window.removeEventListener("open-update-dialog", openUpdate);
      window.removeEventListener("open-karaoke", openKaraoke);
      window.removeEventListener("open-fullscreen-lyrics", openFullscreenLyrics);
      window.removeEventListener("open-drive-mode", openDrive);
      window.removeEventListener("open-channel", openChannelPage);
    };
  });

  function openPlaylist(id: number) {
    selected = id;
    page = "library";
  }

  function goToSearch() {
    if (isDesktop) {
      paletteOpen = true;
    } else {
      page = "search";
      requestAnimationFrame(() => document.getElementById("search")?.focus());
    }
  }

  function openYoutubeSearch(q: string) {
    page = "search";
    setTimeout(() => {
      window.dispatchEvent(new CustomEvent("open-search-query", { detail: q }));
    }, 40);
  }

  async function create(e: SubmitEvent) {
    e.preventDefault();
    try {
      const id = await invoke<number>("create_playlist", { name });
      name = "";
      error = "";
      await refresh();
      openPlaylist(id);
      window.dispatchEvent(new Event("library-changed"));
    } catch (err) {
      error = errorText(err);
    }
  }

  async function remove(playlist: Playlist) {
    const ok = await askConfirm({
      title: t("Hapus playlist"),
      message: t("Hapus playlist “{name}”?", { name: playlist.name }),
      confirmLabel: t("Hapus"),
      danger: true,
    });
    if (!ok) return;
    try {
      await invoke("delete_playlist", { id: playlist.id });
      await refresh();
      window.dispatchEvent(new Event("library-changed"));
    } catch (err) {
      error = errorText(err);
    }
  }

  async function toggleMiniPlayer(next: boolean) {
    try {
      if (next) {
        window.dispatchEvent(new Event("close-now-playing"));
        document.documentElement.dataset.mini = "true";
        queueOpen = false;
        settingsOpen = false;
        eqOpen = false;
        sleepOpen = false;
        syncOpen = false;
        shortcutsOpen = false;
        whatsNewOpen = false;
        paletteOpen = false;
        karaokeOpen = false;
        fullscreenLyricsOpen = false;
        driveOpen = false;
      } else {
        delete document.documentElement.dataset.mini;
      }
      await invoke("set_mini_player", { enabled: next });
      miniMode = next;
    } catch (err) {
      if (next) delete document.documentElement.dataset.mini;
      error = errorText(err);
    }
  }
</script>

{#if miniMode}
  <MiniPlayer onExit={() => void toggleMiniPlayer(false)} />
{:else}
  <div class={compact ? "shell sidebar-compact" : "shell"} style={ambientStyle}>
    <aside>
      <div class="brand-row" data-tauri-drag-region>
        <div class="brand-mark" data-tauri-drag-region>
          <SelaIcon size={28} className="brand-sela-icon" />
          <h1>
            Sela<span>By PGM Community</span>
          </h1>
        </div>
        <button
          class="nav-toggle"
          aria-label={t("Ringkas navigasi")}
          aria-expanded={!compact}
          onclick={() => {
            compact = !compact;
            localStorage.setItem("sidebar-compact", String(compact));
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
        class="sidebar-search-btn"
        onclick={goToSearch}
        aria-label={t("Cari musik")}
      >
        <svg viewBox="0 0 24 24" aria-hidden="true">
          <circle cx="11" cy="11" r="7" />
          <path d="m20 20-4.35-4.35" />
        </svg>
        <span>{t("Cari")}</span>
        <kbd>Ctrl+K</kbd>
      </button>

      <p class="nav-section-label">{t("Navigasi")}</p>
      <nav class="primary-nav" aria-label={t("Navigasi")}>
        {#each navItems as [id, label] (id)}
          <button
            title={t(label)}
            aria-label={t(label)}
            onclick={() => {
              page = id;
              if (id === "library") selected = null;
            }}
            aria-current={page === id && (id !== "library" || !list)
              ? "page"
              : undefined}
          >
            <NavIcon {id} />
            <span class="nav-label">{t(label)}</span>
          </button>
        {/each}
      </nav>

      <nav class="sidebar-playlists" aria-label={t("Playlist saya")}>
        <p class="nav-section-label">{t("Playlist saya")}</p>
        <div class="sidebar-playlists-list">
          <button
            title={t("Lagu yang Disukai")}
            onclick={() => {
              selected = null;
              page = "liked";
            }}
            aria-current={page === "liked" ? "page" : undefined}
          >
            <span
              class="sidebar-playlist-dot sidebar-pin-liked"
              aria-hidden="true"
            >
              <svg viewBox="0 0 24 24" fill="currentColor" stroke="none">
                <path
                  d="M12 21.35l-1.45-1.32C5.4 15.36 2 12.28 2 8.5 2 5.42 4.42 3 7.5 3c1.74 0 3.41.81 4.5 2.09C13.09 3.81 14.76 3 16.5 3 19.58 3 22 5.42 22 8.5c0 3.78-3.4 6.86-8.55 11.54L12 21.35Z"
                />
              </svg>
            </span>
            <span class="sidebar-playlist-name">{t("Lagu yang Disukai")}</span>
          </button>

          <button
            title={t("Unduhan Offline")}
            onclick={() => {
              selected = null;
              page = "offline";
            }}
            aria-current={page === "offline" ? "page" : undefined}
          >
            <span
              class="sidebar-playlist-dot sidebar-pin-offline"
              aria-hidden="true"
            >
              <svg viewBox="0 0 24 24">
                <path d="M12 4v11" />
                <path d="m7.5 10.5 4.5 4.5 4.5-4.5" />
                <path d="M5 19h14" />
              </svg>
            </span>
            <span class="sidebar-playlist-name">{t("Unduhan Offline")}</span>
          </button>

          <button
            title={t("Mix Pintar")}
            onclick={() => {
              selected = null;
              page = "smartmix";
            }}
            aria-current={page === "smartmix" ? "page" : undefined}
          >
            <span
              class="sidebar-playlist-dot sidebar-pin-mix"
              aria-hidden="true"
            >
              <svg viewBox="0 0 24 24">
                <path
                  d="M12 3l1.6 3.8L17.5 8.5l-3.9 1.6L12 14l-1.6-3.9-3.9-1.6 3.9-1.7L12 3Z"
                />
              </svg>
            </span>
            <span class="sidebar-playlist-name">{t("Mix Pintar")}</span>
          </button>

          {#if isDesktop}
            <button
              title={t("Folder Musik Lokal")}
              onclick={() => {
                selected = null;
                page = "local";
              }}
              aria-current={page === "local" ? "page" : undefined}
            >
              <span
                class="sidebar-playlist-dot sidebar-pin-local"
                aria-hidden="true"
              >
                <svg viewBox="0 0 24 24">
                  <path
                    d="M4 7a2 2 0 0 1 2-2h4l2 2h6a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V7Z"
                  />
                </svg>
              </span>
              <span class="sidebar-playlist-name">{t("Folder Lokal")}</span>
            </button>
          {/if}

          {#each items as p (p.id)}
            <button
              title={p.name}
              onclick={() => openPlaylist(p.id)}
              aria-current={page === "library" && selected === p.id
                ? "page"
                : undefined}
            >
              <span class="sidebar-playlist-dot" aria-hidden="true">
                {#if p.cover_video_id}
                  <img
                    class="sidebar-playlist-thumb"
                    src={`https://i.ytimg.com/vi/${p.cover_video_id}/mqdefault.jpg`}
                    alt=""
                    loading="lazy"
                  />
                {:else}
                  <svg viewBox="0 0 24 24">
                    <path d="M4 7h10M4 12h7M4 17h7" />
                    <path d="M15.5 16.5V9.2l4.5-1v6.8" />
                    <circle
                      cx="14"
                      cy="16.8"
                      r="1.7"
                      fill="currentColor"
                      stroke="none"
                    />
                    <circle
                      cx="18.5"
                      cy="15.4"
                      r="1.7"
                      fill="currentColor"
                      stroke="none"
                    />
                  </svg>
                {/if}
              </span>
              <span class="sidebar-playlist-name">{p.name}</span>
            </button>
          {/each}
        </div>
      </nav>

      <p class="privacy">
        {t("Tersimpan di perangkat ini.")}
        <br />
        {t("Akun eksternal opsional.")}
      </p>
    </aside>

    <main>
      <header class="mobile-header">
        <div class="mobile-brand">
          <span class="mobile-brand-badge">
            <SelaIcon size={24} />
          </span>
          <div class="mobile-brand-copy">
            <strong>Sela</strong>
            <span>{mobileRegion}</span>
          </div>
        </div>
        <div class="header-actions">
          <Discord controlsOnly />
          <button
            type="button"
            class="mobile-header-icon"
            aria-label={t("Segarkan Home")}
            title={t("Segarkan Home")}
            onclick={() => {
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
            class="settings-open"
            aria-label={t("Pengaturan")}
            title={t("Pengaturan")}
            onclick={() => (settingsOpen = true)}
          >
            <svg viewBox="0 0 24 24" aria-hidden="true">
              <circle cx="12" cy="12" r="3" />
              <path
                d="M19.4 15a1.65 1.65 0 0 0 .33 1.82l.06.06a2 2 0 1 1-2.83 2.83l-.06-.06a1.65 1.65 0 0 0-1.82-.33 1.65 1.65 0 0 0-1 1.51V21a2 2 0 1 1-4 0v-.09A1.65 1.65 0 0 0 9 19.4a1.65 1.65 0 0 0-1.82.33l-.06.06a2 2 0 1 1-2.83-2.83l.06-.06a1.65 1.65 0 0 0 .33-1.82 1.65 1.65 0 0 0-1.51-1H3a2 2 0 1 1 0-4h.09A1.65 1.65 0 0 0 4.6 9a1.65 1.65 0 0 0-.33-1.82l-.06-.06a2 2 0 1 1 2.83-2.83l.06.06a1.65 1.65 0 0 0 1.82.33H9a1.65 1.65 0 0 0 1-1.51V3a2 2 0 1 1 4 0v.09a1.65 1.65 0 0 0 1 1.51 1.65 1.65 0 0 0 1.82-.33l.06-.06a2 2 0 1 1 2.83 2.83l-.06.06a1.65 1.65 0 0 0-.33 1.82V9c.26.6.79 1 1.51 1H21a2 2 0 1 1 0 4h-.09a1.65 1.65 0 0 0-1.51 1Z"
              />
            </svg>
            <span class="settings-open-label">{t("Pengaturan")}</span>
          </button>
          <AccountMenu />
        </div>
      </header>

      <div hidden={page !== "home"}>
        {#if page === "home"}
          <Home />
        {/if}
      </div>
      <div hidden={page !== "search"}>
        <Search />
      </div>
      <div hidden={page !== "history"}>
        <History />
      </div>
      {#if page === "community"}
        <CommunityPlaylists />
      {/if}
      {#if page === "liked"}
        <LikedSongs />
      {/if}
      {#if page === "offline"}
        <OfflineTracks />
      {/if}
      {#if page === "smartmix"}
        <SmartMixes />
      {/if}
      {#if page === "local" && isDesktop}
        <LocalFolder />
      {/if}
      {#if page === "channel" && channelTarget}
        <ChannelView
          target={channelTarget}
          onBack={() => {
            channelTarget = null;
            page = previousPage || "home";
          }}
        />
      {/if}

      <div hidden={page !== "library"}>
        {#if error}
          <p role="alert">{error}</p>
        {/if}
        {#if list}
          <button
            class="playlist-back-btn"
            onclick={() => (selected = null)}
          >
            ‹ {t("Kembali ke playlist")}
          </button>
          {#key list.id}
            <PlaylistTracks playlist={list} />
          {/key}
          <div class="playlist-management">
            {#key `${list.id}:${list.name}`}
              <RenamePlaylist id={list.id} name={list.name} onSaved={refresh} />
            {/key}
            <button onclick={() => void remove(list)}>
              {t("Hapus playlist")}
            </button>
          </div>
        {:else}
          <div
            class={mobileCreateOpen
              ? "library-header is-mobile-create-open"
              : "library-header"}
          >
            <div class="library-title-row">
              <div>
                <h2>{t("Playlist saya")}</h2>
                <p class="library-subtitle">
                  {t("Tersimpan di perangkat ini · {count} playlist", {
                    count: items.length,
                  })}
                </p>
              </div>
              <button
                type="button"
                class="mobile-new-playlist-btn"
                onclick={() => (mobileCreateOpen = !mobileCreateOpen)}
              >
                {mobileCreateOpen ? t("Tutup") : `+ ${t("Baru")}`}
              </button>
            </div>
            <div class="library-header-tools">
              <form class="library-create-form" onsubmit={create}>
                <label for="name">{t("Nama playlist")}</label>
                <div class="form-row">
                  <input
                    id="name"
                    bind:value={name}
                    required
                    maxlength={120}
                    placeholder={t("Perjalanan pulang")}
                  />
                  <button class="primary-button" type="submit">
                    {t("Buat playlist")}
                  </button>
                </div>
              </form>
              <button
                type="button"
                class="import-external-trigger"
                onclick={() => {
                  importNotice = "";
                  importOpen = true;
                }}
              >
                <svg
                  width="16"
                  height="16"
                  viewBox="0 0 24 24"
                  fill="none"
                  stroke="currentColor"
                  stroke-width="2"
                  stroke-linecap="round"
                  stroke-linejoin="round"
                  aria-hidden="true"
                >
                  <path d="M12 3v12m0 0-4-4m4 4 4-4" />
                  <path d="M4 17v2a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2v-2" />
                </svg>
                {t("Impor Spotify / YT Music")}
              </button>
              <button
                type="button"
                class="import-external-trigger"
                onclick={() => {
                  void invoke<string | null>("open_local")
                    .then((opened) => {
                      if (opened) {
                        showToast(
                          t("Memutar file lokal: {name}", { name: opened }),
                        );
                      }
                    })
                    .catch((e) => {
                      error = errorText(e);
                    });
                }}
              >
                <svg
                  width="16"
                  height="16"
                  viewBox="0 0 24 24"
                  fill="none"
                  stroke="currentColor"
                  stroke-width="2"
                  stroke-linecap="round"
                  stroke-linejoin="round"
                  aria-hidden="true"
                >
                  <path
                    d="M4 7a2 2 0 0 1 2-2h4l2 2h6a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V7Z"
                  />
                </svg>
                {t("Putar file lokal")}
              </button>
            </div>
          </div>

          {#if importNotice}
            <p class="home-notice" role="status">{importNotice}</p>
          {/if}

          <div class="special-shortcuts">
            <button
              type="button"
              class="special-shortcut-card special-shortcut-liked"
              onclick={() => (page = "liked")}
            >
              <span class="special-shortcut-icon" aria-hidden="true">♥</span>
              <span>
                <strong>{t("Lagu yang Disukai")}</strong>
                <small>{t("Koleksi otomatis dari lagu favoritmu")}</small>
              </span>
            </button>
            <button
              type="button"
              class="special-shortcut-card special-shortcut-offline"
              onclick={() => (page = "offline")}
            >
              <span class="special-shortcut-icon" aria-hidden="true">↓</span>
              <span>
                <strong>{t("Unduhan Offline")}</strong>
                <small>{t("Putar audio tersimpan tanpa internet")}</small>
              </span>
            </button>
            <button
              type="button"
              class="special-shortcut-card special-shortcut-mix"
              onclick={() => (page = "smartmix")}
            >
              <span class="special-shortcut-icon" aria-hidden="true">✦</span>
              <span>
                <strong>{t("Mix Pintar")}</strong>
                <small>{t("Top 25 & mix suasana hati otomatis")}</small>
              </span>
            </button>
            {#if isDesktop}
              <button
                type="button"
                class="special-shortcut-card special-shortcut-local"
                onclick={() => (page = "local")}
              >
                <span class="special-shortcut-icon" aria-hidden="true">♪</span>
                <span>
                  <strong>{t("Folder Lokal")}</strong>
                  <small>{t("Koleksi FLAC, WAV & MP3 lokal")}</small>
                </span>
              </button>
            {/if}
          </div>

          {#if !items.length}
            <p>
              {t(
                "Belum ada playlist. Buat koleksi pertama untuk menyimpan lagu favorit.",
              )}
            </p>
          {/if}

          <section aria-label="Playlist" class="playlists">
            {#each items as p (p.id)}
              <article>
                <button
                  class="playlist-card-open"
                  onclick={() => openPlaylist(p.id)}
                  aria-label={t("Buka playlist {name}", { name: p.name })}
                >
                  <span class="cover" aria-hidden="true">
                    {#if p.cover_video_id}
                      <img
                        src={`https://i.ytimg.com/vi/${p.cover_video_id}/hqdefault.jpg`}
                        alt=""
                        loading="lazy"
                      />
                    {:else}
                      <svg viewBox="0 0 80 80">
                        <path d="M32 54V24l28-6v30M32 30l28-6" />
                        <ellipse cx="24" cy="55" rx="8" ry="6" />
                        <ellipse cx="52" cy="49" rx="8" ry="6" />
                      </svg>
                    {/if}
                  </span>
                  <span class="playlist-card-copy">
                    <h3>{p.name}</h3>
                    <span>
                      {p.track_count
                        ? t("{count} lagu", { count: p.track_count })
                        : t("Buka playlist")}
                    </span>
                  </span>
                  <span class="playlist-card-chevron" aria-hidden="true">›</span>
                </button>
                <div class="playlist-card-actions">
                  {#key `${p.id}:${p.name}`}
                    <RenamePlaylist id={p.id} name={p.name} onSaved={refresh} />
                  {/key}
                  <button onclick={() => void remove(p)}>
                    {t("Hapus playlist")}
                  </button>
                </div>
              </article>
            {/each}
          </section>
        {/if}
      </div>
    </main>
  </div>

  <div class={queueOpen ? "queue-container open" : "queue-container"}>
    <div class="queue-drawer-bar">
      <button class="queue-close" onclick={() => (queueOpen = false)}>
        × {t("Tutup antrean")}
      </button>
    </div>
    <Queue />
  </div>

  <Transport
    {queueOpen}
    onOpenSettings={() => (settingsOpen = true)}
    onOpenEqualizer={isDesktop ? () => (eqOpen = true) : undefined}
    onOpenKaraoke={isDesktop ? () => (karaokeOpen = true) : undefined}
    onOpenSleepTimer={() => (sleepOpen = true)}
    onOpenTogether={isDesktop ? () => (togetherOpen = true) : undefined}
    onToggleMiniPlayer={isDesktop ? () => void toggleMiniPlayer(true) : undefined}
  />

  {#if !isDesktop}
    <MobileDynamicIsland hidden={fullscreenLyricsOpen || driveOpen} />
  {/if}
  {#if isDesktop}
    <KaraokeView open={karaokeOpen} onClose={() => (karaokeOpen = false)} />
  {/if}
  <FullscreenLyrics
    open={fullscreenLyricsOpen}
    onClose={() => (fullscreenLyricsOpen = false)}
    onOpenKaraoke={isDesktop ? () => (karaokeOpen = true) : undefined}
  />
  <DriveMode open={driveOpen} onClose={() => (driveOpen = false)} />
  <CommandPalette
    open={paletteOpen}
    onClose={() => (paletteOpen = false)}
    {isDesktop}
    playlists={items}
    onOpenPlaylist={(id) => openPlaylist(id)}
    onNavigate={(next) => (page = next)}
    onOpenYoutubeSearch={(q) => openYoutubeSearch(q)}
  />
  {#if settingsOpen}
    <SettingsDialog onClose={() => (settingsOpen = false)} />
  {/if}
  {#if eqOpen}
    <EqualizerDialog onClose={() => (eqOpen = false)} />
  {/if}
  <SleepTimerDialog open={sleepOpen} onClose={() => (sleepOpen = false)} />
  <SyncDialog open={syncOpen} onClose={() => (syncOpen = false)} />
  {#if isDesktop}
    <TogetherDialog open={togetherOpen} onClose={() => (togetherOpen = false)} />
  {/if}
  <ShortcutsDialog
    open={shortcutsOpen}
    onClose={() => (shortcutsOpen = false)}
  />
  <WhatsNewDialog open={whatsNewOpen} onClose={() => (whatsNewOpen = false)} />
  <UpdateDialog
    update={availableUpdate}
    {isDesktop}
    onClose={() => (availableUpdate = null)}
  />
  <ToastHost />
  <ConfirmDialog />
  {#if importOpen}
    <ImportPlaylistDialog
      onClose={() => (importOpen = false)}
      onImported={(result) => {
        importOpen = false;
        importNotice =
          result.skipped > 0
            ? t("“{name}” diimpor: {imported} lagu ({skipped} dilewati).", {
                name: result.name,
                imported: result.imported,
                skipped: result.skipped,
              })
            : t("“{name}” diimpor: {imported} lagu.", {
                name: result.name,
                imported: result.imported,
              });
        void refresh().then(() => openPlaylist(result.id));
      }}
    />
  {/if}
{/if}
