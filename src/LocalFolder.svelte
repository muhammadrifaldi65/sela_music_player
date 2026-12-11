<script lang="ts">
  import { onMount } from "svelte";
  import { invoke } from "@tauri-apps/api/core";
  import { errorText, t } from "./i18n.svelte";
  import { showToast } from "./toast.svelte";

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

  let data = $state<LocalLibrarySnapshot>({
    folders: [],
    tracks: [],
    totalBytes: 0,
  });
  let loading = $state(true);
  let filter = $state("");
  let onlyLossless = $state(false);
  let activePath = $state<string | null>(null);
  let error = $state("");

  async function scan() {
    loading = true;
    error = "";
    try {
      data = await invoke<LocalLibrarySnapshot>("scan_local_library");
    } catch (e) {
      error = errorText(e);
    } finally {
      loading = false;
    }
  }

  onMount(() => {
    void scan();
  });

  async function addFolder() {
    error = "";
    try {
      const updated = await invoke<LocalLibrarySnapshot | null>("pick_local_folder");
      if (updated) {
        data = updated;
        showToast(
          t("Folder ditambahkan ({count} file audio).", {
            count: updated.tracks.length,
          }),
        );
      }
    } catch (e) {
      error = errorText(e);
    }
  }

  async function removeFolder(path: string) {
    try {
      data = await invoke<LocalLibrarySnapshot>("remove_local_folder", { path });
      showToast(t("Folder dihapus dari daftar."));
    } catch (e) {
      error = errorText(e);
    }
  }

  async function playQueue(
    list: LocalAudioTrack[],
    startIndex: number,
    shuffle = false,
  ) {
    if (!list.length) return;
    try {
      error = "";
      const name = await invoke<string>("play_local_queue", {
        paths: list.map((item) => item.path),
        startIndex,
        shuffle,
      });
      const chosen = shuffle ? null : list[startIndex];
      activePath = chosen?.path ?? null;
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
      error = errorText(e);
    }
  }

  const visible = $derived.by(() => {
    const q = filter.trim().toLowerCase();
    return data.tracks.filter((item) => {
      if (onlyLossless && !item.lossless) return false;
      if (!q) return true;
      return (
        item.title.toLowerCase().includes(q) ||
        item.folder.toLowerCase().includes(q) ||
        item.format.toLowerCase().includes(q)
      );
    });
  });

  const losslessCount = $derived(data.tracks.filter((x) => x.lossless).length);
</script>

<section class="special-collection" aria-label={t("Folder Musik Lokal")}>
  <div class="special-hero special-hero-local">
    <div class="special-hero-badge" aria-hidden="true">
      <svg
        viewBox="0 0 24 24"
        fill="none"
        stroke="currentColor"
        stroke-width="1.9"
        stroke-linecap="round"
        stroke-linejoin="round"
      >
        <path
          d="M4 7a2 2 0 0 1 2-2h4l2 2h6a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V7Z"
        />
      </svg>
    </div>
    <div class="special-hero-copy">
      <span class="special-hero-eyebrow">{t("Perpustakaan Lossless & Lokal")}</span>
      <h2>{t("Folder Musik Lokal")}</h2>
      <p>
        {t("{count} file audio ({lossless} Lossless) · {size}", {
          count: data.tracks.length,
          lossless: losslessCount,
          size: formatSize(data.totalBytes),
        })}
      </p>
      <div class="special-hero-actions">
        {#if visible.length > 0}
          <button
            type="button"
            class="primary-button"
            onclick={() => void playQueue(visible, 0, false)}
          >
            ▶ {t("Putar semua")}
          </button>
          <button
            type="button"
            class="secondary-action-btn"
            onclick={() => void playQueue(visible, 0, true)}
          >
            ⇄ {t("Acak & putar")}
          </button>
        {/if}
        <button
          type="button"
          class={visible.length > 0 ? "secondary-action-btn" : "primary-button"}
          onclick={() => void addFolder()}
        >
          + {t("Tambah folder musik")}
        </button>
        <button
          type="button"
          class="secondary-action-btn"
          onclick={() => void scan()}
        >
          {t("Pindai ulang")}
        </button>
      </div>
    </div>
  </div>

  {#if data.folders.length > 0}
    <div class="local-folder-chips">
      {#each data.folders as folder (folder)}
        <span class="local-folder-chip">
          <span title={folder}>{folder}</span>
          <button
            type="button"
            aria-label={t("Hapus folder")}
            onclick={() => void removeFolder(folder)}
          >
            ✕
          </button>
        </span>
      {/each}
    </div>
  {/if}

  {#if data.tracks.length > 0}
    <div class="local-filter-row">
      <input
        type="search"
        bind:value={filter}
        placeholder={t("Cari file FLAC, WAV, MP3…")}
        aria-label={t("Cari file FLAC, WAV, MP3…")}
      />
      <div class="home-chips">
        <button
          type="button"
          aria-pressed={!onlyLossless}
          onclick={() => (onlyLossless = false)}
        >
          {t("Semua")}
        </button>
        <button
          type="button"
          aria-pressed={onlyLossless}
          onclick={() => (onlyLossless = true)}
        >
          {t("Lossless saja")} ({losslessCount})
        </button>
      </div>
    </div>
  {/if}

  {#if error}
    <p role="alert">{error}</p>
  {/if}

  {#if loading}
    <p class="empty-state">{t("Memindai folder musik lokal…")}</p>
  {:else if visible.length === 0}
    <div class="empty-state">
      <p>
        {data.folders.length === 0
          ? t(
              "Tambahkan folder musik dari komputermu (FLAC, WAV, ALAC, MP3, M4A) untuk memutar koleksi lokal tanpa internet.",
            )
          : t("Tidak ada file audio yang cocok.")}
      </p>
    </div>
  {:else}
    <ul class="collection-track-list">
      {#each visible as item, idx (item.path)}
        <li
          class={activePath === item.path
            ? "collection-track-row is-playing-local"
            : "collection-track-row"}
        >
          <span class="collection-track-index">{idx + 1}</span>
          <button
            type="button"
            class="collection-track-play"
            onclick={() => void playQueue(visible, idx, false)}
          >
            <span class="local-format-tile" aria-hidden="true">
              {item.format}
            </span>
            <span class="collection-track-meta">
              <strong>{item.title}</strong>
              <small>{item.folder} · {formatSize(item.sizeBytes)}</small>
            </span>
          </button>
          <span
            class={item.lossless
              ? "audio-quality-pill is-lossless"
              : "audio-quality-pill"}
          >
            {item.lossless ? `LOSSLESS · ${item.format}` : item.format}
          </span>
          <span></span>
        </li>
      {/each}
    </ul>
  {/if}
</section>
