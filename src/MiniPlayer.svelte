<script lang="ts">
  import { onMount } from "svelte";
  import { invoke } from "@tauri-apps/api/core";
  import {
    changePlayback,
    playback,
    playTrack,
    type Entry,
    type PlaybackState,
  } from "./playback.svelte";
  import { lyricStore } from "./lyricState.svelte";
  import Icon from "./Icon.svelte";
  import SelaIcon from "./SelaIcon.svelte";
  import {
    ensureFeedbackLoaded,
    feedbackStore,
    submitTrackFeedback,
  } from "./genreDiscovery.svelte";
  import { toggleMuteVolume } from "./shortcuts";
  import { createVolumeWriter } from "./volume";
  import type { RepeatMode } from "./advance";
  import { errorText, t } from "./i18n.svelte";

  let { onExit }: { onExit: () => void } = $props();

  let width = $state(window.innerWidth);
  let entries = $state<Entry[]>([]);
  let error = $state("");
  let skipping = $state(false);
  let shuffledPulse = $state(false);
  let volHover = $state(false);
  let volDragging = $state(false);
  let volume = $state(playback.state?.volume ?? 100);
  let seekDrag = $state<number | null>(null);
  let lyricsScrollEl = $state<HTMLDivElement | null>(null);

  const compact = $derived(width < 440);
  const volOpen = $derived(volHover || volDragging);

  const volumeWriter = createVolumeWriter(
    (value) => invoke("set_volume", { volume: value }),
    (e) => {
      error = errorText(e);
    },
  );

  function loadQueue() {
    void invoke<Entry[]>("queue_entries")
      .then((rows) => {
        entries = rows;
      })
      .catch(() => {});
  }

  onMount(() => {
    ensureFeedbackLoaded();
    loadQueue();

    let alive = true;
    let lastTrackId = playback.current?.track.id ?? null;

    const syncState = () => {
      const volRev = volumeWriter.revision;
      const volBusy = volumeWriter.busy;
      void invoke<PlaybackState>("playback_state")
        .then((next) => {
          if (!alive) return;
          playback.state = next;
          if (!volDragging && !volBusy && !volumeWriter.busy && volumeWriter.revision === volRev) {
            volume = next.volume;
          }
          if (!playback.requesting) {
            const nextTrackId = next.track?.id ?? null;
            const changedEntry =
              (playback.current?.entry_id ?? null) !== (next.entryId ?? null);
            const changedTrack = lastTrackId !== nextTrackId;
            const changedLoading = playback.loading !== !!next.loading;
            lastTrackId = nextTrackId;
            if (changedEntry || changedTrack) {
              playback.current =
                next.track && next.entryId != null
                  ? { entry_id: next.entryId, track: next.track }
                  : null;
            }
            if (changedLoading) {
              playback.loading = !!next.loading;
            }
            if (changedEntry || changedTrack || changedLoading) {
              window.dispatchEvent(new Event("playback-changed"));
            }
            if (changedEntry) {
              loadQueue();
              window.dispatchEvent(new Event("queue-changed"));
              window.dispatchEvent(new Event("history-changed"));
            }
          }
          window.dispatchEvent(new Event("playback-state"));
        })
        .catch(() => {});
    };

    syncState();
    const poll = setInterval(syncState, 500);
    const onQueueChanged = () => loadQueue();
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === "Escape") {
        e.preventDefault();
        onExit();
      }
    };
    window.addEventListener("queue-changed", onQueueChanged);
    window.addEventListener("keydown", onKeyDown);

    return () => {
      alive = false;
      clearInterval(poll);
      window.removeEventListener("queue-changed", onQueueChanged);
      window.removeEventListener("keydown", onKeyDown);
    };
  });

  const st = $derived(
    playback.state ?? {
      position: null,
      duration: null,
      volume: 100,
      paused: true,
      ended: false,
      repeat: "off" as RepeatMode,
      autoplay: true,
    },
  );
  const current = $derived(
    playback.selected ?? playback.current?.track ?? st.track ?? null,
  );
  const isLocal = $derived(
    Boolean(
      current &&
        (current.id.startsWith("local:") || current.id.startsWith("content:")),
    ),
  );
  const artwork = $derived(
    current && !isLocal
      ? `https://i.ytimg.com/vi/${current.id}/hqdefault.jpg`
      : "",
  );
  const pos = $derived(seekDrag ?? st.position ?? 0);
  const dur = $derived(st.duration ?? 0);
  const progress = $derived(dur > 0 ? Math.min(1, Math.max(0, pos / dur)) : 0);
  const seekPercent = $derived(progress * 100);
  const repeatMode = $derived<RepeatMode>(st.repeat ?? "off");
  const isLiked = $derived(
    Boolean(current && !isLocal && feedbackStore.map[current.id] === 1),
  );
  const isDisliked = $derived(
    Boolean(current && !isLocal && feedbackStore.map[current.id] === -1),
  );

  const lyricLines = $derived(
    current && lyricStore.trackId === current.id ? lyricStore.lines : [],
  );
  const plainLyricLines = $derived(
    current && lyricStore.trackId === current.id && lyricLines.length === 0
      ? (lyricStore.result?.plainLyrics ?? "")
          .split(/\r?\n/)
          .map((l) => l.trim())
          .filter(Boolean)
      : [],
  );
  const activeLyricIndex = $derived.by(() => {
    if (!lyricLines.length) return -1;
    let idx = -1;
    for (let i = 0; i < lyricLines.length; i++) {
      if (lyricLines[i].time <= pos) idx = i;
      else break;
    }
    return idx;
  });

  $effect(() => {
    const idx = activeLyricIndex;
    const box = lyricsScrollEl;
    if (idx < 0 || !box) return;
    const activeEl = box.querySelector<HTMLElement>('[aria-current="true"]');
    if (!activeEl) return;
    const top =
      activeEl.getBoundingClientRect().top -
      box.getBoundingClientRect().top +
      box.scrollTop -
      box.clientHeight / 2 +
      activeEl.clientHeight / 2;
    box.scrollTo({
      top: Math.max(0, top),
      behavior: "smooth",
    });
  });

  function setCompact(on: boolean) {
    void invoke("set_mini_compact", { compact: on }).catch(() => {});
  }

  async function togglePlay() {
    try {
      error = "";
      if ((st.position === null || st.ended || st.error) && playback.current) {
        await playTrack(playback.current.track, playback.current.entry_id);
      } else {
        await invoke("set_paused", { paused: !st.paused });
      }
    } catch (e) {
      error = errorText(e);
    }
  }

  async function skip(direction: number) {
    skipping = true;
    error = "";
    try {
      await changePlayback(direction < 0 ? "playback_previous" : "playback_next");
    } catch (e) {
      error = errorText(e);
    } finally {
      skipping = false;
    }
  }

  async function cycleRepeat() {
    const modes: RepeatMode[] = ["off", "once", "song", "queue"];
    const next = modes[(modes.indexOf(repeatMode) + 1) % modes.length];
    try {
      await invoke("set_playback_options", {
        repeat: next,
        autoplay: st.autoplay ?? true,
      });
    } catch (e) {
      error = errorText(e);
    }
  }

  async function shuffleQueue() {
    try {
      await invoke("shuffle_queue");
      loadQueue();
      window.dispatchEvent(new Event("queue-changed"));
      shuffledPulse = true;
      setTimeout(() => (shuffledPulse = false), 1100);
    } catch (e) {
      error = errorText(e);
    }
  }

  function feedback(signal: -1 | 1) {
    if (!current || isLocal) return;
    const nextSignal = feedbackStore.map[current.id] === signal ? 0 : signal;
    void submitTrackFeedback(current, nextSignal).catch((e) => {
      error = errorText(e);
    });
  }
