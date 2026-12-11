<script lang="ts">
  import { invoke } from "@tauri-apps/api/core";
  import { t, errorText } from "./i18n.svelte";
  import {
    playPlaylist,
    playTrack,
    playback,
    type Entry,
  } from "./playback.svelte";
  import { offlineStore } from "./offlineStore.svelte";
  import { openChannel } from "./channelNav";
  import { showToast } from "./toast.svelte";

  let { playlist }: { playlist: { id: number; name: string } } = $props();

  let entries = $state<Entry[]>([]);
  let error = $state("");
  let notice = $state("");
  let filter = $state("");
  let busy = $state(false);
  let loading = $state(true);
  let batchOffline = $state<{ done: number; total: number } | null>(null);
  let cancelBatch = false;

  $effect(() => {
    const id = playlist.id;
    let active = true;
    let request = 0;
    async function update() {
      const version = ++request;
      try {
        const rows = await invoke<Entry[]>("playlist_tracks", {
          playlistId: id,
        });
        if (active && version === request) {
          entries = rows;
          error = "";
        }
      } catch (e) {
        if (active && version === request) error = errorText(e);
      } finally {
        if (active && version === request) loading = false;
      }
    }
    void update();
    const changed = () => void update();
    window.addEventListener("library-changed", changed);
    return () => {
      active = false;
      window.removeEventListener("library-changed", changed);
    };
  });

  async function move(from: number, to: number) {
    if (busy || from < 0 || to < 0 || to >= entries.length || from === to) return;
    const next = [...entries];
    const [entry] = next.splice(from, 1);
    next.splice(to, 0, entry);
    busy = true;
    try {
      await invoke("reorder_tracks", {
        playlistId: playlist.id,
        ids: next.map((e) => e.entry_id),
      });
      entries = next;
      error = "";
      window.dispatchEvent(new Event("library-changed"));
    } catch (e) {
      error = errorText(e);
    } finally {
      busy = false;
    }
  }

  async function sortBy(by: "title" | "artist" | "newest") {
    if (busy || entries.length < 2) return;
    busy = true;
    error = "";
    notice = "";
    try {
      entries = await invoke<Entry[]>("sort_playlist", {
        playlistId: playlist.id,
        by,
      });
      notice = t("Urutan playlist diperbarui.");
      window.dispatchEvent(new Event("library-changed"));
    } catch (e) {
      error = errorText(e);
    } finally {
      busy = false;
    }
  }

  async function deduplicate() {
    if (busy || entries.length < 2) return;
    busy = true;
    error = "";
    notice = "";
    try {
      const removed = await invoke<number>("deduplicate_playlist", {
        playlistId: playlist.id,
      });
      entries = await invoke<Entry[]>("playlist_tracks", {
        playlistId: playlist.id,
      });
      notice =
        removed > 0
          ? t("{count} lagu duplikat dihapus.", { count: removed })
          : t("Tidak ada lagu duplikat di playlist ini.");
      if (removed > 0) window.dispatchEvent(new Event("library-changed"));
    } catch (e) {
      error = errorText(e);
    } finally {
      busy = false;
    }
  }

  async function playShuffled() {
    if (!entries.length || busy || playback.loading) return;
    error = "";
    try {
      const shuffled = await invoke<Entry[]>("play_playlist_shuffled", {
        playlistId: playlist.id,
      });
      window.dispatchEvent(new Event("queue-changed"));
      if (shuffled[0]) {
        await playTrack(shuffled[0].track, shuffled[0].entry_id);
      }
      showToast(t("Memutar playlist secara acak."));
    } catch (e) {
      error = errorText(e);
    }
  }

  async function downloadAllOffline() {
    if (batchOffline) {
      cancelBatch = true;
      return;
    }
    const uniqueTracks = entries
      .map((e) => e.track)
      .filter((item, idx, arr) => arr.findIndex((x) => x.id === item.id) === idx)
      .filter((item) => !offlineStore.ids.has(item.id));
    if (uniqueTracks.length === 0) {
      showToast(t("Semua lagu di playlist ini sudah tersimpan offline."));
      return;
    }
    cancelBatch = false;
    batchOffline = { done: 0, total: uniqueTracks.length };
    let saved = 0;
    for (let i = 0; i < uniqueTracks.length; i += 1) {
      if (cancelBatch) break;
      const track = uniqueTracks[i];
      try {
        await invoke("save_offline_track", {
          track: { ...track, channel: track.channel ?? null },
        });
        saved += 1;
        window.dispatchEvent(new Event("offline-changed"));
      } catch {
        // continue
      }
      batchOffline = { done: i + 1, total: uniqueTracks.length };
    }
    batchOffline = null;
    showToast(
      cancelBatch
        ? t("Unduhan playlist dihentikan ({saved} lagu tersimpan).", { saved })
        : t("{saved} lagu disimpan offline.", { saved }),
    );
  }

  const visibleEntries = $derived.by(() => {
    const query = filter.trim().toLowerCase();
    return query
      ? entries.filter(
          (e) =>
            e.track.title.toLowerCase().includes(query) ||
            (e.track.channel ?? "").toLowerCase().includes(query),
        )
      : entries;
  });
