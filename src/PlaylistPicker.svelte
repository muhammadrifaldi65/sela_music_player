<script lang="ts">
  import { onMount } from "svelte";
  import { invoke } from "@tauri-apps/api/core";
  import { t, errorText } from "./i18n.svelte";
  import type { Track } from "./playback.svelte";

  let {
    track,
    onClose,
    onAdded,
  }: {
    track: Track;
    onClose: () => void;
    onAdded: () => void;
  } = $props();

  let dialogEl = $state<HTMLDialogElement | null>(null);
  let lists = $state<{ id: number; name: string }[]>([]);
  let name = $state("");
  let error = $state("");
  let busy = $state(false);

  onMount(() => {
    const element = dialogEl;
    const previous = document.activeElement as HTMLElement | null;
    element?.showModal();
    let active = true;
    void invoke<{ id: number; name: string }[]>("playlists")
      .then((rows) => {
        if (active) lists = rows;
      })
      .catch((e) => {
        if (active) error = errorText(e);
      });
    return () => {
      active = false;
      element?.close();
      previous?.focus();
    };
  });

  async function add(id: number) {
    busy = true;
    error = "";
    try {
      await invoke("add_track", {
        playlistId: id,
        track: { ...track, channel: track.channel ?? null },
      });
      window.dispatchEvent(new Event("library-changed"));
      onAdded();
      onClose();
    } catch (e) {
      error = errorText(e);
    } finally {
      busy = false;
    }
  }
</script>

<dialog
  bind:this={dialogEl}
  class="playlist-picker"
  aria-labelledby="playlist-picker-title"
  oncancel={(event) => {
    event.preventDefault();
    if (!busy) onClose();
  }}
>
  <div class="shelf-heading">
    <h2 id="playlist-picker-title">{t("Tambah ke playlist")}</h2>
    <button
      disabled={busy}
      onclick={onClose}
      aria-label={t("Tutup pilihan playlist")}
    >
      ×
    </button>
  </div>
  <p>{track.title}</p>
  {#if error}
    <p role="alert">{error}</p>
  {/if}
  <div class="playlist-choices">
    {#each lists as list (list.id)}
      <button disabled={busy} onclick={() => void add(list.id)}>
        {list.name}
      </button>
    {/each}
  </div>
  {#if !lists.length}
    <p>{t("Buat playlist untuk menyimpan lagu ini.")}</p>
  {/if}
  <form
    onsubmit={async (event) => {
      event.preventDefault();
      busy = true;
      error = "";
      try {
        const id = await invoke<number>("create_playlist", { name });
        lists = [{ id, name: name.trim() }, ...lists];
        name = "";
        window.dispatchEvent(new Event("library-changed"));
        await add(id);
      } catch (e) {
        error = errorText(e);
        busy = false;
      }
    }}
  >
    <label for="new-playlist-name">{t("Playlist baru")}</label>
    <input
      id="new-playlist-name"
      required
      maxlength={120}
      bind:value={name}
      disabled={busy}
    />
    <button disabled={busy || !name.trim()}>
      {t("Buat dan tambahkan")}
    </button>
  </form>
</dialog>
