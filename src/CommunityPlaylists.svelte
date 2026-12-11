<script lang="ts">
  import { onMount } from "svelte";
  import { invoke } from "@tauri-apps/api/core";
  import { errorText, t } from "./i18n.svelte";
  import { playback, playTrack, type Track } from "./playback.svelte";
  import { discoveryChoice } from "./discoveryRotation";
  import "./CommunityPlaylists.css";

  type CommunityPlaylist = {
    id: string;
    title: string;
    author: string;
    thumbnail: string;
  };

  let {
    onLoadingChange,
  }: {
    onLoadingChange?: (loading: boolean) => void;
  } = $props();

  let input = $state("");
  let searchQuery = $state("");
  let searchAttempt = $state(0);
  let lists = $state<CommunityPlaylist[]>([]);
  let loading = $state(true);
  let error = $state("");
  let selected = $state<CommunityPlaylist | null>(null);
  let tracks = $state<Track[]>([]);
  let trackLoading = $state(false);
  let trackError = $state("");
  let trackAttempt = $state(0);
  let actionError = $state("");
  let saving = $state(false);
  let starting = $state(false);
  let saved = $state<Record<string, number>>({});
  let failedImages = $state<Record<string, boolean>>({});

  let detailHeading = $state<HTMLHeadingElement | null>(null);
  let lastCard: HTMLButtonElement | null = null;
  let alive = false;
  let actionBusy = false;

  onMount(() => {
    alive = true;
    return () => {
      alive = false;
    };
  });

  $effect(() => {
    onLoadingChange?.(loading || trackLoading || starting || saving);
  });

  $effect(() => {
    const q = searchQuery;
    const _a = searchAttempt;
    let active = true;
    loading = true;
    error = "";
    lists = [];
    void invoke<CommunityPlaylist[]>("community_playlists", {
      query:
        q ||
        discoveryChoice("community", [
          "chill music",
          "indie favorites",
          "acoustic songs",
          "pop discoveries",
          "late night music",
          "indonesia music",
        ]),
    })
      .then((rows) => {
        if (active) lists = rows;
      })
      .catch((e) => {
        if (active) error = errorText(e);
      })
      .finally(() => {
        if (active) loading = false;
      });
    return () => {
      active = false;
    };
  });

  $effect(() => {
    const sel = selected;
    const _a = trackAttempt;
    let active = true;
    tracks = [];
    trackError = "";
    actionError = "";
    trackLoading = !!sel;
    if (!sel) return;
    requestAnimationFrame(() => detailHeading?.focus());
    void invoke<Track[]>("community_playlist_tracks", { id: sel.id })
      .then((rows) => {
        if (active) tracks = rows;
      })
      .catch((e) => {
        if (active) trackError = errorText(e);
      })
      .finally(() => {
        if (active) trackLoading = false;
      });
    return () => {
      active = false;
    };
  });

  async function start(track?: Track) {
    if (actionBusy || playback.loading || !selected || !tracks.length) return;
    const id = selected.id;
    actionBusy = true;
    starting = true;
    actionError = "";
    try {
      if (track) {
        await playTrack(track);
      } else {
        const revision = playback.revision;
        let firstEntry: number | undefined;
        try {
          for (const item of tracks) {
            const entry = await invoke<number>("enqueue", {
              track: { ...item, channel: item.channel ?? null },
            });
            firstEntry ??= entry;
          }
        } finally {
          window.dispatchEvent(new Event("queue-changed"));
        }
        if (playback.revision === revision && firstEntry !== undefined) {
          await playTrack(tracks[0], firstEntry);
        }
      }
    } catch (e) {
      if (alive && selected?.id === id) actionError = errorText(e);
    } finally {
      actionBusy = false;
      if (alive) starting = false;
    }
  }

  async function save() {
    if (!selected || actionBusy || saved[selected.id] !== undefined) return;
    const playlist = selected;
    actionBusy = true;
    saving = true;
    actionError = "";
    try {
      const id = await invoke<number>("save_community_playlist", {
        id: playlist.id,
        name: playlist.title.trim().slice(0, 120),
      });
      window.dispatchEvent(new Event("library-changed"));
      if (alive) saved = { ...saved, [playlist.id]: id };
    } catch (e) {
      if (alive && selected?.id === playlist.id) actionError = errorText(e);
    } finally {
      actionBusy = false;
      if (alive) saving = false;
    }
  }
</script>

