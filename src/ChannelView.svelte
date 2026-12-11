<script lang="ts">
  import { invoke } from "@tauri-apps/api/core";
  import { errorText, t } from "./i18n.svelte";
  import { playTrack, type Entry, type Track } from "./playback.svelte";
  import PlaylistPicker from "./PlaylistPicker.svelte";
  import { offlineStore } from "./offlineStore.svelte";
  import { showToast } from "./toast.svelte";
  import type { ChannelTarget } from "./channelNav";
  import { floatingMenu } from "./floatingMenu";

  type ChannelProfile = {
    name: string;
    channelId?: string | null;
    channelUrl: string;
    avatarUrl?: string | null;
    subscriberText?: string | null;
    tracks: Track[];
  };

  let {
    target,
    onBack,
  }: {
    target: ChannelTarget;
    onBack: () => void;
  } = $props();

  let profile = $state<ChannelProfile | null>(null);
  let loading = $state(true);
  let error = $state("");
  let picker = $state<Track | null>(null);
  let savingId = $state<string | null>(null);

  $effect(() => {
    const channelName = target.name;
    const videoId = target.videoId ?? null;
    let alive = true;
    loading = true;
    error = "";
    profile = null;
    void invoke<ChannelProfile>("inspect_channel", { channelName, videoId })
      .then((res) => {
        if (alive) profile = res;
      })
      .catch((e) => {
        if (alive) error = errorText(e);
      })
      .finally(() => {
        if (alive) loading = false;
      });
    return () => {
      alive = false;
    };
  });

  async function playAll(shuffle: boolean) {
    if (!profile?.tracks.length) return;
    try {
      const entries = await invoke<Entry[]>("play_tracks_now", {
        tracks: profile.tracks,
        shuffle,
      });
      window.dispatchEvent(new Event("queue-changed"));
      if (entries[0]) await playTrack(entries[0].track, entries[0].entry_id);
    } catch (e) {
      error = errorText(e);
    }
  }

  async function saveOffline(track: Track) {
    if (savingId) return;
    savingId = track.id;
    try {
      showToast(t("Menyimpan {title} ke offline…", { title: track.title }));
      await invoke("save_offline_track", {
        track: { ...track, channel: track.channel ?? null },
      });
      window.dispatchEvent(new Event("offline-changed"));
      showToast(t("Tersimpan offline: {title}", { title: track.title }));
    } catch (e) {
      error = errorText(e);
    } finally {
      savingId = null;
    }
  }
</script>

<section class="special-collection channel-view" aria-label={target.name}>
  <button type="button" class="playlist-back-btn" onclick={onBack}>
    ‹ {t("Kembali")}
  </button>

  <div class="special-hero channel-hero">
    <div class="channel-avatar-wrap">
      {#if profile?.avatarUrl}
        <img src={profile.avatarUrl} alt={profile.name} />
      {:else}
        <span class="channel-avatar-fallback">
          {target.name.slice(0, 1).toUpperCase()}
        </span>
      {/if}
    </div>
    <div class="special-hero-copy">
      <span class="special-hero-eyebrow">{t("Channel Uploader")}</span>
      <h2>{profile?.name ?? target.name}</h2>
      <p>
        {loading
          ? t("Memuat lagu dari channel…")
          : [
              profile?.subscriberText,
              t("{count} lagu ditemukan", {
                count: profile?.tracks.length ?? 0,
              }),
            ]
              .filter(Boolean)
              .join(" · ")}
      </p>
      <div class="special-hero-actions">
        <button
          type="button"
          class="primary-button"
          disabled={loading || !profile?.tracks.length}
          onclick={() => void playAll(false)}
        >
          {t("Putar semua")}
        </button>
        <button
          type="button"
          class="secondary-action-btn"
          disabled={loading || (profile?.tracks.length ?? 0) < 2}
          onclick={() => void playAll(true)}
        >
          {t("Acak & putar")}
        </button>
        {#if profile?.channelUrl}
          <button
            type="button"
            class="secondary-action-btn"
            onclick={() =>
              void invoke("open_external_url", {
                url: profile!.channelUrl,
              }).catch((e) => {
                error = errorText(e);
              })}
          >
            {t("Buka di YouTube")}
          </button>
        {/if}
      </div>
    </div>
  </div>

  {#if error}
    <p role="alert">{error}</p>
  {/if}

  {#if loading}
    <p class="empty-state">{t("Memuat lagu dari channel…")}</p>
  {:else if !profile?.tracks.length}
    <p class="empty-state">
      {t("Belum ada lagu yang dapat dimuat dari channel ini.")}
    </p>
  {:else}
    <ul class="collection-track-list">
      {#each profile.tracks as track, idx (track.id)}
        <li class="collection-track-row">
          <span class="collection-track-index">{idx + 1}</span>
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
              <small>{track.channel ?? profile.name}</small>
            </span>
          </button>
          <span></span>
          <!-- svelte-ignore a11y_no_noninteractive_element_interactions -->
          <details
            class="track-menu"
            use:floatingMenu
            onkeydown={(event) => {
              if (event.key === "Escape") event.currentTarget.open = false;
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
                  await invoke("enqueue_next", {
                    track: { ...track, channel: track.channel ?? null },
                  });
                  window.dispatchEvent(new Event("queue-changed"));
                  showToast(
                    t("Akan diputar berikutnya: {title}", { title: track.title }),
                  );
                }}
              >
                {t("Putar berikutnya")}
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
          showToast(
            t("{title} ditambahkan ke playlist.", { title: picker.title }),
          );
        }
      }}
    />
  {/if}
</section>
