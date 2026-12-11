<script lang="ts">
  import { onMount } from "svelte";
  import { invoke } from "@tauri-apps/api/core";
  import { errorText, t } from "./i18n.svelte";

  export type ImportResult = {
    id: number;
    name: string;
    imported: number;
    skipped: number;
    source: string;
  };

  let {
    onClose,
    onImported,
  }: {
    onClose: () => void;
    onImported: (result: ImportResult) => void;
  } = $props();

  let dialogEl = $state<HTMLDialogElement | null>(null);
  let url = $state("");
  let customName = $state("");
  let busy = $state(false);
  let error = $state("");

  onMount(() => {
    const element = dialogEl;
    const previous = document.activeElement as HTMLElement | null;
    element?.showModal();
    return () => {
      element?.close();
      previous?.focus();
    };
  });

  async function submit(event: SubmitEvent) {
    event.preventDefault();
    if (busy || !url.trim()) return;
    busy = true;
    error = "";
    try {
      const result = await invoke<ImportResult>("import_external_playlist", {
        url: url.trim(),
        name: customName.trim() ? customName.trim() : null,
      });
      window.dispatchEvent(new Event("library-changed"));
      onImported(result);
    } catch (e) {
      error = errorText(e);
      busy = false;
    }
  }
</script>

<dialog
  bind:this={dialogEl}
  class="import-dialog"
  aria-labelledby="import-playlist-title"
  oncancel={(event) => {
    event.preventDefault();
    if (!busy) onClose();
  }}
>
  <div class="shelf-heading">
    <h2 id="import-playlist-title">
      {t("Impor dari Spotify / YT Music")}
    </h2>
    <button
      type="button"
      disabled={busy}
      onclick={onClose}
      aria-label={t("Tutup impor playlist")}
    >
      ×
    </button>
  </div>
  <p>
    {t(
      "Tempel tautan playlist publik dari Spotify atau YouTube Music untuk menyalinnya ke koleksi lokal.",
    )}
  </p>
  <div class="import-supported-badges" aria-hidden="true">
    <span class="import-badge">Spotify Playlist</span>
    <span class="import-badge">YouTube Music Playlist</span>
  </div>
  <form onsubmit={(event) => void submit(event)} aria-busy={busy}>
    <label>
      {t("Tautan playlist")}
      <input
        type="url"
        required
        disabled={busy}
        bind:value={url}
        placeholder="https://open.spotify.com/playlist/... atau https://music.youtube.com/playlist?list=..."
      />
    </label>
    <label>
      {t("Nama playlist (opsional)")}
      <input
        type="text"
        maxlength={120}
        disabled={busy}
        bind:value={customName}
        placeholder={t("Otomatis ikuti nama playlist asli")}
      />
    </label>
    {#if busy}
      <p class="import-status" role="status">
        {t("Mengimpor dan mencocokkan lagu…")}
      </p>
    {/if}
    {#if error}
      <p role="alert">{error}</p>
    {/if}
    <div class="import-actions">
      <button type="button" disabled={busy} onclick={onClose}>
        {t("Batal")}
      </button>
      <button
        type="submit"
        class="primary-button"
        disabled={busy || !url.trim()}
      >
        {busy ? t("Mengimpor…") : t("Impor playlist")}
      </button>
    </div>
  </form>
</dialog>
