<script lang="ts">
  import { onMount } from "svelte";
  import { invoke } from "@tauri-apps/api/core";
  import { errorText, t } from "./i18n.svelte";
  import { playTrack, type Entry, type Track } from "./playback.svelte";
  import { openChannel } from "./channelNav";

  type SmartMix = {
    id: string;
    title: string;
    subtitle: string;
    accent: string;
    coverVideoId?: string | null;
    tracks: Track[];
  };

  let mixes = $state<SmartMix[]>([]);
  let selectedId = $state<string | null>(null);
  let loading = $state(true);
  let error = $state("");

  async function load() {
    try {
      error = "";
      mixes = await invoke<SmartMix[]>("smart_mixes");
    } catch (e) {
      error = errorText(e);
    } finally {
      loading = false;
    }
  }

  onMount(() => {
    void load();
    const onRefresh = () => void load();
    window.addEventListener("history-changed", onRefresh);
    window.addEventListener("feedback-changed", onRefresh);
    return () => {
      window.removeEventListener("history-changed", onRefresh);
      window.removeEventListener("feedback-changed", onRefresh);
    };
  });

  async function startMix(mix: SmartMix, shuffle: boolean) {
    try {
      const entries = await invoke<Entry[]>("play_tracks_now", {
        tracks: mix.tracks,
        shuffle,
      });
      window.dispatchEvent(new Event("queue-changed"));
      if (entries[0]) await playTrack(entries[0].track, entries[0].entry_id);
    } catch (e) {
      error = errorText(e);
    }
  }

  const activeMix = $derived(mixes.find((m) => m.id === selectedId) ?? null);
</script>

{#if activeMix}
  <section class="special-collection" aria-label={activeMix.title}>
    <button
      type="button"
      class="playlist-back-btn"
      onclick={() => (selectedId = null)}
    >
      ‹ {t("Kembali ke Mix Pintar")}
    </button>
    <div class="special-hero">
      <div class="smart-mix-hero-cover">
        {#if activeMix.coverVideoId}
          <img
            src={`https://i.ytimg.com/vi/${activeMix.coverVideoId}/hqdefault.jpg`}
            alt=""
          />
        {:else}
          <span>♪</span>
        {/if}
      </div>
      <div class="special-hero-copy">
        <span class="special-hero-eyebrow">{t("Mix Pintar Otomatis")}</span>
        <h2>{t(activeMix.title)}</h2>
        <p>{activeMix.subtitle}</p>
        <div class="special-hero-actions">
          <button
            type="button"
            class="primary-button"
            onclick={() => void startMix(activeMix, false)}
          >
            {t("Putar semua")}
          </button>
          <button
            type="button"
            class="secondary-action-btn"
            disabled={activeMix.tracks.length < 2}
            onclick={() => void startMix(activeMix, true)}
          >
            {t("Acak & putar")}
          </button>
        </div>
      </div>
    </div>
    {#if error}
      <p role="alert">{error}</p>
    {/if}
    <ul class="collection-track-list">
      {#each activeMix.tracks as track, idx (track.id)}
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
              <strong>{track.title}</strong>
              <small>{track.channel ?? "YouTube"}</small>
            </span>
          </button>
          {#if track.channel}
            <button
              type="button"
              class="channel-inline-link"
              onclick={() => openChannel(track.channel, track.id)}
            >
              {t("Channel")}
            </button>
          {/if}
          <span></span>
        </li>
      {/each}
    </ul>
  </section>
{:else}
  <section class="special-collection" aria-label={t("Mix Pintar")}>
    <div class="special-hero special-hero-mix">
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
            d="M12 3l1.8 4.2L18 9l-4.2 1.8L12 15l-1.8-4.2L6 9l4.2-1.8L12 3Z"
          />
          <path
            d="M5 17l.9 2.1L8 20l-2.1.9L5 23l-.9-2.1L2 20l2.1-.9L5 17Z"
          />
          <path
            d="M19 14l.9 2.1L22 17l-2.1.9L19 20l-.9-2.1L16 17l2.1-.9L19 14Z"
          />
        </svg>
      </div>
      <div class="special-hero-copy">
        <span class="special-hero-eyebrow">{t("Diracik otomatis dari riwayatmu")}</span>
        <h2>{t("Mix Pintar")}</h2>
        <p>
          {t(
            "Koleksi pintar yang diperbarui otomatis sesuai lagu yang paling sering kamu putar dan suasana hatimu.",
          )}
        </p>
      </div>
    </div>

    {#if error}
      <p role="alert">{error}</p>
    {/if}

    {#if loading}
      <p class="empty-state">{t("Meracik Mix Pintar…")}</p>
    {:else if mixes.length === 0}
      <div class="empty-state">
        <p>
          {t(
            "Putar beberapa lagu dulu supaya Sela bisa meracik Top 25 dan Mix suasana hatimu secara otomatis.",
          )}
        </p>
      </div>
    {:else}
      <div class="smart-mix-grid">
        {#each mixes as mix (mix.id)}
          <article class="smart-mix-card">
            <button
              type="button"
              class="smart-mix-open"
              onclick={() => (selectedId = mix.id)}
            >
              <span
                class="smart-mix-art"
                style={`border-color: ${mix.accent}`}
              >
                {#if mix.coverVideoId}
                  <img
                    src={`https://i.ytimg.com/vi/${mix.coverVideoId}/hqdefault.jpg`}
                    alt=""
                    loading="lazy"
                  />
                {:else}
                  <span>♪</span>
                {/if}
              </span>
              <span class="smart-mix-copy">
                <strong>{t(mix.title)}</strong>
                <small>{mix.subtitle}</small>
              </span>
            </button>
            <button
              type="button"
              class="primary-button smart-mix-play"
              onclick={() => void startMix(mix, false)}
            >
              {t("Putar")}
            </button>
          </article>
        {/each}
      </div>
    {/if}
  </section>
{/if}
