<script lang="ts">
  import { onMount } from "svelte";
  import { invoke } from "@tauri-apps/api/core";
  import { errorText, t } from "./i18n.svelte";
  import { playTrack, playback, type Entry, type Track } from "./playback.svelte";
  import { showToast } from "./toast.svelte";
  import { askConfirm } from "./confirmStore.svelte";

  type OfflineTrack = {
    id: string;
    title: string;
    channel: string | null;
    sizeBytes: number;
    savedAt: number;
  };

  type OfflineLibrary = {
    items: OfflineTrack[];
    totalBytes: number;
  };

  function formatBytes(bytes: number): string {
    if (bytes < 1024) return `${bytes} B`;
    if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`;
    return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
  }

  let library = $state<OfflineLibrary>({ items: [], totalBytes: 0 });
  let loading = $state(true);
  let filter = $state("");
  let error = $state("");

  async function load() {
    try {
      error = "";
      library = await invoke<OfflineLibrary>("offline_tracks");
    } catch (e) {
      error = errorText(e);
    } finally {
      loading = false;
    }
  }

  onMount(() => {
    void load();
    const onChanged = () => void load();
    window.addEventListener("offline-changed", onChanged);
    return () => window.removeEventListener("offline-changed", onChanged);
  });

  async function playAll(shuffle: boolean) {
    try {
      error = "";
      const entries = await invoke<Entry[]>("play_offline_tracks", { shuffle });
      window.dispatchEvent(new Event("queue-changed"));
      if (entries[0]) await playTrack(entries[0].track, entries[0].entry_id);
    } catch (e) {
      error = errorText(e);
    }
  }

  async function removeItem(item: OfflineTrack) {
    try {
      error = "";
      await invoke("remove_offline_track", { videoId: item.id });
      showToast(t("Dihapus dari offline: {title}", { title: item.title }));
      window.dispatchEvent(new Event("offline-changed"));
    } catch (e) {
      error = errorText(e);
    }
  }

  async function openLocalAudio() {
    try {
      error = "";
      const opened = await invoke<string | null>("open_local");
      if (opened) {
        showToast(t("Memutar file lokal: {name}", { name: opened }));
      }
    } catch (e) {
      error = errorText(e);
    }
  }

  async function clearAllOffline() {
    if (!library.items.length) return;
    const ok = await askConfirm({
      title: t("Hapus semua unduhan offline"),
      message: t("Hapus semua {count} lagu offline dari perangkat ini?", {
        count: library.items.length,
      }),
      confirmLabel: t("Hapus semua"),
      danger: true,
    });
    if (!ok) {
      return;
    }
    try {
      error = "";
      const removed = await invoke<number>("clear_all_offline_tracks");
      showToast(t("{count} file audio offline dihapus.", { count: removed }));
      window.dispatchEvent(new Event("offline-changed"));
    } catch (e) {
      error = errorText(e);
    }
  }

  const visible = $derived.by(() => {
    const query = filter.trim().toLowerCase();
    return query
      ? library.items.filter(
          (item) =>
            item.title.toLowerCase().includes(query) ||
            (item.channel ?? "").toLowerCase().includes(query),
        )
      : library.items;
  });
</script>

<section class="special-collection" aria-label={t("Unduhan Offline")}>
  <div class="special-hero special-hero-offline">
    <div class="special-hero-badge" aria-hidden="true">
      <svg
        viewBox="0 0 24 24"
        fill="none"
        stroke="currentColor"
        stroke-width="2"
        stroke-linecap="round"
        stroke-linejoin="round"
      >
        <path d="M12 3v12" />
        <path d="m7 10 5 5 5-5" />
        <path d="M4 19h16" />
      </svg>
    </div>
    <div class="special-hero-copy">
      <span class="special-hero-eyebrow">{t("Mode Offline")}</span>
      <h2>{t("Unduhan Offline")}</h2>
      <p>
        {t("{count} lagu tersimpan ({size}) · Dapat diputar tanpa internet", {
          count: library.items.length,
          size: formatBytes(library.totalBytes),
        })}
      </p>
      <div class="special-hero-actions">
        <button
          type="button"
          class="primary-button"
          disabled={library.items.length === 0}
          onclick={() => void playAll(false)}
        >
          {t("Putar semua offline")}
        </button>
        <button
          type="button"
          class="secondary-action-btn"
          disabled={library.items.length < 2}
          onclick={() => void playAll(true)}
        >
          {t("Acak & putar")}
        </button>
        <button
          type="button"
          class="secondary-action-btn"
          onclick={() => void openLocalAudio()}
        >
          {t("Putar file lokal")}
        </button>
        {#if library.items.length > 0}
          <button
            type="button"
            class="danger"
            onclick={() => void clearAllOffline()}
          >
            {t("Hapus semua")}
          </button>
        {/if}
      </div>
    </div>
  </div>

  {#if library.items.length > 3}
    <div class="special-filter-bar">
      <input
        type="search"
        bind:value={filter}
        placeholder={t("Filter unduhan offline…")}
        aria-label={t("Filter unduhan offline…")}
      />
    </div>
  {/if}

  {#if error}
    <p role="alert">{error}</p>
  {/if}

  {#if loading}
    <p class="empty-state">{t("Memuat daftar offline…")}</p>
  {:else if visible.length === 0}
    <div class="empty-state">
      <p>
        {library.items.length === 0
          ? t(
              "Belum ada audio offline. Pilih menu titik tiga (…) pada lagu mana pun lalu klik “Simpan offline”.",
            )
          : t("Tidak ada lagu yang cocok dengan filter.")}
      </p>
    </div>
  {:else}
    <ul class="collection-track-list">
      {#each visible as item, idx (item.id)}
        {@const track: Track = {
          id: item.id,
          title: item.title,
          channel: item.channel,
        }}
        {@const isPlaying = (playback.current?.track.id ?? playback.state?.track?.id) === item.id}
        <li class="collection-track-row" class:is-playing={isPlaying}>
          <span class="collection-track-index">
            {#if isPlaying}
              <span
                class="sela-eq-bars"
                class:is-paused={Boolean(playback.state?.paused)}
                aria-hidden="true"
              >
                <i></i><i></i><i></i>
              </span>
            {:else}
              {idx + 1}
            {/if}
          </span>
          <button
            type="button"
            class="collection-track-play"
            onclick={() =>
              void playTrack(track).catch((e) => {
                error = errorText(e);
              })}
          >
            <img
              src={`https://i.ytimg.com/vi/${item.id}/mqdefault.jpg`}
              alt=""
              loading="lazy"
            />
            <span class="collection-track-meta">
              <strong>{item.title}</strong>
              <small>
                {item.channel ?? t("Artis tidak diketahui")} ·
                {formatBytes(item.sizeBytes)}
              </small>
            </span>
          </button>
          <span class="offline-pill" title={t("Tersedia offline")}>
            {t("Offline")}
          </span>
          <button
            type="button"
            class="collection-remove-btn"
            title={t("Hapus dari offline")}
            aria-label={t("Hapus dari offline")}
            onclick={() => void removeItem(item)}
          >
            ✕
          </button>
        </li>
      {/each}
    </ul>
  {/if}
</section>
