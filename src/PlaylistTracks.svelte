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
  import { floatingMenu } from "./floatingMenu";

  let { playlist }: { playlist: { id: number; name: string } } = $props();

  let entries = $state<Entry[]>([]);
  let error = $state("");
  let notice = $state("");
  let filter = $state("");
  let busy = $state(false);
  let loading = $state(true);
  let activeSort = $state<"title" | "artist" | "newest" | null>(null);
  let batchOffline = $state<{ done: number; total: number } | null>(null);
  let cancelBatch = false;

  const currentTrackId = $derived(
    playback.state?.track?.id ?? playback.current?.track.id ?? null,
  );
  const isPlayingNow = $derived(Boolean(playback.state && !playback.state.paused));

  const coverUrl = $derived(
    entries[0] ? `https://i.ytimg.com/vi/${entries[0].track.id}/hqdefault.jpg` : "",
  );
  const offlineCount = $derived(
    entries.filter((e) => offlineStore.ids.has(e.track.id)).length,
  );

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
      activeSort = by;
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
  class="pl-studio"
  aria-label={t("Isi playlist {name}", { name: playlist.name })}
  aria-busy={loading || busy}
>
  <!-- Atmospheric Split-Canvas Playlist Hero -->
  <header
    class="pl-studio-hero"
    style={coverUrl ? `--pl-banner: url("${coverUrl}")` : undefined}
  >
    {#if coverUrl}
      <div class="pl-hero-backdrop" aria-hidden="true"></div>
    {/if}
    <div class="pl-hero-scrim" aria-hidden="true"></div>

    <div class="pl-hero-inner">
      <div class="pl-cover-frame">
        {#if coverUrl}
          <img src={coverUrl} alt={playlist.name} draggable="false" />
        {:else}
          <span class="pl-cover-fallback" aria-hidden="true">
            {playlist.name.slice(0, 1).toUpperCase()}
          </span>
        {/if}
      </div>

      <div class="pl-hero-copy">
        <div class="pl-badge-row">
          <span class="pl-eyebrow-pill">{t("Playlist pribadi")}</span>
          <span class="pl-meta-pill">
            {t("{count} lagu", { count: entries.length })}
          </span>
          {#if offlineCount > 0}
            <span class="pl-meta-pill is-offline">
              ↓ {offlineCount} offline
            </span>
          {/if}
        </div>

        <h2>{playlist.name}</h2>

        <p class="pl-hero-sub">
          {t("{count} lagu · tersimpan di perangkat", { count: entries.length })}
        </p>

        <div class="pl-action-dock">
          <button
            type="button"
            class="pl-btn-primary"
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
            <svg width="14" height="14" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true">
              <path d="M8 5v14l11-7z" />
            </svg>
            {t("Putar semua")}
          </button>

          {#if entries.length >= 2}
            <button
              type="button"
              class="pl-btn-glass"
              disabled={playback.loading || busy || loading}
              onclick={() => void playShuffled()}
            >
              <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                <path d="M16 3h5v5M4 20 21 3M21 16v5h-5M15 15l6 6M4 4l5 5" />
              </svg>
              {t("Acak & putar")}
            </button>
          {/if}

          {#if entries.length > 0}
            <button
              type="button"
              class={`pl-btn-glass ${batchOffline ? "is-busy" : ""}`}
              disabled={loading}
              onclick={() => void downloadAllOffline()}
            >
              <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                <path d="M12 4v11m0 0-4.5-4.5M12 15l4.5-4.5M5 19h14" />
              </svg>
              {batchOffline
                ? t("Mengunduh {done}/{total}… (Batal)", {
                    done: batchOffline.done,
                    total: batchOffline.total,
                  })
                : t("Unduh semua offline")}
            </button>
          {/if}
        </div>
      </div>
    </div>
  </header>

  <!-- Unified Filter + Organize Toolbar -->
  {#if entries.length >= 2}
    <div class="pl-toolbar">
      {#if entries.length > 3}
        <label class="pl-search-box">
          <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" aria-hidden="true">
            <circle cx="11" cy="11" r="7" />
            <path d="m20 20-4.35-4.35" />
          </svg>
          <input
            type="search"
            bind:value={filter}
            placeholder={t("Cari lagu di dalam playlist…")}
            aria-label={t("Cari lagu di dalam playlist…")}
          />
        </label>
      {/if}

      <div class="pl-sort-group" role="group" aria-label={t("Urutkan playlist")}>
        <button
          type="button"
          class={activeSort === "title" ? "is-active" : undefined}
          disabled={busy}
          onclick={() => void sortBy("title")}
        >
          {t("Urutkan A–Z")}
        </button>
        <button
          type="button"
          class={activeSort === "artist" ? "is-active" : undefined}
          disabled={busy}
          onclick={() => void sortBy("artist")}
        >
          {t("Urutkan Artis")}
        </button>
        <button
          type="button"
          class={activeSort === "newest" ? "is-active" : undefined}
          disabled={busy}
          onclick={() => void sortBy("newest")}
        >
          {t("Terbaru")}
        </button>
        <button
          type="button"
          class="pl-dedup-btn"
          disabled={busy}
          onclick={() => void deduplicate()}
        >
          {t("Hapus duplikat")}
        </button>
      </div>
    </div>
  {/if}

  {#if notice}
    <p class="home-notice" role="status">{notice}</p>
  {/if}

  {#if loading}
    <div class="pl-skeleton" aria-hidden="true">
      {#each [0, 1, 2, 3, 4] as idx (idx)}
        <div class="pl-skel-row"></div>
      {/each}
    </div>
  {:else if !entries.length}
    <div class="pl-empty">
      <p>{t("Tambahkan lagu dari pencarian untuk mengisi playlist ini.")}</p>
    </div>
  {:else}
    <div class="pl-list-shell">
      <div class="pl-list-head" aria-hidden="true">
        <span>#</span>
        <span>{t("Lagu")}</span>
        <span></span>
      </div>

      <ol class="pl-song-list">
        {#each visibleEntries as entry, index (entry.entry_id)}
          {@const isActiveTrack = currentTrackId === entry.track.id}
          <li
            class={`pl-song-row ${isActiveTrack ? "is-playing" : ""}`}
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
            <span class="pl-row-idx">
              {#if isActiveTrack && isPlayingNow}
                <span class="pl-eq-bars" aria-hidden="true">
                  <i></i><i></i><i></i>
                </span>
              {:else}
                {String(index + 1).padStart(2, "0")}
              {/if}
            </span>

            <button
              type="button"
              class="pl-row-main"
              onclick={() =>
                void playTrack(entry.track).catch((e) => {
                  error = errorText(e);
                })}
            >
              <span class="pl-row-thumb">
                <img
                  src={`https://i.ytimg.com/vi/${entry.track.id}/mqdefault.jpg`}
                  alt=""
                  loading="lazy"
                />
              </span>
              <span class="pl-row-copy">
                <strong>
                  {entry.track.title}
                  {#if offlineStore.ids.has(entry.track.id)}
                    <span class="offline-dot-badge" title={t("Tersedia offline")}>↓</span>
                  {/if}
                </strong>
                <span>{entry.track.channel ?? "YouTube"}</span>
              </span>
            </button>

            <!-- svelte-ignore a11y_no_noninteractive_element_interactions -->
            <details
              class="track-menu"
              use:floatingMenu
              onkeydown={(event) => {
                if (event.key === "Escape") event.currentTarget.open = false;
              }}
              onfocusout={(event) => {
                if (!event.currentTarget.contains(event.relatedTarget as Node | null)) {
                  event.currentTarget.open = false;
                }
              }}
            >
              <summary
                aria-label={t("Tindakan untuk {title}", {
                  title: entry.track.title,
                })}
              >
                <svg width="16" height="16" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true">
                  <circle cx="6" cy="12" r="1.7" />
                  <circle cx="12" cy="12" r="1.7" />
                  <circle cx="18" cy="12" r="1.7" />
                </svg>
              </summary>
              <div class="track-menu-actions">
                <button
                  disabled={busy || index === 0}
                  onclick={(event) => {
                    const menu = event.currentTarget.closest("details");
                    if (menu) menu.open = false;
                    void move(index, index - 1);
                  }}
                >
                  {t("Pindah ke atas")}
                </button>
                <button
                  disabled={busy || index === entries.length - 1}
                  onclick={(event) => {
                    const menu = event.currentTarget.closest("details");
                    if (menu) menu.open = false;
                    void move(index, index + 1);
                  }}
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
                      showToast(t("Akan diputar berikutnya: {title}", { title: entry.track.title }));
                    } catch (e) {
                      error = errorText(e);
                    }
                  }}
                >
                  {t("Putar berikutnya")}
                </button>
                <button
                  onclick={async (event) => {
                    const menu = event.currentTarget.closest("details");
                    if (menu) menu.open = false;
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
                  onclick={async (event) => {
                    const menu = event.currentTarget.closest("details");
                    if (menu) menu.open = false;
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
    </div>
  {/if}

  {#if error}
    <p role="alert">{error}</p>
  {/if}
</section>

<style>
  .pl-studio {
    display: flex;
    flex-direction: column;
    gap: 16px;
    padding-bottom: 24px;
  }

  /* Atmospheric Split-Canvas Playlist Hero */
  .pl-studio-hero {
    position: relative;
    border-radius: 22px;
    overflow: hidden;
    border: 1px solid rgba(255, 255, 255, 0.09);
    background: var(--surface-low);
    min-height: 204px;
    display: flex;
    align-items: flex-end;
  }

  .pl-hero-backdrop {
    position: absolute;
    inset: -8px;
    background-image: var(--pl-banner);
    background-size: cover;
    background-position: center;
    filter: blur(10px) saturate(1.28) brightness(0.66);
    transform: scale(1.06);
    pointer-events: none;
  }

  .pl-hero-scrim {
    position: absolute;
    inset: 0;
    background:
      linear-gradient(96deg, rgba(10, 11, 15, 0.88) 0%, rgba(10, 11, 15, 0.58) 50%, rgba(10, 11, 15, 0.25) 100%),
      linear-gradient(to top, rgba(10, 11, 15, 0.88) 0%, transparent 65%);
    pointer-events: none;
  }

  .pl-hero-inner {
    position: relative;
    z-index: 1;
    width: 100%;
    padding: 24px 26px;
    display: flex;
    align-items: center;
    gap: 24px;
  }

  .pl-cover-frame {
    width: 146px;
    height: 146px;
    border-radius: 20px;
    overflow: hidden;
    flex-shrink: 0;
    background: var(--surface-2);
    border: 1.5px solid rgba(255, 255, 255, 0.16);
    box-shadow: 0 18px 40px rgba(0, 0, 0, 0.52);
    display: grid;
    place-items: center;
  }

  .pl-cover-frame img {
    width: 100%;
    height: 100%;
    object-fit: cover;
    transform: scale(1.36);
  }

  .pl-cover-fallback {
    font-family: var(--font-headline);
    font-size: 52px;
    font-weight: 800;
    color: var(--accent);
  }

  .pl-hero-copy {
    flex: 1;
    min-width: 0;
    display: flex;
    flex-direction: column;
    gap: 8px;
  }

  .pl-badge-row {
    display: flex;
    align-items: center;
    flex-wrap: wrap;
    gap: 8px;
  }

  .pl-eyebrow-pill {
    padding: 3px 10px;
    border-radius: 9999px;
    background: color-mix(in srgb, var(--accent) 22%, rgba(255, 255, 255, 0.08));
    color: var(--accent);
    font-size: 11px;
    font-weight: 700;
    letter-spacing: 0.05em;
    text-transform: uppercase;
  }

  .pl-meta-pill {
    padding: 3px 10px;
    border-radius: 9999px;
    background: rgba(255, 255, 255, 0.09);
    color: rgba(255, 255, 255, 0.82);
    font-size: 11.5px;
    font-weight: 600;
  }

  .pl-meta-pill.is-offline {
    background: rgba(16, 185, 129, 0.18);
    color: #6ee7b7;
  }

  .pl-hero-copy h2 {
    margin: 0;
    font-family: var(--font-headline);
    font-size: clamp(24px, 3.4vw, 40px);
    font-weight: 800;
    letter-spacing: -0.03em;
    line-height: 1.08;
    color: #ffffff;
  }

  .pl-hero-sub {
    margin: 0;
    font-size: 13px;
    color: rgba(255, 255, 255, 0.65);
  }

  .pl-action-dock {
    display: flex;
    align-items: center;
    flex-wrap: wrap;
    gap: 8px;
    margin-top: 6px;
  }

  .pl-btn-primary {
    display: inline-flex;
    align-items: center;
    gap: 7px;
    padding: 9px 18px;
    min-height: 38px;
    border: 0;
    border-radius: 9999px;
    background: var(--accent);
    color: var(--on-accent, #083256);
    font-size: 13px;
    font-weight: 700;
    cursor: pointer;
    transition: transform 150ms cubic-bezier(0.22, 1, 0.36, 1), filter 150ms ease;
  }

  .pl-btn-primary:hover:not(:disabled) {
    filter: brightness(1.06);
  }

  .pl-btn-glass {
    display: inline-flex;
    align-items: center;
    gap: 7px;
    padding: 9px 15px;
    min-height: 38px;
    border-radius: 9999px;
    border: 1px solid rgba(255, 255, 255, 0.14);
    background: rgba(255, 255, 255, 0.08);
    backdrop-filter: blur(12px);
    color: #ffffff;
    font-size: 13px;
    font-weight: 600;
    cursor: pointer;
    transition: transform 150ms cubic-bezier(0.22, 1, 0.36, 1), background 150ms ease;
  }

  .pl-btn-glass:hover:not(:disabled) {
    background: rgba(255, 255, 255, 0.16);
  }

  /* Unified Filter + Sort Toolbar */
  .pl-toolbar {
    display: flex;
    align-items: center;
    justify-content: space-between;
    flex-wrap: wrap;
    gap: 10px;
  }

  .pl-search-box {
    display: inline-flex;
    align-items: center;
    gap: 8px;
    flex: 1;
    min-width: 210px;
    max-width: 340px;
    padding: 0 13px;
    min-height: 38px;
    border-radius: 12px;
    border: 1px solid var(--border);
    background: var(--surface-low);
    color: var(--text-muted);
    transition: border-color 150ms ease, background 150ms ease;
  }

  .pl-search-box:focus-within {
    border-color: color-mix(in srgb, var(--accent) 60%, transparent);
    background: var(--surface);
    color: var(--text);
  }

  .pl-search-box input {
    flex: 1;
    min-width: 0;
    border: 0 !important;
    background: transparent !important;
    box-shadow: none !important;
    padding: 6px 0 !important;
    min-height: 0 !important;
    font-size: 13px;
    color: var(--text);
    outline: none;
  }

  .pl-sort-group {
    display: inline-flex;
    align-items: center;
    flex-wrap: wrap;
    gap: 4px;
    padding: 4px;
    border-radius: 12px;
    border: 1px solid var(--border);
    background: var(--surface-low);
  }

  .pl-sort-group button {
    padding: 6px 11px;
    min-height: 30px;
    border: 0;
    border-radius: 8px;
    background: transparent;
    color: var(--text-muted);
    font-size: 12px;
    font-weight: 600;
    cursor: pointer;
    transition: background 150ms ease, color 150ms ease;
  }

  .pl-sort-group button:hover:not(:disabled) {
    background: var(--surface);
    color: var(--text);
  }

  .pl-sort-group button.is-active {
    background: color-mix(in srgb, var(--accent) 18%, var(--surface-2));
    color: var(--accent);
  }

  /* Song List Card Container */
  .pl-list-shell {
    border-radius: 18px;
    border: 1px solid var(--border);
    background: color-mix(in srgb, var(--surface-low) 84%, transparent);
    padding: 8px;
  }

  .pl-list-head {
    display: grid;
    grid-template-columns: 34px minmax(0, 1fr) 36px;
    gap: 10px;
    padding: 6px 12px 10px;
    border-bottom: 1px solid var(--border);
    margin-bottom: 6px;
    font-size: 11px;
    font-weight: 700;
    letter-spacing: 0.06em;
    text-transform: uppercase;
    color: var(--text-muted);
  }

  .pl-list-head span:first-child {
    text-align: center;
  }

  .pl-song-list {
    list-style: none;
    margin: 0;
    padding: 0;
    display: flex;
    flex-direction: column;
    gap: 2px;
  }

  .pl-song-row {
    display: grid;
    grid-template-columns: 34px minmax(0, 1fr) auto;
    align-items: center;
    gap: 10px;
    padding: 6px 10px;
    border-radius: 12px;
    transition: background 140ms ease;
  }

  .pl-song-row:hover {
    background: var(--surface);
  }

  .pl-song-row.is-playing {
    background: color-mix(in srgb, var(--accent) 12%, var(--surface));
  }

  .pl-row-idx {
    font-family: "Red Hat Mono", monospace;
    font-size: 12px;
    color: var(--text-muted);
    display: grid;
    place-items: center;
  }

  .pl-song-row.is-playing .pl-row-idx {
    color: var(--accent);
  }

  /* Lightweight CSS-only 3-bar active equalizer */
  .pl-eq-bars {
    display: inline-flex;
    align-items: flex-end;
    gap: 2px;
    height: 13px;
  }

  .pl-eq-bars i {
    display: block;
    width: 2.5px;
    height: 100%;
    border-radius: 9999px;
    background: var(--accent);
    transform-origin: bottom;
    animation: pl-eq-bounce 0.85s ease-in-out infinite alternate;
  }

  .pl-eq-bars i:nth-child(2) {
    animation-delay: 0.22s;
  }

  .pl-eq-bars i:nth-child(3) {
    animation-delay: 0.44s;
  }

  @keyframes pl-eq-bounce {
    from {
      transform: scaleY(0.25);
    }
    to {
      transform: scaleY(1);
    }
  }

  .pl-row-main {
    display: flex;
    align-items: center;
    gap: 12px;
    min-width: 0;
    padding: 0;
    border: 0;
    background: transparent;
    text-align: left;
    cursor: pointer;
  }

  .pl-row-thumb {
    width: 44px;
    height: 44px;
    border-radius: 9px;
    overflow: hidden;
    flex-shrink: 0;
    background: var(--surface-2);
  }

  .pl-row-thumb img {
    width: 100%;
    height: 100%;
    object-fit: cover;
    transform: scale(1.36);
  }

  .pl-row-copy {
    min-width: 0;
    display: grid;
    gap: 2px;
  }

  .pl-row-copy strong {
    font-size: 14px;
    font-weight: 600;
    color: var(--text);
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
  }

  .pl-song-row.is-playing .pl-row-copy strong {
    color: var(--accent);
  }

  .pl-row-copy span {
    font-size: 12px;
    color: var(--text-muted);
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
  }

  .pl-empty {
    padding: 36px 20px;
    text-align: center;
    border-radius: 16px;
    border: 1px dashed var(--border);
    color: var(--text-muted);
  }

  .pl-skeleton {
    display: grid;
    gap: 8px;
  }

  .pl-skel-row {
    height: 54px;
    border-radius: 12px;
    background: rgba(255, 255, 255, 0.05);
  }

  @media (max-width: 680px) {
    .pl-hero-inner {
      flex-direction: column;
      align-items: flex-start;
      padding: 20px 18px;
      gap: 14px;
    }

    .pl-cover-frame {
      width: 112px;
      height: 112px;
      border-radius: 16px;
    }

    .pl-search-box {
      max-width: none;
      width: 100%;
    }

    .pl-list-head {
      display: none;
    }
  }
</style>