<section class="community-view" aria-label={t("Playlist komunitas")}>
  <header class="community-heading">
    <div>
      <h2>{t("Playlist komunitas")}</h2>
      <p>{t("Temukan pilihan musik dari pendengar di YouTube Music.")}</p>
    </div>
    <form
      class="community-search"
      role="search"
      onsubmit={(event) => {
        event.preventDefault();
        selected = null;
        searchQuery = input.trim();
        searchAttempt += 1;
      }}
    >
      <label class="community-sr-only" for="community-query">
        {t("Cari playlist komunitas")}
      </label>
      <input
        id="community-query"
        type="search"
        maxlength={200}
        bind:value={input}
        placeholder={t("Cari suasana, genre, atau playlist")}
      />
      <button type="submit">{t("Cari")}</button>
    </form>
  </header>

  {#if selected}
    <div class="community-detail">
      <button
        class="community-back"
        onclick={() => {
          selected = null;
          requestAnimationFrame(() => lastCard?.focus());
        }}
      >
        ‹ {t("Kembali ke playlist")}
      </button>
      <div class="community-hero">
        <div class="community-hero-art">
          {#if selected.thumbnail && !failedImages[selected.thumbnail]}
            <img
              src={selected.thumbnail}
              alt=""
              loading="lazy"
              referrerpolicy="no-referrer"
              onerror={() => {
                if (selected?.thumbnail) {
                  failedImages = { ...failedImages, [selected.thumbnail]: true };
                }
              }}
            />
          {:else}
            <span class="community-art-fallback" aria-hidden="true">♫</span>
          {/if}
        </div>
        <div class="community-hero-copy">
          <p class="community-source">YouTube Music</p>
          <h3 bind:this={detailHeading} tabindex="-1">{selected.title}</h3>
          <p>{selected.author || t("Komunitas YouTube Music")}</p>
          {#if !trackLoading && !trackError}
            <p>{t("{count} lagu", { count: tracks.length })}</p>
          {/if}
          <div class="community-actions">
            <button
              class="community-primary"
              disabled={trackLoading ||
                !tracks.length ||
                starting ||
                saving ||
                playback.loading}
              onclick={() => void start()}
            >
              {starting ? t("Menyiapkan pemutaran…") : t("Putar semua")}
            </button>
            {#if saved[selected.id] !== undefined}
              <button
                onclick={() =>
                  window.dispatchEvent(
                    new CustomEvent("open-playlist", {
                      detail: saved[selected!.id],
                    }),
                  )}
              >
                {t("Buka di koleksi")}
              </button>
            {:else}
              <button
                disabled={saving ||
                  starting ||
                  trackLoading ||
                  !!trackError ||
                  !tracks.length}
                onclick={() => void save()}
              >
                {saving ? t("Menyimpan…") : t("Simpan ke koleksi")}
              </button>
            {/if}
          </div>
          {#if saved[selected.id] !== undefined}
            <p class="community-notice" role="status">
              {t("Playlist tersimpan di koleksi.")}
            </p>
          {/if}
        </div>
      </div>

      {#if actionError}
        <p class="community-error" role="alert">{actionError}</p>
      {/if}
      {#if trackLoading}
        <p class="community-state" role="status">{t("Memuat lagu…")}</p>
      {/if}
      {#if trackError}
        <div class="community-state community-error" role="alert">
          <p>{trackError}</p>
          <button onclick={() => (trackAttempt += 1)}>{t("Coba lagi")}</button>
        </div>
      {/if}
      {#if !trackLoading && !trackError && !tracks.length}
        <p class="community-state">
          {t("Playlist ini belum memiliki lagu yang dapat diputar.")}
        </p>
      {/if}
      {#if !trackLoading && !trackError && tracks.length > 0}
        <ol
          class="community-tracks"
          aria-label={t("Isi playlist {name}", { name: selected.title })}
        >
          {#each tracks as track, index (`${track.id}-${index}`)}
            <li>
              <button
                class="community-track"
                disabled={starting || saving || playback.loading}
                onclick={() => void start(track)}
                aria-label={t("Putar {title}", { title: track.title })}
              >
                <span class="community-track-index" aria-hidden="true">
                  {index + 1}
                </span>
                <span class="community-track-art">
                  <img
                    src={`https://i.ytimg.com/vi/${encodeURIComponent(track.id)}/mqdefault.jpg`}
                    alt=""
                    loading="lazy"
                    referrerpolicy="no-referrer"
                  />
                </span>
                <span class="community-track-copy">
                  <strong>{track.title}</strong>
                  <span>{track.channel || "YouTube Music"}</span>
                </span>
                <span class="community-track-play" aria-hidden="true">▷</span>
              </button>
            </li>
          {/each}
        </ol>
      {/if}
    </div>
  {:else}
    <section
      class="community-results"
      aria-busy={loading}
      aria-labelledby="community-results-title"
    >
      <div class="community-results-heading">
        <h3 id="community-results-title">
          {searchQuery
            ? t('Hasil untuk “{query}”', { query: searchQuery })
            : t("Dari komunitas, untuk kamu")}
        </h3>
        {#if searchQuery}
          <button
            onclick={() => {
              input = "";
              searchQuery = "";
              searchAttempt += 1;
            }}
          >
            {t("Jelajahi semua")}
          </button>
        {/if}
      </div>
      {#if loading}
        <div class="community-state" role="status">
          <span class="community-loading-mark" aria-hidden="true"></span>
          {t("Memuat playlist…")}
        </div>
      {/if}
      {#if error}
        <div class="community-state community-error" role="alert">
          <p>{error}</p>
          <button onclick={() => (searchAttempt += 1)}>{t("Coba lagi")}</button>
        </div>
      {/if}
      {#if !loading && !error && !lists.length}
        <div class="community-state">
          <h4>{t("Playlist tidak ditemukan")}</h4>
          <p>{t("Coba kata kunci lain untuk menemukan playlist publik.")}</p>
        </div>
      {/if}
      <div class="community-grid">
        {#each lists as playlist (playlist.id)}
          <button
            class="community-card"
            data-playlist-id={playlist.id}
            onclick={(event) => {
              lastCard = event.currentTarget;
              selected = playlist;
            }}
          >
            <span class="community-card-art">
              {#if playlist.thumbnail && !failedImages[playlist.thumbnail]}
                <img
                  src={playlist.thumbnail}
                  alt=""
                  loading="lazy"
                  referrerpolicy="no-referrer"
                  onerror={() => {
                    failedImages = { ...failedImages, [playlist.thumbnail]: true };
                  }}
                />
              {:else}
                <span class="community-art-fallback" aria-hidden="true">♫</span>
              {/if}
              <span class="community-card-open" aria-hidden="true">↗</span>
            </span>
            <span class="community-card-title">{playlist.title}</span>
            <span class="community-card-author">
              {playlist.author || t("Komunitas YouTube Music")}
            </span>
          </button>
        {/each}
      </div>
    </section>
  {/if}
</section>
