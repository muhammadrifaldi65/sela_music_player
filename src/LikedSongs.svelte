<script lang="ts">
  import { onMount } from "svelte";
  import { invoke } from "@tauri-apps/api/core";
  import { errorText, t } from "./i18n.svelte";
  import { playTrack, playback, type Entry, type Track } from "./playback.svelte";
  import PlaylistPicker from "./PlaylistPicker.svelte";
  import { submitTrackFeedback } from "./genreDiscovery.svelte";
  import { offlineStore } from "./offlineStore.svelte";
  import { showToast } from "./toast.svelte";
  import { floatingMenu } from "./floatingMenu";

  let tracks = $state<Track[]>([]);
  let loading = $state(true);
  let filter = $state("");
  let notice = $state("");
  let error = $state("");
  let picker = $state<Track | null>(null);
  let savingId = $state<string | null>(null);

  async function load() {
    try {
      error = "";
      tracks = await invoke<Track[]>("liked_tracks");
    } catch (e) {
      error = errorText(e);
    } finally {
      loading = false;
    }
  }

  onMount(() => {
    void load();
    const onChanged = () => void load();
    window.addEventListener("feedback-changed", onChanged);
    window.addEventListener("library-changed", onChanged);
    return () => {
      window.removeEventListener("feedback-changed", onChanged);
      window.removeEventListener("library-changed", onChanged);
    };
  });

  async function playAll(shuffle: boolean) {
    try {
      error = "";
      const entries = await invoke<Entry[]>("play_liked_tracks", { shuffle });
      window.dispatchEvent(new Event("queue-changed"));
      if (entries[0]) await playTrack(entries[0].track, entries[0].entry_id);
    } catch (e) {
      error = errorText(e);
    }
  }

  async function saveOffline(track: Track) {
    if (savingId) return;
    savingId = track.id;
    error = "";
    notice = t("Menyimpan {title} ke offline…", { title: track.title });
    try {
      await invoke("save_offline_track", {
        track: { ...track, channel: track.channel ?? null },
      });
      showToast(t("Tersimpan offline: {title}", { title: track.title }));
      notice = "";
      window.dispatchEvent(new Event("offline-changed"));
    } catch (e) {
      notice = "";
      error = errorText(e);
    } finally {
      savingId = null;
    }
  }

  const visible = $derived.by(() => {
    const query = filter.trim().toLowerCase();
    return query
      ? tracks.filter(
          (item) =>
            item.title.toLowerCase().includes(query) ||
            (item.channel ?? "").toLowerCase().includes(query),
        )
      : tracks;
  });
</script>