</script>

<section
  class="playlist-detail"
  aria-label={t("Isi playlist {name}", { name: playlist.name })}
  aria-busy={loading || busy}
>
  <div class="playlist-hero">
    {#if entries[0]}
      <img
        src={`https://i.ytimg.com/vi/${entries[0].track.id}/hqdefault.jpg`}
        alt=""
      />
    {:else}
      <div class="cover" aria-hidden="true">
        {playlist.name.slice(0, 1)}
      </div>
    {/if}
    <div>
      <p class="playlist-hero-eyebrow">{t("Playlist pribadi")}</p>
      <h2>{playlist.name}</h2>
      <p>
        {t("{count} lagu · tersimpan di perangkat", { count: entries.length })}
      </p>
      <div class="playlist-hero-actions">
        <button
          class="playlist-play-all"
          disabled={!entries.length || playback.loading || busy || loading}
          onclick={() =>
            void playPlaylist(playlist.id)
              .then(() => {
                error = "";
              })
              .catch((e) => {
                error = errorText(e);
              })}
        >
          <svg
            width="14"
            height="14"
            viewBox="0 0 24 24"
            fill="currentColor"
            aria-hidden="true"
          >
            <path d="M8 5v14l11-7z" />
          </svg>
          {t("Putar semua")}
        </button>

        {#if entries.length >= 2}
          <button
            type="button"
            class="secondary-action-btn"
            disabled={playback.loading || busy || loading}
            onclick={() => void playShuffled()}
          >
            {t("Acak & putar")}
          </button>
        {/if}

        {#if entries.length > 0}
          <button
            type="button"
            class="secondary-action-btn"
            disabled={loading}
            onclick={() => void downloadAllOffline()}
          >
            {batchOffline
              ? t("Mengunduh {done}/{total}… (Batal)", {
                  done: batchOffline.done,
                  total: batchOffline.total,
                })
              : t("Unduh semua offline")}
          </button>
        {/if}

        {#if entries.length >= 2}
          <div class="playlist-organize-bar">
            <button
              type="button"
              disabled={busy}
              onclick={() => void sortBy("title")}
            >
              {t("Urutkan A–Z")}
            </button>
            <button
              type="button"
              disabled={busy}
              onclick={() => void sortBy("artist")}
            >
              {t("Urutkan Artis")}
            </button>
            <button
              type="button"
              disabled={busy}
              onclick={() => void sortBy("newest")}
            >
              {t("Terbaru")}
            </button>
            <button
              type="button"
              disabled={busy}
              onclick={() => void deduplicate()}
            >
              {t("Hapus duplikat")}
            </button>
          </div>
        {/if}
      </div>
    </div>
  </div>

  {#if entries.length > 4}
    <div class="special-filter-bar">
      <input
        type="search"
        bind:value={filter}
        placeholder={t("Cari lagu di dalam playlist…")}
        aria-label={t("Cari lagu di dalam playlist…")}
      />
    </div>
  {/if}

  {#if notice}
    <p class="home-notice" role="status">{notice}</p>
  {/if}

  {#if loading}
    <p role="status">{t("Memuat lagu…")}</p>
  {:else if !entries.length}
    <p>{t("Tambahkan lagu dari pencarian untuk mengisi playlist ini.")}</p>
  {/if}

  <ol class="playlist-song-list">
    {#each visibleEntries as entry, index (entry.entry_id)}
      <li
        draggable={!busy}
        ondragstart={(e) =>
          e.dataTransfer?.setData("text/plain", String(entry.entry_id))}
        ondragover={(e) => e.preventDefault()}
        ondrop={(e) => {
          e.preventDefault();
          const from = entries.findIndex(
            (r) =>
              r.entry_id === Number(e.dataTransfer?.getData("text/plain")),
          );
          void move(from, index);
        }}
      >
        <span class="song-index">{index + 1}</span>
        <img
          src={`https://i.ytimg.com/vi/${entry.track.id}/mqdefault.jpg`}
          alt=""
        />
        <button
          class="song-title"
          onclick={() =>
            void playTrack(entry.track).catch((e) => {
              error = errorText(e);
            })}
        >
          <strong>
            {entry.track.title}
            {#if offlineStore.ids.has(entry.track.id)}
              <span class="offline-dot-badge" title={t("Tersedia offline")}>
                ↓
              </span>
            {/if}
          </strong>
          <span>{entry.track.channel ?? "YouTube"}</span>
        </button>
        <details>
          <summary
            aria-label={t("Tindakan untuk {title}", {
              title: entry.track.title,
            })}
          >
            •••
          </summary>
          <div class="song-actions">
            <button
              disabled={busy || index === 0}
              onclick={() => void move(index, index - 1)}
            >
              {t("Pindah ke atas")}
            </button>
            <button
              disabled={busy || index === entries.length - 1}
              onclick={() => void move(index, index + 1)}
            >
              {t("Pindah ke bawah")}
            </button>
            <button
              onclick={async (event) => {
                const menu = event.currentTarget.closest("details");
                if (menu) menu.open = false;
                try {
                  notice = t("Menyiapkan radio dari “{title}”…", {
                    title: entry.track.title,
                  });
                  const radioEntries = await invoke<Entry[]>("start_song_radio", {
                    track: entry.track,
                  });
                  window.dispatchEvent(new Event("queue-changed"));
                  if (radioEntries[0]) {
                    await playTrack(
                      radioEntries[0].track,
                      radioEntries[0].entry_id,
                    );
                  }
                  notice = t("Radio dimulai dari “{title}” ({count} lagu).", {
                    title: entry.track.title,
                    count: radioEntries.length,
                  });
                } catch (e) {
                  error = errorText(e);
                }
              }}
            >
              {t("Mulai radio dari lagu ini")}
            </button>
            {#if entry.track.channel}
              <button
                onclick={(event) => {
                  const menu = event.currentTarget.closest("details");
                  if (menu) menu.open = false;
                  openChannel(entry.track.channel, entry.track.id);
                }}
              >
                {t("Lihat channel uploader")}
              </button>
            {/if}
            <button
              onclick={async (event) => {
                const menu = event.currentTarget.closest("details");
                if (menu) menu.open = false;
                try {
                  notice = t("Menyimpan {title} ke offline…", {
                    title: entry.track.title,
                  });
                  await invoke("save_offline_track", {
                    track: {
                      ...entry.track,
                      channel: entry.track.channel ?? null,
                    },
                  });
                  window.dispatchEvent(new Event("offline-changed"));
                  showToast(
                    t("Tersimpan offline: {title}", {
                      title: entry.track.title,
                    }),
                  );
                  notice = "";
                } catch (e) {
                  notice = "";
                  error = errorText(e);
                }
              }}
            >
              {t("Simpan offline")}
            </button>
            <button
              onclick={async (event) => {
                const menu = event.currentTarget.closest("details");
                if (menu) menu.open = false;
                try {
                  await invoke("enqueue_next", { track: entry.track });
                  window.dispatchEvent(new Event("queue-changed"));
                } catch (e) {
                  error = errorText(e);
                }
              }}
            >
              {t("Putar berikutnya")}
            </button>
            <button
              onclick={async () => {
                try {
                  await invoke("enqueue", { track: entry.track });
                  window.dispatchEvent(new Event("queue-changed"));
                } catch (e) {
                  error = errorText(e);
                }
              }}
            >
              {t("Tambah ke antrean")}
            </button>
            <button
              disabled={busy}
              onclick={async () => {
                busy = true;
                try {
                  await invoke("remove_track", { entryId: entry.entry_id });
                  entries = entries.filter((r) => r.entry_id !== entry.entry_id);
                  error = "";
                  window.dispatchEvent(new Event("library-changed"));
                } catch (e) {
                  error = errorText(e);
                } finally {
                  busy = false;
                }
              }}
            >
              {t("Hapus dari playlist")}
            </button>
          </div>
        </details>
      </li>
    {/each}
  </ol>

  {#if error}
    <p role="alert">{error}</p>
  {/if}
</section>
