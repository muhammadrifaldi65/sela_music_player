<script lang="ts">
  import { invoke } from "@tauri-apps/api/core";
  import { errorText, t } from "./i18n.svelte";
  import { playTrack, playback, type Entry, type Track } from "./playback.svelte";
  import PlaylistPicker from "./PlaylistPicker.svelte";
  import { offlineStore } from "./offlineStore.svelte";
  import { showToast } from "./toast.svelte";
  import { openChannel, type ChannelTarget } from "./channelNav";
  import { floatingMenu } from "./floatingMenu";

  type ChannelRelease = {
    browseId: string;
    title: string;
    subtitle?: string | null;
    thumbnail?: string | null;
    kind: "album" | "single" | "playlist";
  };

  type ChannelVideo = {
    id: string;
    title: string;
    channel?: string | null;
    subtitle?: string | null;
    thumbnail: string;
  };

  type RelatedArtist = {
    channelId: string;
    name: string;
    subtitle?: string | null;
    avatar?: string | null;
  };

  type ChannelProfile = {
    name: string;
    channelId?: string | null;
    channelUrl: string;
    bannerUrl?: string | null;
    avatarUrl?: string | null;
    subscriberText?: string | null;
    monthlyListeners?: string | null;
    description?: string | null;
    subscribed: boolean;
    signedIn: boolean;
    radioPlaylistId?: string | null;
    tracks: Track[];
    albums: ChannelRelease[];
    singles: ChannelRelease[];
    videos: ChannelVideo[];
    relatedArtists: RelatedArtist[];
  };

  type ChannelCollection = {
    browseId: string;
    title: string;
    subtitle?: string | null;
    thumbnail?: string | null;
    tracks: Track[];
  };

  type ChannelTab = "overview" | "songs" | "releases" | "videos" | "about";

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
  let activeTab = $state<ChannelTab>("overview");
  let picker = $state<Track | null>(null);
  let savingId = $state<string | null>(null);
  let subBusy = $state(false);
  let subscribed = $state(false);
  let avatarState = $state<"loading" | "loaded" | "error">("loading");
  let imgState = $state<Record<string, "loaded" | "error">>({});

  // Embedded Album / Single inspector
  let activeCollection = $state<ChannelCollection | null>(null);
  let loadingCollection = $state(false);

  const allReleases = $derived(
    profile ? [...profile.albums, ...profile.singles] : [],
  );

  $effect(() => {
    const channelName = target.name;
    const videoId = target.videoId ?? null;
    const channelId = target.channelId ?? null;
    let alive = true;
    loading = true;
    error = "";
    profile = null;
    activeTab = "overview";
    activeCollection = null;
    avatarState = "loading";
    imgState = {};

    void invoke<ChannelProfile>("inspect_channel", {
      channelName,
      videoId,
      channelId,
    })
      .then((res) => {
        if (!alive) return;
        profile = res;
        subscribed = res.subscribed;
        if (!res.avatarUrl) avatarState = "error";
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

  async function playTracks(tracks: Track[], shuffle: boolean) {
    if (!tracks.length) return;
    try {
      const entries = await invoke<Entry[]>("play_tracks_now", {
        tracks,
        shuffle,
      });
      window.dispatchEvent(new Event("queue-changed"));
      if (entries[0]) await playTrack(entries[0].track, entries[0].entry_id);
    } catch (e) {
      error = errorText(e);
    }
  }

  async function startArtistRadio() {
    const seed = profile?.tracks[0];
    if (!seed) return;
    try {
      showToast(t("Menyiapkan Radio {name}…", { name: profile?.name ?? target.name }));
      const entries = await invoke<Entry[]>("start_song_radio", { track: seed });
      window.dispatchEvent(new Event("queue-changed"));
      if (entries[0]) await playTrack(entries[0].track, entries[0].entry_id);
    } catch (e) {
      error = errorText(e);
    }
  }

  async function toggleSubscribe() {
    if (!profile?.channelId || subBusy) return;
    if (!profile.signedIn) {
      showToast(t("Masuk akun YouTube Music untuk berlangganan."));
      return;
    }
    subBusy = true;
    const next = !subscribed;
    try {
      subscribed = await invoke<boolean>("toggle_channel_subscribe", {
        channelId: profile.channelId,
        subscribe: next,
      });
      showToast(
        subscribed
          ? t("Berlangganan {name}", { name: profile.name })
          : t("Berhenti berlangganan {name}", { name: profile.name }),
      );
    } catch (e) {
      error = errorText(e);
    } finally {
      subBusy = false;
    }
  }

  async function openRelease(rel: ChannelRelease) {
    loadingCollection = true;
    activeCollection = {
      browseId: rel.browseId,
      title: rel.title,
      subtitle: rel.subtitle,
      thumbnail: rel.thumbnail,
      tracks: [],
    };
    try {
      const res = await invoke<ChannelCollection>("browse_channel_collection", {
        browseId: rel.browseId,
      });
      activeCollection = {
        ...res,
        thumbnail: res.thumbnail ?? rel.thumbnail,
        subtitle: res.subtitle ?? rel.subtitle,
      };
    } catch (e) {
      error = errorText(e);
      activeCollection = null;
    } finally {
      loadingCollection = false;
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

  function playVideo(vid: ChannelVideo) {
    const tr: Track = {
      id: vid.id,
      title: vid.title,
      channel: vid.channel ?? profile?.name ?? target.name,
    };
    void playTrack(tr).catch((e) => {
      error = errorText(e);
    });
  }
</script>

{#snippet trackRows(list: Track[])}
  <ul class="sc-track-list">
    {#each list as track, idx (track.id)}
      {@const isPlaying = (playback.current?.track.id ?? playback.state?.track?.id) === track.id}
      <li class="sc-track-row" class:is-playing={isPlaying}>
        <span class="sc-track-idx">
          {#if isPlaying}
            <span
              class="sela-eq-bars"
              class:is-paused={Boolean(playback.state?.paused)}
              aria-hidden="true"
            >
              <i></i><i></i><i></i>
            </span>
          {:else}
            {String(idx + 1).padStart(2, "0")}
          {/if}
        </span>
        <button
          type="button"
          class="sc-track-main"
          onclick={() =>
            void playTrack(track).catch((e) => {
              error = errorText(e);
            })}
        >
          <span class="sc-track-art">
            <img
              src={`https://i.ytimg.com/vi/${track.id}/mqdefault.jpg`}
              alt=""
              loading="lazy"
            />
          </span>
          <span class="sc-track-copy">
            <strong>
              {track.title}
              {#if offlineStore.ids.has(track.id)}
                <span class="offline-dot-badge" title={t("Tersedia offline")}>↓</span>
              {/if}
            </strong>
            <small>{track.channel ?? profile?.name ?? target.name}</small>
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
          <summary aria-label={t("Tindakan untuk {title}", { title: track.title })}>
            <svg width="16" height="16" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true">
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
              {savingId === track.id ? t("Menyimpan offline…") : t("Simpan offline")}
            </button>
            <button
              onclick={async (event) => {
                const menu = event.currentTarget.closest("details");
                if (menu) menu.open = false;
                await invoke("enqueue_next", {
                  track: { ...track, channel: track.channel ?? null },
                });
                window.dispatchEvent(new Event("queue-changed"));
                showToast(t("Akan diputar berikutnya: {title}", { title: track.title }));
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
{/snippet}

<section class="sela-channel-studio" aria-label={profile?.name ?? target.name}>
  <!-- Top Floating Navigation Bar -->
  <div class="sc-nav-bar">
    <button
      type="button"
      class="sc-back-pill"
      onclick={() => {
        if (activeCollection) {
          activeCollection = null;
        } else {
          onBack();
        }
      }}
    >
      <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
        <path d="m15 18-6-6 6-6" />
      </svg>
      <span>{activeCollection ? (profile?.name ?? target.name) : t("Kembali")}</span>
    </button>

    {#if profile?.channelUrl && !activeCollection}
      <button
        type="button"
        class="sc-ext-pill"
        onclick={() =>
          void invoke("open_external_url", { url: profile!.channelUrl }).catch((e) => {
            error = errorText(e);
          })}
      >
        <span>YouTube Music</span>
        <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
          <path d="M7 17 17 7M7 7h10v10" />
        </svg>
      </button>
    {/if}
  </div>

  {#if activeCollection}
    <!-- Embedded Studio Album / Single View -->
    <div class="sc-album-sheet">
      <div class="sc-album-hero">
        <div class="sc-album-cover">
          {#if activeCollection.thumbnail}
            <img
              src={activeCollection.thumbnail}
              alt={activeCollection.title}
              referrerpolicy="no-referrer"
            />
          {:else}
            <span>♪</span>
          {/if}
        </div>
        <div class="sc-album-info">
          <span class="sc-eyebrow">{profile?.name ?? target.name}</span>
          <h2>{activeCollection.title}</h2>
          {#if activeCollection.subtitle}
            <p class="sc-album-sub">{activeCollection.subtitle}</p>
          {/if}
          <div class="sc-action-dock">
            <button
              type="button"
              class="sc-btn-primary"
              disabled={loadingCollection || !activeCollection.tracks.length}
              onclick={() => void playTracks(activeCollection!.tracks, false)}
            >
              <svg width="14" height="14" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true">
                <path d="M8 5v14l11-7z" />
              </svg>
              {t("Putar semua")}
            </button>
            <button
              type="button"
              class="sc-btn-glass"
              disabled={loadingCollection || activeCollection.tracks.length < 2}
              onclick={() => void playTracks(activeCollection!.tracks, true)}
            >
              {t("Acak & putar")}
            </button>
          </div>
        </div>
      </div>

      {#if loadingCollection}
        <p class="sc-status">{t("Memuat daftar lagu…")}</p>
      {:else if !activeCollection.tracks.length}
        <p class="sc-status">{t("Belum ada lagu pada rilisan ini.")}</p>
      {:else}
        {@render trackRows(activeCollection.tracks)}
      {/if}
    </div>
  {:else}
    <!-- Exclusive Sela Studio Split-Canvas Artist Hero -->
    <header
      class="sc-studio-hero"
      style={profile?.bannerUrl || profile?.avatarUrl
        ? `--sc-banner: url("${profile?.bannerUrl ?? profile?.avatarUrl}")`
        : undefined}
    >
      <div class="sc-hero-backdrop" aria-hidden="true"></div>
      <div class="sc-hero-scrim" aria-hidden="true"></div>

      <div class="sc-hero-inner">
        <div class={`sc-portrait ${profile?.avatarUrl && avatarState === "loading" ? "is-shimmer" : ""}`}>
          {#if profile?.avatarUrl && avatarState !== "error"}
            <img
              src={profile.avatarUrl}
              alt={profile.name}
              referrerpolicy="no-referrer"
              class={avatarState === "loaded" ? "is-loaded" : ""}
              onload={() => (avatarState = "loaded")}
              onerror={() => (avatarState = "error")}
            />
          {:else}
            <span class="sc-portrait-fallback">
              {(profile?.name ?? target.name).slice(0, 1).toUpperCase()}
            </span>
          {/if}
        </div>

        <div class="sc-identity">
          <div class="sc-eyebrow-row">
            <span class="sc-eyebrow-badge">
              <svg width="11" height="11" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true">
                <path d="M12 2l2.4 4.8L20 7.6l-4 3.9.9 5.5-4.9-2.6L7.1 17l.9-5.5-4-3.9 5.6-.8L12 2z" />
              </svg>
              {t("Artis YouTube Music")}
            </span>
            {#if profile?.monthlyListeners}
              <span class="sc-stat-pill">{profile.monthlyListeners}</span>
            {/if}
            {#if profile?.subscriberText}
              <span class="sc-stat-pill">{profile.subscriberText}</span>
            {/if}
          </div>

          <h1>{profile?.name ?? target.name}</h1>

          {#if profile?.description}
            <p class="sc-hero-bio">{profile.description}</p>
          {/if}

          <div class="sc-action-dock">
            <button
              type="button"
              class="sc-btn-primary"
              disabled={loading || !profile?.tracks.length}
              onclick={() => void playTracks(profile!.tracks, false)}
            >
              <svg width="14" height="14" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true">
                <path d="M8 5v14l11-7z" />
              </svg>
              {t("Putar semua")}
            </button>
            <button
              type="button"
              class="sc-btn-glass"
              disabled={loading || (profile?.tracks.length ?? 0) < 2}
              onclick={() => void playTracks(profile!.tracks, true)}
            >
              {t("Acak")}
            </button>
            <button
              type="button"
              class="sc-btn-glass"
              disabled={loading || !profile?.tracks.length}
              onclick={() => void startArtistRadio()}
            >
              {t("Radio")}
            </button>
            {#if profile?.channelId && profile.signedIn}
              <button
                type="button"
                class={`sc-btn-glass ${subscribed ? "is-subscribed" : ""}`}
                disabled={subBusy}
                onclick={() => void toggleSubscribe()}
              >
                {subscribed ? `✓ ${t("Disubscribe")}` : `+ ${t("Subscribe")}`}
              </button>
            {/if}
          </div>
        </div>
      </div>
    </header>

    <!-- Signature Sela Studio Tab Dock -->
    <nav class="sc-studio-tabs" aria-label={t("Tab channel")}>
      <button
        type="button"
        class={activeTab === "overview" ? "is-active" : undefined}
        onclick={() => (activeTab = "overview")}
      >
        {t("Ikhtisar")}
      </button>
      <button
        type="button"
        class={activeTab === "songs" ? "is-active" : undefined}
        onclick={() => (activeTab = "songs")}
      >
        {t("Lagu")}
        {#if profile?.tracks.length}
          <span class="sc-tab-badge">{profile.tracks.length}</span>
        {/if}
      </button>
      {#if allReleases.length > 0}
        <button
          type="button"
          class={activeTab === "releases" ? "is-active" : undefined}
          onclick={() => (activeTab = "releases")}
        >
          {t("Rilisan")}
          <span class="sc-tab-badge">{allReleases.length}</span>
        </button>
      {/if}
      {#if (profile?.videos.length ?? 0) > 0}
        <button
          type="button"
          class={activeTab === "videos" ? "is-active" : undefined}
          onclick={() => (activeTab = "videos")}
        >
          {t("Video")}
          <span class="sc-tab-badge">{profile?.videos.length}</span>
        </button>
      {/if}
      <button
        type="button"
        class={activeTab === "about" ? "is-active" : undefined}
        onclick={() => (activeTab = "about")}
      >
        {t("Tentang")}
      </button>
    </nav>

    {#if error}
      <p class="sc-error" role="alert">{error}</p>
    {/if}

    {#if loading}
      <div class="sc-skeleton-wrap" aria-hidden="true">
        {#each [0, 1, 2, 3, 4] as i (i)}
          <div class="sc-skel-row"></div>
        {/each}
      </div>
    {:else if profile}
      {#if activeTab === "overview"}
        <div class="sc-panel">
          {#if profile.tracks.length > 0}
            <div class="sc-section">
              <div class="sc-section-head">
                <h3>{t("Lagu Populer")}</h3>
                {#if profile.tracks.length > 5}
                  <button
                    type="button"
                    class="sc-see-all"
                    onclick={() => (activeTab = "songs")}
                  >
                    {t("Lihat semua")} ({profile.tracks.length}) ›
                  </button>
                {/if}
              </div>
              {@render trackRows(profile.tracks.slice(0, 6))}
            </div>
          {/if}

          {#if allReleases.length > 0}
            <div class="sc-section">
              <div class="sc-section-head">
                <h3>{t("Diskografi & Rilisan")}</h3>
                {#if allReleases.length > 6}
                  <button
                    type="button"
                    class="sc-see-all"
                    onclick={() => (activeTab = "releases")}
                  >
                    {t("Lihat semua")} ›
                  </button>
                {/if}
              </div>
              <div class="sc-release-grid">
                {#each allReleases.slice(0, 8) as rel (rel.browseId)}
                  <button
                    type="button"
                    class="sc-release-card"
                    onclick={() => void openRelease(rel)}
                  >
                    <span class="sc-release-art">
                      {#if rel.thumbnail}
                        <img
                          src={rel.thumbnail}
                          alt={rel.title}
                          loading="lazy"
                          referrerpolicy="no-referrer"
                        />
                      {:else}
                        <span class="sc-release-empty">♪</span>
                      {/if}
                      <span class="sc-release-kind">
                        {rel.kind === "single" ? "Single" : "Album"}
                      </span>
                    </span>
                    <strong>{rel.title}</strong>
                    <small>{rel.subtitle ?? ""}</small>
                  </button>
                {/each}
              </div>
            </div>
          {/if}

          {#if profile.relatedArtists.length > 0}
            <div class="sc-section">
              <div class="sc-section-head">
                <h3>{t("Penggemar juga menyukai")}</h3>
              </div>
              <div class="sc-related-strip">
                {#each profile.relatedArtists as ra (ra.channelId)}
                  {@const k = `ra:${ra.channelId}`}
                  <button
                    type="button"
                    class="sc-related-card"
                    onclick={() => openChannel(ra.name, null, ra.channelId)}
                  >
                    <span class={`sc-related-avatar ${ra.avatar && !imgState[k] ? "is-shimmer" : ""}`}>
                      {#if ra.avatar && imgState[k] !== "error"}
                        <img
                          src={ra.avatar}
                          alt={ra.name}
                          loading="lazy"
                          referrerpolicy="no-referrer"
                          class={imgState[k] === "loaded" ? "is-loaded" : ""}
                          onload={() => (imgState = { ...imgState, [k]: "loaded" })}
                          onerror={() => (imgState = { ...imgState, [k]: "error" })}
                        />
                      {:else}
                        <span>{ra.name.slice(0, 1).toUpperCase()}</span>
                      {/if}
                    </span>
                    <strong>{ra.name}</strong>
                    {#if ra.subtitle}
                      <small>{ra.subtitle}</small>
                    {/if}
                  </button>
                {/each}
              </div>
            </div>
          {/if}
        </div>
      {:else if activeTab === "songs"}
        <div class="sc-panel">
          {#if profile.tracks.length}
            {@render trackRows(profile.tracks)}
          {:else}
            <p class="sc-status">{t("Belum ada lagu yang dapat dimuat dari channel ini.")}</p>
          {/if}
        </div>
      {:else if activeTab === "releases"}
        <div class="sc-panel">
          {#if profile.albums.length > 0}
            <div class="sc-section">
              <div class="sc-section-head"><h3>{t("Album")}</h3></div>
              <div class="sc-release-grid">
                {#each profile.albums as rel (rel.browseId)}
                  <button
                    type="button"
                    class="sc-release-card"
                    onclick={() => void openRelease(rel)}
                  >
                    <span class="sc-release-art">
                      {#if rel.thumbnail}
                        <img src={rel.thumbnail} alt={rel.title} loading="lazy" referrerpolicy="no-referrer" />
                      {:else}
                        <span class="sc-release-empty">♪</span>
                      {/if}
                    </span>
                    <strong>{rel.title}</strong>
                    <small>{rel.subtitle ?? ""}</small>
                  </button>
                {/each}
              </div>
            </div>
          {/if}

          {#if profile.singles.length > 0}
            <div class="sc-section">
              <div class="sc-section-head"><h3>{t("Single & EP")}</h3></div>
              <div class="sc-release-grid">
                {#each profile.singles as rel (rel.browseId)}
                  <button
                    type="button"
                    class="sc-release-card"
                    onclick={() => void openRelease(rel)}
                  >
                    <span class="sc-release-art">
                      {#if rel.thumbnail}
                        <img src={rel.thumbnail} alt={rel.title} loading="lazy" referrerpolicy="no-referrer" />
                      {:else}
                        <span class="sc-release-empty">♪</span>
                      {/if}
                    </span>
                    <strong>{rel.title}</strong>
                    <small>{rel.subtitle ?? ""}</small>
                  </button>
                {/each}
              </div>
            </div>
          {/if}
        </div>
      {:else if activeTab === "videos"}
        <div class="sc-panel">
          <div class="sc-video-grid">
            {#each profile.videos as vid (vid.id)}
              <button
                type="button"
                class="sc-video-card"
                onclick={() => playVideo(vid)}
              >
                <span class="sc-video-thumb">
                  <img src={vid.thumbnail} alt={vid.title} loading="lazy" referrerpolicy="no-referrer" />
                  <span class="sc-video-play" aria-hidden="true">▶</span>
                </span>
                <strong>{vid.title}</strong>
                <small>{vid.subtitle ?? profile.name}</small>
              </button>
            {/each}
          </div>
        </div>
      {:else if activeTab === "about"}
        <div class="sc-panel sc-about-grid">
          <div class="sc-about-card">
            <h3>{t("Biografi Artis")}</h3>
            <p>
              {profile.description || t("Tidak ada deskripsi resmi untuk channel ini.")}
            </p>
          </div>
          <div class="sc-about-stats">
            {#if profile.monthlyListeners}
              <div class="sc-stat-box">
                <small>{t("Pendengar bulanan")}</small>
                <strong>{profile.monthlyListeners}</strong>
              </div>
            {/if}
            {#if profile.subscriberText}
              <div class="sc-stat-box">
                <small>{t("Subscriber")}</small>
                <strong>{profile.subscriberText}</strong>
              </div>
            {/if}
            <div class="sc-stat-box">
              <small>{t("Katalog dimuat")}</small>
              <strong>
                {profile.tracks.length} {t("lagu")} · {allReleases.length} {t("rilisan")}
              </strong>
            </div>
          </div>
        </div>
      {/if}
    {/if}
  {/if}

  {#if picker}
    <PlaylistPicker
      track={picker}
      onClose={() => (picker = null)}
      onAdded={() => {
        if (picker) {
          showToast(t("{title} ditambahkan ke playlist.", { title: picker.title }));
        }
      }}
    />
  {/if}
</section>

<style>
  .sela-channel-studio {
    display: flex;
    flex-direction: column;
    gap: 18px;
    padding-bottom: 36px;
  }

  .sc-nav-bar {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 10px;
  }

  .sc-back-pill,
  .sc-ext-pill {
    display: inline-flex;
    align-items: center;
    gap: 6px;
    padding: 7px 14px;
    min-height: 36px;
    border-radius: 9999px;
    border: 1px solid var(--border);
    background: var(--surface);
    color: var(--text);
    font-size: 13px;
    font-weight: 600;
    cursor: pointer;
    transition: transform 150ms cubic-bezier(0.22, 1, 0.36, 1), background 150ms ease;
  }

  .sc-back-pill:hover,
  .sc-ext-pill:hover {
    background: var(--surface-2);
  }

  /* Exclusive Sela Studio Split-Canvas Hero */
  .sc-studio-hero {
    position: relative;
    border-radius: 22px;
    overflow: hidden;
    border: 1px solid rgba(255, 255, 255, 0.09);
    background: var(--surface-low);
    min-height: 226px;
    display: flex;
    align-items: flex-end;
  }

  .sc-hero-backdrop {
    position: absolute;
    inset: -6px;
    background-image: var(--sc-banner);
    background-size: cover;
    background-position: center 22%;
    filter: blur(3.5px) saturate(1.18) brightness(0.76);
    transform: scale(1.03);
    pointer-events: none;
  }

  .sc-hero-scrim {
    position: absolute;
    inset: 0;
    background:
      linear-gradient(96deg, rgba(10, 11, 15, 0.86) 0%, rgba(10, 11, 15, 0.56) 46%, rgba(10, 11, 15, 0.16) 100%),
      linear-gradient(to top, rgba(10, 11, 15, 0.84) 0%, transparent 60%);
    pointer-events: none;
  }

  .sc-hero-inner {
    position: relative;
    z-index: 1;
    width: 100%;
    padding: 26px 28px;
    display: flex;
    align-items: center;
    gap: 24px;
  }

  .sc-portrait {
    width: 132px;
    height: 132px;
    border-radius: 28px;
    overflow: hidden;
    flex-shrink: 0;
    background: rgba(255, 255, 255, 0.08);
    border: 2px solid rgba(255, 255, 255, 0.18);
    box-shadow: 0 18px 40px rgba(0, 0, 0, 0.55);
    display: grid;
    place-items: center;
  }

  .sc-portrait img {
    width: 100%;
    height: 100%;
    object-fit: cover;
    opacity: 0;
    transition: opacity 260ms ease;
  }

  .sc-portrait img.is-loaded {
    opacity: 1;
  }

  .sc-portrait-fallback {
    font-family: var(--font-headline);
    font-size: 46px;
    font-weight: 800;
    color: var(--accent);
  }

  .sc-identity {
    flex: 1;
    min-width: 0;
    display: flex;
    flex-direction: column;
    gap: 8px;
  }

  .sc-eyebrow-row {
    display: flex;
    align-items: center;
    flex-wrap: wrap;
    gap: 8px;
  }

  .sc-eyebrow-badge {
    display: inline-flex;
    align-items: center;
    gap: 5px;
    padding: 3px 10px;
    border-radius: 9999px;
    background: color-mix(in srgb, var(--accent) 22%, rgba(255, 255, 255, 0.08));
    color: var(--accent);
    font-size: 11px;
    font-weight: 700;
    letter-spacing: 0.04em;
    text-transform: uppercase;
  }

  .sc-stat-pill {
    padding: 3px 10px;
    border-radius: 9999px;
    background: rgba(255, 255, 255, 0.09);
    color: rgba(255, 255, 255, 0.8);
    font-size: 11.5px;
    font-weight: 600;
  }

  .sc-identity h1 {
    margin: 0;
    font-family: var(--font-headline);
    font-size: clamp(26px, 3.6vw, 44px);
    font-weight: 800;
    letter-spacing: -0.03em;
    line-height: 1.08;
    color: #ffffff;
  }

  .sc-hero-bio {
    margin: 0;
    font-size: 13px;
    line-height: 1.48;
    color: rgba(255, 255, 255, 0.68);
    max-width: 660px;
    display: -webkit-box;
    -webkit-line-clamp: 2;
    line-clamp: 2;
    -webkit-box-orient: vertical;
    overflow: hidden;
  }

  .sc-action-dock {
    display: flex;
    align-items: center;
    flex-wrap: wrap;
    gap: 8px;
    margin-top: 6px;
  }

  .sc-btn-primary {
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

  .sc-btn-primary:hover:not(:disabled) {
    filter: brightness(1.06);
  }

  .sc-btn-glass {
    display: inline-flex;
    align-items: center;
    gap: 6px;
    padding: 9px 16px;
    min-height: 38px;
    border-radius: 9999px;
    border: 1px solid rgba(255, 255, 255, 0.14);
    background: rgba(255, 255, 255, 0.09);
    backdrop-filter: blur(12px);
    color: #ffffff;
    font-size: 13px;
    font-weight: 600;
    cursor: pointer;
    transition: transform 150ms cubic-bezier(0.22, 1, 0.36, 1), background 150ms ease;
  }

  .sc-btn-glass:hover:not(:disabled) {
    background: rgba(255, 255, 255, 0.16);
  }

  .sc-btn-glass.is-subscribed {
    border-color: color-mix(in srgb, var(--accent) 60%, transparent);
    background: color-mix(in srgb, var(--accent) 20%, rgba(255, 255, 255, 0.06));
    color: var(--accent);
  }

  /* Signature Sela Studio Segmented Tab Dock */
  .sc-studio-tabs {
    display: inline-flex;
    align-items: center;
    gap: 4px;
    padding: 5px;
    border-radius: 16px;
    background: var(--surface-low);
    border: 1px solid var(--border);
    align-self: flex-start;
    max-width: 100%;
    overflow-x: auto;
    scrollbar-width: none;
  }

  .sc-studio-tabs::-webkit-scrollbar {
    display: none;
  }

  .sc-studio-tabs button {
    display: inline-flex;
    align-items: center;
    gap: 6px;
    padding: 8px 15px;
    min-height: 36px;
    border: 0;
    border-radius: 11px;
    background: transparent;
    color: var(--text-muted);
    font-size: 13px;
    font-weight: 600;
    white-space: nowrap;
    cursor: pointer;
    transition: background 180ms ease, color 180ms ease, transform 150ms ease;
  }

  .sc-studio-tabs button.is-active {
    background: var(--surface-2);
    color: var(--text);
    box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.08);
  }

  .sc-tab-badge {
    font-size: 10.5px;
    padding: 1px 6px;
    border-radius: 9999px;
    background: rgba(255, 255, 255, 0.09);
    color: var(--text-muted);
  }

  .sc-studio-tabs button.is-active .sc-tab-badge {
    background: color-mix(in srgb, var(--accent) 22%, transparent);
    color: var(--accent);
  }

  .sc-panel {
    display: flex;
    flex-direction: column;
    gap: 24px;
    animation: sc-panel-in 240ms cubic-bezier(0.22, 1, 0.36, 1) both;
  }

  @keyframes sc-panel-in {
    from {
      opacity: 0;
      transform: translateY(6px);
    }
    to {
      opacity: 1;
      transform: translateY(0);
    }
  }

  .sc-section {
    display: flex;
    flex-direction: column;
    gap: 12px;
  }

  .sc-section-head {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 12px;
  }

  .sc-section-head h3 {
    margin: 0;
    font-family: var(--font-headline);
    font-size: 18px;
    font-weight: 700;
    letter-spacing: -0.02em;
  }

  .sc-see-all {
    border: 0;
    background: transparent;
    color: var(--accent);
    font-size: 12.5px;
    font-weight: 600;
    cursor: pointer;
    padding: 4px 8px;
    min-height: 0;
  }

  /* Tracklist */
  .sc-track-list {
    list-style: none;
    margin: 0;
    padding: 0;
    display: flex;
    flex-direction: column;
    gap: 4px;
  }

  .sc-track-row {
    display: grid;
    grid-template-columns: 28px minmax(0, 1fr) auto;
    align-items: center;
    gap: 10px;
    padding: 6px 10px;
    border-radius: 12px;
    background: transparent;
    transition: background 150ms ease;
  }

  .sc-track-row:hover {
    background: var(--surface);
  }

  .sc-track-idx {
    font-family: "Red Hat Mono", monospace;
    font-size: 12px;
    color: var(--text-muted);
    text-align: center;
  }

  .sc-track-main {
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

  .sc-track-art {
    width: 44px;
    height: 44px;
    border-radius: 9px;
    overflow: hidden;
    flex-shrink: 0;
    background: var(--surface-2);
  }

  .sc-track-art img {
    width: 100%;
    height: 100%;
    object-fit: cover;
    transform: scale(1.36);
  }

  .sc-track-copy {
    min-width: 0;
    display: grid;
    gap: 2px;
  }

  .sc-track-copy strong {
    font-size: 14px;
    font-weight: 600;
    color: var(--text);
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
  }

  .sc-track-copy small {
    font-size: 12px;
    color: var(--text-muted);
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
  }

  /* Releases Grid */
  .sc-release-grid {
    display: grid;
    grid-template-columns: repeat(auto-fill, minmax(158px, 1fr));
    gap: 14px;
  }

  .sc-release-card {
    display: flex;
    flex-direction: column;
    gap: 8px;
    padding: 10px;
    border-radius: 15px;
    border: 1px solid var(--border);
    background: var(--surface-low);
    text-align: left;
    cursor: pointer;
    transition: transform 180ms cubic-bezier(0.22, 1, 0.36, 1), background 160ms ease;
  }

  .sc-release-card:hover {
    background: var(--surface);
    transform: translateY(-2px);
  }

  .sc-release-art {
    position: relative;
    width: 100%;
    aspect-ratio: 1 / 1;
    border-radius: 10px;
    overflow: hidden;
    background: var(--surface-2);
    display: grid;
    place-items: center;
  }

  .sc-release-art img {
    width: 100%;
    height: 100%;
    object-fit: cover;
  }

  .sc-release-kind {
    position: absolute;
    left: 7px;
    bottom: 7px;
    padding: 2px 7px;
    border-radius: 9999px;
    background: rgba(0, 0, 0, 0.72);
    backdrop-filter: blur(8px);
    color: #ffffff;
    font-size: 10px;
    font-weight: 700;
  }

  .sc-release-card strong {
    font-size: 13.5px;
    font-weight: 600;
    color: var(--text);
    display: -webkit-box;
    -webkit-line-clamp: 2;
    line-clamp: 2;
    -webkit-box-orient: vertical;
    overflow: hidden;
  }

  .sc-release-card small {
    font-size: 11.5px;
    color: var(--text-muted);
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
  }

  /* Related Artists Strip */
  .sc-related-strip {
    display: grid;
    grid-auto-flow: column;
    grid-auto-columns: 126px;
    gap: 12px;
    overflow-x: auto;
    padding-bottom: 6px;
    scrollbar-width: none;
  }

  .sc-related-strip::-webkit-scrollbar {
    display: none;
  }

  .sc-related-card {
    display: flex;
    flex-direction: column;
    align-items: center;
    gap: 8px;
    padding: 12px 8px;
    border-radius: 16px;
    border: 1px solid var(--border);
    background: var(--surface-low);
    text-align: center;
    cursor: pointer;
    transition: transform 160ms ease, background 160ms ease;
  }

  .sc-related-card:hover {
    background: var(--surface);
    transform: translateY(-2px);
  }

  .sc-related-avatar {
    width: 78px;
    height: 78px;
    border-radius: 50%;
    overflow: hidden;
    background: var(--surface-2);
    display: grid;
    place-items: center;
    font-size: 24px;
    font-weight: 800;
    color: var(--accent);
  }

  .sc-related-avatar img {
    width: 100%;
    height: 100%;
    object-fit: cover;
    opacity: 0;
    transition: opacity 220ms ease;
  }

  .sc-related-avatar img.is-loaded {
    opacity: 1;
  }

  .sc-related-card strong {
    font-size: 12.5px;
    color: var(--text);
    max-width: 100%;
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
  }

  .sc-related-card small {
    font-size: 11px;
    color: var(--text-muted);
    max-width: 100%;
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
  }

  /* Videos Grid */
  .sc-video-grid {
    display: grid;
    grid-template-columns: repeat(auto-fill, minmax(220px, 1fr));
    gap: 14px;
  }

  .sc-video-card {
    display: flex;
    flex-direction: column;
    gap: 8px;
    padding: 9px;
    border-radius: 14px;
    border: 1px solid var(--border);
    background: var(--surface-low);
    text-align: left;
    cursor: pointer;
  }

  .sc-video-thumb {
    position: relative;
    width: 100%;
    aspect-ratio: 16 / 9;
    border-radius: 9px;
    overflow: hidden;
    background: #000;
  }

  .sc-video-thumb img {
    width: 100%;
    height: 100%;
    object-fit: cover;
  }

  .sc-video-play {
    position: absolute;
    right: 8px;
    bottom: 8px;
    width: 30px;
    height: 30px;
    border-radius: 50%;
    background: rgba(0, 0, 0, 0.72);
    color: #fff;
    display: grid;
    place-items: center;
    font-size: 11px;
  }

  .sc-video-card strong {
    font-size: 13.5px;
    color: var(--text);
    display: -webkit-box;
    -webkit-line-clamp: 2;
    line-clamp: 2;
    -webkit-box-orient: vertical;
    overflow: hidden;
  }

  .sc-video-card small {
    font-size: 11.5px;
    color: var(--text-muted);
  }

  /* About Tab */
  .sc-about-grid {
    display: grid;
    grid-template-columns: minmax(0, 1.5fr) minmax(220px, 1fr);
    gap: 16px;
  }

  .sc-about-card {
    padding: 20px;
    border-radius: 18px;
    border: 1px solid var(--border);
    background: var(--surface-low);
  }

  .sc-about-card h3 {
    margin: 0 0 10px;
    font-size: 16px;
  }

  .sc-about-card p {
    margin: 0;
    font-size: 13.5px;
    line-height: 1.65;
    color: var(--text-muted);
    white-space: pre-line;
  }

  .sc-about-stats {
    display: flex;
    flex-direction: column;
    gap: 10px;
  }

  .sc-stat-box {
    padding: 15px 18px;
    border-radius: 16px;
    border: 1px solid var(--border);
    background: var(--surface-low);
    display: grid;
    gap: 3px;
  }

  .sc-stat-box small {
    font-size: 11.5px;
    color: var(--text-muted);
  }

  .sc-stat-box strong {
    font-size: 16px;
    color: var(--text);
  }

  /* Embedded Album Sheet */
  .sc-album-sheet {
    display: flex;
    flex-direction: column;
    gap: 18px;
  }

  .sc-album-hero {
    display: flex;
    align-items: center;
    gap: 20px;
    padding: 20px;
    border-radius: 20px;
    border: 1px solid var(--border);
    background: var(--surface-low);
  }

  .sc-album-cover {
    width: 140px;
    height: 140px;
    border-radius: 14px;
    overflow: hidden;
    flex-shrink: 0;
    background: var(--surface-2);
    display: grid;
    place-items: center;
    font-size: 38px;
  }

  .sc-album-cover img {
    width: 100%;
    height: 100%;
    object-fit: cover;
  }

  .sc-album-info {
    display: flex;
    flex-direction: column;
    gap: 6px;
    min-width: 0;
  }

  .sc-eyebrow {
    font-size: 12px;
    font-weight: 700;
    color: var(--accent);
    text-transform: uppercase;
    letter-spacing: 0.04em;
  }

  .sc-album-info h2 {
    margin: 0;
    font-family: var(--font-headline);
    font-size: clamp(20px, 2.8vw, 30px);
  }

  .sc-album-sub {
    margin: 0;
    font-size: 13px;
    color: var(--text-muted);
  }

  .is-shimmer {
    background: linear-gradient(
      110deg,
      rgba(255, 255, 255, 0.06) 20%,
      rgba(255, 255, 255, 0.16) 50%,
      rgba(255, 255, 255, 0.06) 80%
    );
    background-size: 220% 100%;
    animation: sc-shimmer 1.15s linear infinite;
  }

  .sc-skeleton-wrap {
    display: grid;
    gap: 8px;
  }

  .sc-skel-row {
    height: 54px;
    border-radius: 12px;
    background: rgba(255, 255, 255, 0.05);
    animation: sc-shimmer 1.2s linear infinite;
  }

  @keyframes sc-shimmer {
    from {
      background-position: 120% 0;
    }
    to {
      background-position: -120% 0;
    }
  }

  .sc-status {
    color: var(--text-muted);
    font-size: 13.5px;
    padding: 18px 4px;
  }

  .sc-error {
    color: #fca5a5;
    font-size: 13px;
  }

  @media (max-width: 720px) {
    .sc-hero-inner {
      flex-direction: column;
      align-items: flex-start;
      padding: 20px 18px;
      gap: 14px;
    }

    .sc-portrait {
      width: 96px;
      height: 96px;
      border-radius: 22px;
    }

    .sc-album-hero {
      flex-direction: column;
      align-items: flex-start;
    }

    .sc-album-cover {
      width: 120px;
      height: 120px;
    }

    .sc-about-grid {
      grid-template-columns: 1fr;
    }

    .sc-release-grid {
      grid-template-columns: repeat(2, minmax(0, 1fr));
      gap: 10px;
    }
  }
</style>
