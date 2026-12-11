<script lang="ts">
  import { invoke } from "@tauri-apps/api/core";
  import { t } from "./i18n.svelte";
  import { playTrack, type Track } from "./playback.svelte";
  import { showToast } from "./toast.svelte";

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

  type PaletteEntry = {
    id: string;
    kind: "playlist" | "liked" | "offline" | "local" | "action" | "youtube";
    title: string;
    subtitle: string;
    badge: string;
    run: () => void | Promise<void>;
  };

  let cachedLocalTracks: LocalAudioTrack[] = [];
  let cachedLocalAt = 0;

  let {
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
  } = $props();

  let dialogEl = $state<HTMLDialogElement | null>(null);
  let inputEl = $state<HTMLInputElement | null>(null);
  let query = $state("");
  let activeIndex = $state(0);
  let liked = $state<Track[]>([]);
  let offline = $state<Track[]>([]);
  let localTracks = $state<LocalAudioTrack[]>([]);

  $effect(() => {
    if (!dialogEl) return;
    if (open && !dialogEl.open) {
      dialogEl.showModal();
      query = "";
      activeIndex = 0;
      requestAnimationFrame(() => inputEl?.focus());
    }
    if (!open && dialogEl.open) {
      dialogEl.close();
    }
  });

  $effect(() => {
    if (!open) return;
    let alive = true;
    void invoke<Track[]>("liked_tracks")
      .then((rows) => {
        if (alive) liked = rows.slice(0, 80);
      })
      .catch(() => {});
    void invoke<{ items: { id: string; title: string; channel: string | null }[] }>(
      "offline_tracks",
    )
      .then((lib) => {
        if (alive) {
          offline = (lib.items ?? [])
            .map((r) => ({ id: r.id, title: r.title, channel: r.channel }))
            .slice(0, 80);
        }
      })
      .catch(() => {});
    if (isDesktop) {
      const now = Date.now();
      if (cachedLocalTracks.length > 0 && now - cachedLocalAt < 45_000) {
        localTracks = cachedLocalTracks;
      } else {
        void invoke<{ tracks: LocalAudioTrack[] }>("scan_local_library")
          .then((snap) => {
            const slice = snap.tracks.slice(0, 120);
            cachedLocalTracks = slice;
            cachedLocalAt = Date.now();
            if (alive) localTracks = slice;
          })
          .catch(() => {});
      }
    }
    return () => {
      alive = false;
    };
  });

  const results = $derived.by<PaletteEntry[]>(() => {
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
  });

  $effect(() => {
    const _q = query;
    activeIndex = 0;
  });

  function execute(entry: PaletteEntry | undefined) {
    if (!entry) return;
    onClose();
    void entry.run();
  }
</script>

<!-- svelte-ignore a11y_click_events_have_key_events, a11y_no_noninteractive_element_interactions -->
<dialog
  bind:this={dialogEl}
  class="command-palette"
  aria-label={t("Pencarian Cepat")}
  onclose={onClose}
  oncancel={(e) => {
    e.preventDefault();
    onClose();
  }}
  onclick={(e) => {
    if (e.target === dialogEl) onClose();
  }}
>
  <div class="palette-input-row">
    <svg
      width="18"
      height="18"
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      stroke-width="2"
      stroke-linecap="round"
      stroke-linejoin="round"
      aria-hidden="true"
    >
      <circle cx="11" cy="11" r="7" />
      <path d="m20 20-4.35-4.35" />
    </svg>
    <input
      bind:this={inputEl}
      type="search"
      bind:value={query}
      placeholder={t(
        "Cari playlist, lagu lokal, aksi cepat, atau ketik lagu YouTube…",
      )}
      onkeydown={(e) => {
        if (e.key === "ArrowDown") {
          e.preventDefault();
          activeIndex = Math.min(results.length - 1, activeIndex + 1);
        } else if (e.key === "ArrowUp") {
          e.preventDefault();
          activeIndex = Math.max(0, activeIndex - 1);
        } else if (e.key === "Enter") {
          e.preventDefault();
          execute(results[activeIndex] ?? results[0]);
        }
      }}
    />
    <kbd>Esc</kbd>
  </div>

  <ul class="palette-list" role="listbox">
    {#each results as entry, idx (entry.id)}
      <li>
        <button
          type="button"
          role="option"
          aria-selected={idx === activeIndex}
          class={idx === activeIndex ? "palette-item is-active" : "palette-item"}
          onmouseenter={() => (activeIndex = idx)}
          onclick={() => execute(entry)}
        >
          <span class="palette-item-copy">
            <strong>{entry.title}</strong>
            <small>{entry.subtitle}</small>
          </span>
          <span
            class={entry.badge === "LOSSLESS"
              ? "palette-badge is-lossless"
              : "palette-badge"}
          >
            {entry.badge}
          </span>
        </button>
      </li>
    {/each}
  </ul>
</dialog>