</script>

<svelte:window
  bind:innerWidth={width}
  onpointerup={() => (volDragging = false)}
/>

<main
  class={`mini-card ${compact ? "is-compact" : "is-full"}`}
  aria-label={t("Mini Player")}
  data-tauri-drag-region
>
  {#if compact}
    <!-- COMPACT MODE (336x92): Dissolved cover art left + crisp Sela transport -->
    {#if artwork}
      <div class="mini-compact-art-wrap" aria-hidden="true">
        <img
          src={artwork}
          alt=""
          class="mini-compact-art"
          draggable="false"
        />
      </div>
    {:else}
      <div class="mini-compact-art-wrap mini-art-fallback" aria-hidden="true">
        <SelaIcon size={36} />
      </div>
    {/if}

    <button
      type="button"
      class="mini-back-corner"
      onclick={onExit}
      aria-label={t("Kembali ke jendela penuh")}
      title={t("Kembali ke jendela penuh")}
    >
      <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.1" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
        <path d="M15 3h6v6M9 21H3v-6M21 3l-7 7M3 21l7-7" />
      </svg>
    </button>

    <button
      type="button"
      class="mini-resize-corner"
      onclick={() => setCompact(false)}
      aria-label={t("Perluas Mini Player")}
      title={t("Perluas Mini Player")}
    >
      <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.1" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
        <path d="M4 14h6v6M20 10h-6V4M14 10l7-7M3 21l7-7" />
      </svg>
    </button>

    <div class="mini-compact-body" data-tauri-drag-region>
      <strong class="mini-title" title={current?.title} data-tauri-drag-region>
        {current?.title ?? t("Temukan lagu berikutnya")}
      </strong>
      <span class="mini-artist" data-tauri-drag-region>
        {current?.channel ?? "Sela · By PGM Community"}
      </span>
      <div class="mini-compact-controls">
        <button
          type="button"
          class="mini-btn"
          aria-label={t("Lagu sebelumnya")}
          disabled={!current || skipping}
          onclick={() => void skip(-1)}
        >
          <Icon name="previous" />
        </button>
        <button
          type="button"
          class="mini-play-btn is-compact-play"
          aria-label={st.paused || st.position === null ? t("Putar") : t("Jeda")}
          disabled={playback.loading || (!current && st.position === null)}
          onclick={() => void togglePlay()}
        >
          <Icon name={st.paused || st.position === null ? "play" : "pause"} />
        </button>
        <button
          type="button"
          class="mini-btn"
          aria-label={t("Lagu berikutnya")}
          disabled={!current || skipping}
          onclick={() => void skip(1)}
        >
          <Icon name="next" />
        </button>
        {#if current && !isLocal}
          <button
            type="button"
            class={`mini-btn mini-compact-like ${isLiked ? "is-accent" : ""}`}
            aria-pressed={isLiked}
            aria-label={isLiked ? t("Hapus suka") : t("Sukai lagu ini")}
            onclick={() => feedback(1)}
          >
            <svg width="14" height="14" viewBox="0 0 24 24" fill={isLiked ? "currentColor" : "none"} stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
              <path d="M19 14c1.49-1.46 3-3.21 3-5.5A5.5 5.5 0 0 0 16.5 3c-1.76 0-3 .5-4.5 2-1.5-1.5-2.74-2-4.5-2A5.5 5.5 0 0 0 2 8.5c0 2.3 1.5 4.05 3 5.5l7 7Z" />
            </svg>
          </button>
        {/if}
      </div>
    </div>

    <div
      class="mini-bottom-progress"
      style={`transform: scaleX(${progress})`}
      aria-hidden="true"
    ></div>
  {:else}
    <!-- FULL MINI MODE (560x184): Dissolved Cover Art Left + Synced Lyrics Right -->
    {#if artwork}
      <div class="mini-full-art-wrap" aria-hidden="true">
        <img
          src={artwork}
          alt=""
          class="mini-full-art"
          draggable="false"
        />
      </div>
    {/if}
    <div class="mini-full-scrim" aria-hidden="true"></div>

    <!-- Left Panel over Artwork -->
    <section class="mini-left-pane" data-tauri-drag-region>
      <div class="mini-left-top" data-tauri-drag-region>
        <button
          type="button"
          class="mini-art-btn mini-back-pill"
          onclick={onExit}
          aria-label={t("Kembali ke jendela penuh")}
          title={t("Kembali ke jendela penuh")}
        >
          <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.1" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
            <path d="M15 3h6v6M9 21H3v-6M21 3l-7 7M3 21l7-7" />
          </svg>
        </button>

        <div class="mini-left-tools">
          <div
            class="mini-vol-wrap"
            role="group"
            aria-label={t("Volume")}
            onpointerenter={() => (volHover = true)}
            onpointerleave={() => (volHover = false)}
          >
            <input
              type="range"
              class={`mini-vol-slider ${volOpen ? "is-open" : ""}`}
              min="0"
              max="100"
              value={volume}
              style={`--range-progress: ${volume}%`}
              aria-label={t("Volume")}
              onpointerdown={() => (volDragging = true)}
              oninput={(e) => {
                const v = Number(e.currentTarget.value);
                volume = v;
                volumeWriter.set(v);
              }}
            />
            <button
              type="button"
              class="mini-art-btn"
              aria-label={volume === 0 ? t("Aktifkan suara") : t("Bisukan suara")}
              title={volume === 0 ? t("Aktifkan suara") : t("Bisukan suara")}
              onclick={() => {
                void toggleMuteVolume()
                  .then((next) => (volume = next))
                  .catch(() => {});
              }}
            >
              {#if volume === 0}
                <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                  <path d="M11 5 6 9H2v6h4l5 4V5Z" />
                  <path d="m22 9-6 6M16 9l6 6" />
                </svg>
              {:else}
                <Icon name="volume" />
              {/if}
            </button>
          </div>

          <button
            type="button"
            class="mini-art-btn"
            onclick={() => setCompact(true)}
            aria-label={t("Mode ringkas")}
            title={t("Mode ringkas")}
          >
            <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
              <path d="M5 12h14" />
            </svg>
          </button>

          {#if current && !isLocal}
            <button
              type="button"
              class={`mini-art-btn ${isLiked ? "is-accent" : ""}`}
              aria-pressed={isLiked}
              aria-label={isLiked ? t("Hapus suka") : t("Sukai lagu ini")}
              title={isLiked ? t("Hapus suka") : t("Sukai lagu ini")}
              onclick={() => feedback(1)}
            >
              <svg width="14" height="14" viewBox="0 0 24 24" fill={isLiked ? "currentColor" : "none"} stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                <path d="M19 14c1.49-1.46 3-3.21 3-5.5A5.5 5.5 0 0 0 16.5 3c-1.76 0-3 .5-4.5 2-1.5-1.5-2.74-2-4.5-2A5.5 5.5 0 0 0 2 8.5c0 2.3 1.5 4.05 3 5.5l7 7Z" />
              </svg>
            </button>
            <button
              type="button"
              class={`mini-art-btn ${isDisliked ? "is-accent" : ""}`}
              aria-pressed={isDisliked}
              aria-label={t("Kurangi lagu seperti ini")}
              title={t("Kurangi lagu seperti ini")}
              onclick={() => feedback(-1)}
            >
              <svg width="13" height="13" viewBox="0 0 24 24" fill={isDisliked ? "currentColor" : "none"} stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                <path d="M17 14V2M9 18.12 10 14H4.17a2 2 0 0 1-1.92-2.56l2.33-8A2 2 0 0 1 6.5 2H20a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2h-2.76a2 2 0 0 0-1.79 1.11L12 22a3.13 3.13 0 0 1-3-3.88Z" />
              </svg>
            </button>
          {/if}
        </div>
      </div>

      <div class="mini-left-meta" data-tauri-drag-region>
        <strong class="mini-title is-on-art" title={current?.title} data-tauri-drag-region>
          {current?.title ?? t("Temukan lagu berikutnya")}
        </strong>
        <span class="mini-artist is-on-art" data-tauri-drag-region>
          {error || current?.channel || "Sela · By PGM Community"}
        </span>
      </div>

      <div class="mini-left-seek">
        <button
          type="button"
          class="mini-art-btn"
          aria-label={t("Lagu sebelumnya")}
          disabled={!current || skipping}
          onclick={() => void skip(-1)}
        >
          <Icon name="previous" />
        </button>
        <input
          class="mini-seek-slider"
          aria-label={t("Posisi lagu")}
          type="range"
          min="0"
          max={dur}
          step="1"
          value={pos}
          style={`--range-progress: ${seekPercent}%`}
          disabled={!dur || playback.loading}
          oninput={(e) => {
            seekDrag = Number(e.currentTarget.value);
          }}
          onchange={(e) => {
            const target = Number(e.currentTarget.value);
            seekDrag = null;
            void invoke("seek", { seconds: target }).catch((err) => {
              error = errorText(err);
            });
          }}
        />
        <button
          type="button"
          class="mini-art-btn"
          aria-label={t("Lagu berikutnya")}
          disabled={!current || skipping}
          onclick={() => void skip(1)}
        >
          <Icon name="next" />
        </button>
      </div>
    </section>

    <!-- Right Panel: Live Synced Lyrics + Transport -->
    <aside class="mini-right-pane" data-tauri-drag-region>
      <div class="mini-lyrics-scroll" bind:this={lyricsScrollEl}>
        {#if lyricLines.length > 0}
          {#each lyricLines as line, idx (idx)}
            <button
              type="button"
              class={`mini-lyric-btn ${idx === activeLyricIndex ? "is-current" : idx < activeLyricIndex ? "is-past" : "is-upcoming"}`}
              aria-current={idx === activeLyricIndex ? "true" : undefined}
              onclick={() =>
                void invoke("seek", { seconds: Math.max(0, line.time) }).catch(() => {})}
            >
              {line.text || "♪"}
            </button>
          {/each}
        {:else if plainLyricLines.length > 0}
          {#each plainLyricLines as line, idx (idx)}
            <p class="mini-lyric-plain">{line}</p>
          {/each}
        {:else}
          <p class="mini-empty-note">
            {lyricStore.status === "loading"
              ? t("Mencari lirik…")
              : lyricStore.result?.instrumental
                ? t("Instrumental")
                : t("Lirik tidak tersedia")}
          </p>
        {/if}
      </div>

      <div class="mini-right-transport">
        <button
          type="button"
          class={`mini-btn ${shuffledPulse ? "is-accent" : ""}`}
          aria-label={t("Acak antrean")}
          title={t("Acak antrean")}
          disabled={entries.length < 2}
          onclick={() => void shuffleQueue()}
        >
          <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
            <path d="M16 3h5v5M4 20 21 3M21 16v5h-5M15 15l6 6M4 4l5 5" />
          </svg>
        </button>

        <button
          type="button"
          class="mini-play-btn"
          aria-label={st.paused || st.position === null ? t("Putar") : t("Jeda")}
          disabled={playback.loading || (!current && st.position === null)}
          onclick={() => void togglePlay()}
        >
          <Icon name={st.paused || st.position === null ? "play" : "pause"} />
        </button>

        <button
          type="button"
          class={`mini-btn mini-repeat-btn ${repeatMode !== "off" ? "is-accent" : ""}`}
          aria-label={t("Ulang")}
          title={t("Ulang")}
          aria-pressed={repeatMode !== "off"}
          onclick={() => void cycleRepeat()}
        >
          <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true">
            <path d="M4 10V8a3 3 0 0 1 3-3h13m-4-3 4 3-4 3M20 14v2a3 3 0 0 1-3 3H4m4-3-4 3 4 3" />
          </svg>
          {#if repeatMode !== "off"}
            <span class="mini-repeat-dot">
              {repeatMode === "once" ? "1" : repeatMode === "song" ? "∞" : "≡"}
            </span>
          {/if}
        </button>
      </div>
    </aside>
  {/if}
</main>