<section class="special-collection" aria-label={t("Lagu yang Disukai")}>
  <div class="special-hero special-hero-liked">
    <div class="special-hero-badge" aria-hidden="true">
      <svg viewBox="0 0 24 24" fill="currentColor">
        <path
          d="M12 21.35l-1.45-1.32C5.4 15.36 2 12.28 2 8.5 2 5.42 4.42 3 7.5 3c1.74 0 3.41.81 4.5 2.09C13.09 3.81 14.76 3 16.5 3 19.58 3 22 5.42 22 8.5c0 3.78-3.4 6.86-8.55 11.54L12 21.35Z"
        />
      </svg>
    </div>
    <div class="special-hero-copy">
      <span class="special-hero-eyebrow">{t("Playlist otomatis")}</span>
      <h2>{t("Lagu yang Disukai")}</h2>
      <p>
        {t("{count} lagu favorit · Dipakai untuk melatih rekomendasi Beranda", {
          count: tracks.length,
        })}
      </p>
      <div class="special-hero-actions">
        <button
          type="button"
          class="primary-button"
          disabled={tracks.length === 0}
          onclick={() => void playAll(false)}
        >
          {t("Putar semua")}
        </button>
        <button
          type="button"
          class="secondary-action-btn"
          disabled={tracks.length < 2}
          onclick={() => void playAll(true)}
        >
          {t("Acak & putar")}
        </button>
      </div>
    </div>
  </div>

  {#if tracks.length > 3}
    <div class="special-filter-bar">
      <input
        type="search"
        bind:value={filter}
        placeholder={t("Filter lagu yang disukai…")}
        aria-label={t("Filter lagu yang disukai…")}
      />
    </div>
  {/if}

  {#if notice}
    <p class="special-notice" role="status">{notice}</p>
  {/if}
  {#if error}
    <p role="alert">{error}</p>
  {/if}

  {#if loading}
    <p class="empty-state">{t("Memuat lagu yang disukai…")}</p>
  {:else if visible.length === 0}
    <div class="empty-state">
      <p>
        {tracks.length === 0
          ? t(
              "Belum ada lagu yang disukai. Tekan tombol jempol/suka saat memutar lagu agar masuk ke sini.",
            )
          : t("Tidak ada lagu yang cocok dengan filter.")}
      </p>
    </div>
  {:else}
    <ul class="collection-track-list">
      {#each visible as track, idx (track.id)}
        {@const isPlaying = (playback.current?.track.id ?? playback.state?.track?.id) === track.id}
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
              src={`https://i.ytimg.com/vi/${track.id}/mqdefault.jpg`}
              alt=""
              loading="lazy"
            />
            <span class="collection-track-meta">
              <strong>
                {track.title}
                {#if offlineStore.ids.has(track.id)}
                  <span class="offline-dot-badge" title={t("Tersedia offline")}>
                    ↓
                  </span>
                {/if}
              </strong>
              <small>{track.channel ?? t("Artis tidak diketahui")}</small>
            </span>
          </button>
          <button
            type="button"
            class="collection-unlike-btn"
            title={t("Hapus suka")}
            aria-label={t("Hapus suka")}
            onclick={() =>
              void submitTrackFeedback(track, 0).catch((e) => {
                error = errorText(e);
              })}
          >
            <svg viewBox="0 0 24 24" fill="currentColor" aria-hidden="true">
              <path
                d="M12 21.35l-1.45-1.32C5.4 15.36 2 12.28 2 8.5 2 5.42 4.42 3 7.5 3c1.74 0 3.41.81 4.5 2.09C13.09 3.81 14.76 3 16.5 3 19.58 3 22 5.42 22 8.5c0 3.78-3.4 6.86-8.55 11.54L12 21.35Z"
              />
            </svg>
          </button>
          <!-- svelte-ignore a11y_no_noninteractive_element_interactions -->
          <details
            class="track-menu"
            use:floatingMenu
            onkeydown={(event) => {
              if (event.key === "Escape") {
                event.currentTarget.open = false;
                event.currentTarget.querySelector("summary")?.focus();
              }
            }}
            onfocusout={(event) => {
              if (
                !event.currentTarget.contains(
                  event.relatedTarget as Node | null,
                )
              ) {
                event.currentTarget.open = false;
              }
            }}
          >
            <summary
              aria-label={t("Tindakan untuk {title}", { title: track.title })}
            >
              <svg
                width="16"
                height="16"
                viewBox="0 0 24 24"
                fill="currentColor"
                aria-hidden="true"
              >
                <circle cx="6" cy="12" r="1.7" />
                <circle cx="12" cy="12" r="1.7" />
                <circle cx="18" cy="12" r="1.7" />
              </svg>
            </summary>
            <div class="track-menu-actions">
              <button
                onclick={(event) => {
                  const menu = event.currentTarget.closest("details");
                  if (menu) menu.open = false;
                  void saveOffline(track);
                }}
              >
                {savingId === track.id
                  ? t("Menyimpan offline…")
                  : t("Simpan offline")}
              </button>
              <button
                onclick={async (event) => {
                  const menu = event.currentTarget.closest("details");
                  if (menu) menu.open = false;
                  try {
                    await invoke("enqueue_next", {
                      track: { ...track, channel: track.channel ?? null },
                    });
                    window.dispatchEvent(new Event("queue-changed"));
                    notice = t("Akan diputar berikutnya: {title}", {
                      title: track.title,
                    });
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
                    const entries = await invoke<Entry[]>("start_song_radio", {
                      track: { ...track, channel: track.channel ?? null },
                    });
                    window.dispatchEvent(new Event("queue-changed"));
                    if (entries[0]) {
                      await playTrack(entries[0].track, entries[0].entry_id);
                    }
                  } catch (e) {
                    error = errorText(e);
                  }
                }}
              >
                {t("Mulai radio dari lagu ini")}
              </button>
              <button
                onclick={(event) => {
                  const menu = event.currentTarget.closest("details");
                  if (menu) menu.open = false;
                  picker = track;
                }}
              >
                {t("Tambah ke playlist")}
              </button>
              <button
                onclick={(event) => {
                  const menu = event.currentTarget.closest("details");
                  if (menu) menu.open = false;
                  void submitTrackFeedback(track, 0).catch((e) => {
                    error = errorText(e);
                  });
                }}
              >
                {t("Hapus suka")}
              </button>
            </div>
          </details>
        </li>
      {/each}
    </ul>
  {/if}

  {#if picker}
    <PlaylistPicker
      track={picker}
      onClose={() => (picker = null)}
      onAdded={() => {
        if (picker) {
          notice = t("{title} ditambahkan ke playlist.", { title: picker.title });
        }
      }}
    />
  {/if}
</section>
