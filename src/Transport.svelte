<script lang="ts">
  import { onMount } from "svelte";
  import { invoke } from "@tauri-apps/api/core";
  import { getCurrentWindow } from "@tauri-apps/api/window";
  import { t, errorText } from "./i18n.svelte";
  import {
    playback,
    platform,
    playTrack,
    changePlayback,
    type Entry,
    type PlaybackState,
  } from "./playback.svelte";
  import { trackArtworkUrl } from "./artwork";
  import Icon from "./Icon.svelte";
  import SelaIcon from "./SelaIcon.svelte";
  import Discord from "./Discord.svelte";
  import AccountMenu from "./AccountMenu.svelte";
  import {
    ensureFeedbackLoaded,
    feedbackStore,
    submitTrackFeedback,
  } from "./genreDiscovery.svelte";
  import { formatSleepCountdown, sleepTimer } from "./sleepTimer.svelte";
  import { togetherStore } from "./togetherStore.svelte";
  import { getSavedSession, resumeSavedSession } from "./lastSession";
  import { toggleMuteVolume } from "./shortcuts";
  import { showToast } from "./toast.svelte";
  import type { RepeatMode } from "./advance";
  import { createVolumeWriter, type VolumeWriter } from "./volume";

  let {
    queueOpen = false,
    onOpenSettings,
    onOpenEqualizer,
    onOpenKaraoke,
    onOpenSleepTimer,
    onOpenTogether,
    onToggleMiniPlayer,
  }: {
    queueOpen?: boolean;
    onOpenSettings?: () => void;
    onOpenEqualizer?: () => void;
    onOpenKaraoke?: () => void;
    onOpenSleepTimer?: () => void;
    onOpenTogether?: () => void;
    onToggleMiniPlayer?: () => void;
  } = $props();

  function clock(seconds: number | null) {
    if (seconds === null) return "0:00";
    return `${Math.floor(seconds / 60)}:${Math.floor(seconds % 60)
      .toString()
      .padStart(2, "0")}`;
  }

  let pbState = $state<PlaybackState>({
    position: null,
    duration: null,
    volume: 100,
    paused: true,
    ended: false,
  });
  let entries = $state<Entry[]>([]);
  let error = $state("");
  let repeat = $state<RepeatMode>("off");
  let autoplay = $state(true);
  let nativeReady = $state(false);
  let volume = $state(100);
  let skipping = $state(false);
  let shuffledPulse = $state(false);
  let desktop = $state(false);
  let maximized = $state(false);
  let changingOptions = $state(false);

  let dragging = false;
  let optionRevision = 0;
  let optionPending = false;
  const volumeWriter: VolumeWriter = createVolumeWriter(
    (value) => invoke("set_volume", { volume: value }),
    (e) => {
      error = errorText(e);
    },
  );

  onMount(() => {
    ensureFeedbackLoaded();
    let active = true;
    let unlistenResize: (() => void) | null = null;

    void platform
      .then(async (value) => {
        if (!active) return;
        const isDesk = value !== "android";
        desktop = isDesk;
        if (isDesk) {
          const win = getCurrentWindow();
          const syncMax = async () => {
            try {
              const isMax = await win.isMaximized();
              if (active) maximized = isMax;
            } catch {
              // ignore
            }
          };
          await syncMax();
          try {
            unlistenResize = await win.onResized(() => {
              void syncMax();
            });
          } catch {
            // ignore
          }
        }
      })
      .catch(() => {});

    let pending = false;
    let queueRevision = 0;
    let historyRevision: number | undefined;
    let lastTrackId: string | null = null;
    let pollTimer: ReturnType<typeof setTimeout> | null = null;
    let nextDelay = 500;

    const schedulePoll = (delay: number) => {
      if (!active || document.hidden) return;
      if (pollTimer !== null) clearTimeout(pollTimer);
      pollTimer = setTimeout(() => {
        pollTimer = null;
        void poll();
      }, delay);
    };

    const changed = () => {
      const request = ++queueRevision;
      void invoke<Entry[]>("queue_entries")
        .then((rows) => {
          if (active && request === queueRevision) entries = rows;
        })
        .catch((e) => {
          if (active && request === queueRevision) error = errorText(e);
        });
      schedulePoll(80);
    };

    const poll = async () => {
      if (pending || !active || document.hidden) return;
      pending = true;
      const revision = volumeWriter.revision;
      const volumeBusy = volumeWriter.busy;
      const requesting = playback.requesting;
      const selectionRevision = playback.revision;
      const optionsVersion = optionRevision;
      const optionsBusy = optionPending;
      try {
        const next = await invoke<PlaybackState>("playback_state");
        nextDelay = !next.paused || next.loading ? 500 : 1500;
        if (
          !active ||
          requesting ||
          playback.requesting ||
          selectionRevision !== playback.revision
        ) {
          return;
        }
        pbState = next;
        playback.state = next;
        if (
          next.historyRevision !== undefined &&
          next.historyRevision !== historyRevision
        ) {
          historyRevision = next.historyRevision;
          window.dispatchEvent(new Event("history-changed"));
        }
        if (
          !dragging &&
          !volumeBusy &&
          !volumeWriter.busy &&
          volumeWriter.revision === revision
        ) {
          volume = next.volume;
        }
        if (!optionsBusy && !optionPending && optionsVersion === optionRevision) {
          if (next.repeat) repeat = next.repeat;
          if (next.autoplay !== undefined) autoplay = next.autoplay;
        }
        nativeReady = true;
        if (
          !requesting &&
          !playback.requesting &&
          selectionRevision === playback.revision
        ) {
          const nextTrackId = next.track?.id ?? null;
          const changedEntry =
            (playback.current?.entry_id ?? null) !== (next.entryId ?? null);
          const changedTrack = lastTrackId !== nextTrackId;
          const changedLoading = playback.loading !== !!next.loading;
          const changedMode = !!next.mode && playback.mode !== next.mode;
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
          if (changedMode && next.mode) {
            playback.mode = next.mode;
          }
          if (changedEntry || changedTrack || changedLoading || changedMode) {
            window.dispatchEvent(new Event("playback-changed"));
          }
          if (changedEntry) {
            if (next.historyRevision === undefined) {
              window.dispatchEvent(new Event("history-changed"));
            }
            window.dispatchEvent(new Event("queue-changed"));
          }
        }
        window.dispatchEvent(new Event("playback-state"));
      } catch (e) {
        if (active && selectionRevision === playback.revision) {
          error = errorText(e);
        }
      } finally {
        pending = false;
        schedulePoll(nextDelay);
      }
    };

    const onVisibility = () => {
      if (document.hidden) {
        if (pollTimer !== null) {
          clearTimeout(pollTimer);
          pollTimer = null;
        }
      } else {
        void poll();
      }
    };

    changed();
    window.addEventListener("playback-changed", changed);
    window.addEventListener("queue-changed", changed);
    document.addEventListener("visibilitychange", onVisibility);
    void poll();

    return () => {
      active = false;
      unlistenResize?.();
      if (pollTimer !== null) clearTimeout(pollTimer);
      document.removeEventListener("visibilitychange", onVisibility);
      window.removeEventListener("playback-changed", changed);
      window.removeEventListener("queue-changed", changed);
    };
  });

  async function options(nextRepeat: RepeatMode, nextAutoplay: boolean) {
    if (optionPending) return;
    optionPending = true;
    changingOptions = true;
    const request = ++optionRevision;
    try {
      await invoke("set_playback_options", {
        repeat: nextRepeat,
        autoplay: nextAutoplay,
      });
      if (request !== optionRevision) return;
      repeat = nextRepeat;
      autoplay = nextAutoplay;
    } catch (e) {
      if (request === optionRevision) error = errorText(e);
    } finally {
      if (request === optionRevision) {
        optionPending = false;
        changingOptions = false;
      }
    }
  }

  async function skip(direction: number) {
    skipping = true;
    error = "";
    try {
      await changePlayback(
        direction < 0 ? "playback_previous" : "playback_next",
      );
    } catch (e) {
      error = errorText(e);
    } finally {
      skipping = false;
    }
  }

  const index = $derived(
    entries.findIndex((e) => e.entry_id === playback.current?.entry_id),
  );
  const savedSession = $derived(
    !playback.selected && !playback.current && !pbState.track
      ? getSavedSession()
      : null,
  );
  const current = $derived(
    playback.selected ?? playback.current?.track ?? pbState.track ?? savedSession?.track,
  );
  const isLocalTrack = $derived(
    Boolean(
      current &&
        (current.id.startsWith("local:") || current.id.startsWith("content:")),
    ),
  );
  const isResumeCandidate = $derived(
    Boolean(savedSession && !pbState.track && !playback.current),
  );
  const repeatLabels = $derived<Record<RepeatMode, string>>({
    off: t("Ulang mati"),
    once: t("Ulang sekali"),
    song: t("Ulang lagu terus"),
    queue: t("Ulang antrean"),
  });
  const failure = $derived(error || pbState.error);
  const seekPercent = $derived(
    pbState.duration && pbState.duration > 0
      ? Math.min(100, Math.max(0, ((pbState.position ?? 0) / pbState.duration) * 100))
      : 0,
  );
</script>

<footer
  class="player-bar"
  aria-label={t("Kontrol pemutar")}
  aria-busy={playback.loading}
  data-tauri-drag-region
  ondblclick={(e) => {
    if (!desktop) return;
    const target = e.target as HTMLElement;
    if (target.closest("button, input, label, .lcd-capsule, .window-controls")) return;
    void getCurrentWindow()
      .toggleMaximize()
      .then(() => getCurrentWindow().isMaximized())
      .then((m) => (maximized = m))
      .catch(() => {});
  }}
>
  <div class="transport-buttons" data-tauri-drag-region>
    <div class="player-bar-brand" data-tauri-drag-region>
      <SelaIcon size={26} />
      <div class="player-bar-brand-copy">
        <strong>Sela</strong>
        <span>By PGM Community</span>
      </div>
    </div>

    <button
      class="icon-button shuffle-button"
      aria-label={t("Acak antrean")}
      title={t("Acak antrean")}
      aria-pressed={shuffledPulse}
      disabled={entries.length < 2}
      onclick={async () => {
        try {
          error = "";
          await invoke("shuffle_queue");
          window.dispatchEvent(new Event("queue-changed"));
          shuffledPulse = true;
          setTimeout(() => (shuffledPulse = false), 1200);
        } catch (e) {
          error = errorText(e);
        }
      }}
    >
      <svg
        width="16"
        height="16"
        viewBox="0 0 24 24"
        fill="none"
        stroke="currentColor"
        stroke-width="1.9"
        stroke-linecap="round"
        stroke-linejoin="round"
        aria-hidden="true"
      >
        <path d="M16 3h5v5M4 20 21 3M21 16v5h-5M15 15l6 6M4 4l5 5" />
      </svg>
    </button>

    <button
      class="repeat-button"
      aria-label={repeatLabels[repeat]}
      title={t("{label} — klik untuk ganti", { label: repeatLabels[repeat] })}
      aria-pressed={repeat !== "off"}
      disabled={!nativeReady || changingOptions}
      onclick={() => {
        const modes: RepeatMode[] = ["off", "once", "song", "queue"];
        void options(modes[(modes.indexOf(repeat) + 1) % modes.length], autoplay);
      }}
    >
      <svg
        width="17"
        height="17"
        viewBox="0 0 24 24"
        fill="none"
        stroke="currentColor"
        stroke-width="1.9"
        aria-hidden="true"
      >
        <path
          d="M4 10V8a3 3 0 0 1 3-3h13m-4-3 4 3-4 3M20 14v2a3 3 0 0 1-3 3H4m4-3-4 3 4 3"
        />
      </svg>
      {#if repeat !== "off"}
        <span>{repeat === "once" ? "1" : repeat === "song" ? "∞" : "≡"}</span>
      {/if}
    </button>

    <button
      class="icon-button transport-prev"
      aria-label={t("Lagu sebelumnya")}
      title={t("Lagu sebelumnya")}
      disabled={!current || skipping}
      onclick={() => void skip(-1)}
    >
      <Icon name="previous" />
    </button>

    <button
      class="play-button"
      aria-label={pbState.paused || !pbState.track || pbState.position === null
        ? t("Putar")
        : t("Jeda")}
      title={t("Putar / jeda")}
      disabled={playback.loading || (!current && !pbState.track)}
      onclick={async () => {
        try {
          error = "";
          if (isResumeCandidate && savedSession) {
            await resumeSavedSession(savedSession);
          } else if (
            (!pbState.track || pbState.position === null || pbState.ended || pbState.error) &&
            playback.current
          ) {
            await playTrack(playback.current.track, playback.current.entry_id);
          } else {
            await invoke("set_paused", { paused: !pbState.paused });
          }
        } catch (e) {
          error = errorText(e);
        }
      }}
    >
      <Icon
        name={pbState.paused || !pbState.track || pbState.position === null
          ? "play"
          : "pause"}
      />
    </button>

    <button
      class="icon-button transport-next"
      aria-label={t("Lagu berikutnya")}
      title={t("Lagu berikutnya")}
      disabled={!current ||
        skipping ||
        (!autoplay && repeat !== "queue" && index >= entries.length - 1)}
      onclick={() => void skip(1)}
    >
      <Icon name="next" />
    </button>

    <label class="autoplay-pill" title={t("Putar otomatis")}>
      <input
        type="checkbox"
        checked={autoplay}
        disabled={!nativeReady || changingOptions}
        onchange={(e) => void options(repeat, e.currentTarget.checked)}
      />
      <svg
        width="16"
        height="16"
        viewBox="0 0 24 24"
        fill="none"
        stroke="currentColor"
        stroke-width="2"
        stroke-linecap="round"
        stroke-linejoin="round"
        aria-hidden="true"
      >
        <path
          d="M18.178 8c5.096 0 5.096 8 0 8-5.095 0-7.133-8-12.739-8-4.585 0-4.585 8 0 8 5.606 0 7.644-8 12.74-8Z"
        />
      </svg>
    </label>
  </div>

  <div class={`lcd-capsule ${current ? "has-track" : "is-idle"}`}>
    <button
      class="now-playing"
      aria-label={t("Buka artwork dan lirik")}
      disabled={!current}
      onclick={() => window.dispatchEvent(new Event("toggle-now-playing"))}
    >
      <div class="now-playing-art-wrap">
        {#if current && !isLocalTrack}
          {@const barArt = trackArtworkUrl(current, "hqdefault") || pbState.audioInfo?.artworkUrl || ""}
          {#if barArt}
            <img
              src={barArt}
              alt=""
              draggable="false"
              referrerpolicy="no-referrer"
            />
          {:else}
            <div class="empty-art">
              <SelaIcon size={22} />
            </div>
          {/if}
        {:else if current}
          <div class="empty-art">
            <SelaIcon size={22} />
          </div>
        {:else}
          <div class="empty-art is-idle-note" aria-hidden="true">
            <svg
              width="18"
              height="18"
              viewBox="0 0 24 24"
              fill="none"
              stroke="currentColor"
              stroke-width="1.9"
              stroke-linecap="round"
              stroke-linejoin="round"
            >
              <path d="M9 18V5l12-2v13" />
              <circle cx="6" cy="18" r="3" />
              <circle cx="18" cy="16" r="3" />
            </svg>
          </div>
        {/if}
      </div>
      {#if current}
        <div class="now-playing-copy">
          <strong>{current.title}</strong>
          <span role={playback.loading ? "status" : undefined}>
            {playback.loading
              ? t("Menyiapkan media…")
              : (current.channel ?? "Sela")}
          </span>
        </div>
      {:else}
        <div class="now-playing-idle-mark" aria-hidden="true">
          <SelaIcon size={20} />
        </div>
      {/if}
    </button>

    {#if current}
      <div class="timeline">
        <span class="timeline-elapsed">
          {clock(
            isResumeCandidate && savedSession && savedSession.position > 0
              ? savedSession.position
              : pbState.position,
          )}
        </span>
        <input
          aria-label={t("Posisi lagu")}
          type="range"
          min="0"
          max={pbState.duration ?? 0}
          step="1"
          value={pbState.position ?? 0}
          style={`--range-progress: ${seekPercent}%`}
          disabled={!pbState.duration || playback.loading}
          oninput={(e) =>
            void invoke("seek", { seconds: Number(e.currentTarget.value) }).catch(
              (err) => {
                error = errorText(err);
              },
            )}
        />
        <span class="timeline-duration">{clock(pbState.duration)}</span>
      </div>
    {/if}
  </div>

  <div class="player-extras" data-tauri-drag-region>
    <div class="volume-cluster">
      <button
        type="button"
        class="volume-mute-btn"
        aria-label={volume === 0 ? t("Aktifkan suara") : t("Bisukan suara")}
        title={volume === 0 ? t("Aktifkan suara (M)") : t("Bisukan (M)")}
        onclick={() => {
          void toggleMuteVolume()
            .then((next) => (volume = next))
            .catch((e) => {
              error = errorText(e);
            });
        }}
      >
        {#if volume === 0}
          <svg
            width="16"
            height="16"
            viewBox="0 0 24 24"
            fill="none"
            stroke="currentColor"
            stroke-width="1.9"
            stroke-linecap="round"
            stroke-linejoin="round"
            aria-hidden="true"
          >
            <path d="M11 5 6 9H2v6h4l5 4V5Z" />
            <path d="m22 9-6 6M16 9l6 6" />
          </svg>
        {:else}
          <Icon name="volume" />
        {/if}
      </button>
      <input
        aria-label={t("Volume")}
        aria-valuetext={`${volume}%`}
        type="range"
        min="0"
        max="100"
        value={volume}
        style={`--range-progress: ${volume}%`}
        onpointerdown={(e) => {
          dragging = true;
          e.currentTarget.setPointerCapture(e.pointerId);
        }}
        onpointerup={() => (dragging = false)}
        onpointercancel={() => (dragging = false)}
        onlostpointercapture={() => (dragging = false)}
        onblur={() => (dragging = false)}
        oninput={(e) => {
          const value = Number(e.currentTarget.value);
          volume = value;
          volumeWriter.set(value);
        }}
      />
    </div>

    <button
      class="icon-button topbar-like-btn"
      aria-label={current && feedbackStore.map[current.id] === 1
        ? t("Hapus suka")
        : t("Sukai lagu ini")}
      title={current && feedbackStore.map[current.id] === 1
        ? t("Hapus suka")
        : t("Sukai lagu ini")}
      aria-pressed={Boolean(
        current && !isLocalTrack && feedbackStore.map[current.id] === 1,
      )}
      disabled={!current || isLocalTrack}
      onclick={() => {
        if (!current) return;
        const nextSignal = feedbackStore.map[current.id] === 1 ? 0 : 1;
        void submitTrackFeedback(current, nextSignal)
          .then(() =>
            showToast(
              nextSignal === 1
                ? t("Ditambahkan ke Lagu yang Disukai")
                : t("Dihapus dari Lagu yang Disukai"),
            ),
          )
          .catch((e) => {
            error = errorText(e);
          });
      }}
    >
      <svg
        width="17"
        height="17"
        viewBox="0 0 24 24"
        fill={current && feedbackStore.map[current.id] === 1 ? "currentColor" : "none"}
        stroke="currentColor"
        stroke-width="1.9"
        stroke-linecap="round"
        stroke-linejoin="round"
        aria-hidden="true"
      >
        <path
          d="M19 14c1.49-1.46 3-3.21 3-5.5A5.5 5.5 0 0 0 16.5 3c-1.76 0-3 .5-4.5 2-1.5-1.5-2.74-2-4.5-2A5.5 5.5 0 0 0 2 8.5c0 2.3 1.5 4.05 3 5.5l7 7Z"
        />
      </svg>
    </button>

    <button
      class="icon-button lyrics-quick-btn"
      aria-label={t("Lirik")}
      title={t("Lirik")}
      disabled={!current}
      onclick={() => window.dispatchEvent(new Event("toggle-now-playing"))}
    >
      <svg
        width="18"
        height="18"
        viewBox="0 0 24 24"
        fill="none"
        stroke="currentColor"
        stroke-width="1.8"
        stroke-linecap="round"
        stroke-linejoin="round"
        aria-hidden="true"
      >
        <path
          d="M5 4h14a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2h-7.5L7 21v-3H5a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2Z"
        />
        <path
          d="M9.4 9.5a1.1 1.1 0 1 0 0 2.2c.6 0 1.1-.4 1.1-1.1V13a1.5 1.5 0 0 1-1.4 1.5M14.4 9.5a1.1 1.1 0 1 0 0 2.2c.6 0 1.1-.4 1.1-1.1V13a1.5 1.5 0 0 1-1.4 1.5"
        />
      </svg>
    </button>

    <button
      class="icon-button fs-lyrics-quick-btn"
      aria-label={t("Layar Penuh Lirik")}
      title={t("Layar Penuh Lirik")}
      disabled={!current}
      onclick={() => window.dispatchEvent(new Event("open-fullscreen-lyrics"))}
    >
      <svg
        width="17"
        height="17"
        viewBox="0 0 24 24"
        fill="none"
        stroke="currentColor"
        stroke-width="1.85"
        stroke-linecap="round"
        stroke-linejoin="round"
        aria-hidden="true"
      >
        <path d="M15 3h6v6M9 21H3v-6M21 3l-7 7M3 21l7-7" />
      </svg>
    </button>

    <button
      class="icon-button queue-btn"
      aria-label={t("Lihat antrean")}
      title={t("Lihat antrean")}
      aria-pressed={queueOpen}
      onclick={() => window.dispatchEvent(new Event("toggle-queue"))}
    >
      <Icon name="queue" />
    </button>

    <div class="topbar-utilities">
      {#if onOpenKaraoke}
        <button
          class="icon-button karaoke-icon-btn"
          aria-label={t("Layar Video Karaoke")}
          title={t("Layar Video Karaoke")}
          disabled={!current}
          onclick={onOpenKaraoke}
        >
          <svg
            width="17"
            height="17"
            viewBox="0 0 24 24"
            fill="none"
            stroke="currentColor"
            stroke-width="1.85"
            stroke-linecap="round"
            stroke-linejoin="round"
            aria-hidden="true"
          >
            <rect x="2.5" y="4.5" width="19" height="13" rx="2.5" />
            <path d="M8 20.5h8M12 17.5v3" />
            <path d="m10.5 9.2 4 2.3-4 2.3V9.2Z" fill="currentColor" stroke="none" />
          </svg>
        </button>
      {/if}

      {#if onOpenSleepTimer}
        <button
          class={`icon-button sleep-icon-btn ${sleepTimer.mode !== "off" ? "has-timer" : ""}`}
          aria-label={t("Timer Tidur")}
          title={sleepTimer.mode === "countdown"
            ? `${t("Timer Tidur")}: ${formatSleepCountdown(sleepTimer.remainingSeconds)}`
            : sleepTimer.mode === "end-of-track"
              ? t("Berhenti setelah lagu ini selesai")
              : t("Timer Tidur")}
          aria-pressed={sleepTimer.mode !== "off"}
          onclick={onOpenSleepTimer}
        >
          <svg
            width="17"
            height="17"
            viewBox="0 0 24 24"
            fill="none"
            stroke="currentColor"
            stroke-width="1.85"
            stroke-linecap="round"
            stroke-linejoin="round"
            aria-hidden="true"
          >
            <path d="M21 12.79A9 9 0 1 1 11.21 3a7 7 0 0 0 9.79 9.79Z" />
          </svg>
          {#if sleepTimer.mode !== "off"}
            <span class="sleep-badge">
              {sleepTimer.mode === "end-of-track"
                ? "1♪"
                : formatSleepCountdown(sleepTimer.remainingSeconds)}
            </span>
          {/if}
        </button>
      {/if}

      {#if onOpenEqualizer}
        <button
          class="icon-button eq-icon-btn"
          aria-label={t("Equalizer & Audio")}
          title={t("Equalizer & Audio")}
          onclick={onOpenEqualizer}
        >
          <svg
            width="17"
            height="17"
            viewBox="0 0 24 24"
            fill="none"
            stroke="currentColor"
            stroke-width="1.85"
            stroke-linecap="round"
            stroke-linejoin="round"
            aria-hidden="true"
          >
            <path
              d="M4 21v-7M4 10V3M12 21v-9M12 8V3M20 21v-5M20 12V3M2 14h4M10 8h4M18 16h4"
            />
          </svg>
        </button>
      {/if}

      {#if onToggleMiniPlayer}
        <button
          class="icon-button mini-icon-btn"
          aria-label={t("Mini Player")}
          title={t("Mini Player")}
          onclick={onToggleMiniPlayer}
        >
          <svg
            width="17"
            height="17"
            viewBox="0 0 24 24"
            fill="none"
            stroke="currentColor"
            stroke-width="1.85"
            stroke-linecap="round"
            stroke-linejoin="round"
            aria-hidden="true"
          >
            <rect x="3" y="4" width="18" height="16" rx="2.5" />
            <rect
              x="12"
              y="12"
              width="7"
              height="5"
              rx="1"
              fill="currentColor"
              stroke="none"
            />
          </svg>
        </button>
      {/if}

      {#if onOpenTogether}
        {@const togetherLive = Boolean(togetherStore.room || togetherStore.remote)}
        <button
          class={`icon-button together-icon-btn ${togetherLive ? "is-live" : ""}`}
          aria-label={t("Dengar Bareng & Remote HP")}
          title={togetherStore.room
            ? `${t("Dengar Bareng")}: ${togetherStore.room.roomCode} (${togetherStore.room.listeners.length})`
            : togetherStore.remote
              ? `${t("Remote HP (Wi-Fi)")}: PIN ${togetherStore.remote.pin}`
              : t("Dengar Bareng & Remote HP")}
          aria-pressed={togetherLive}
          onclick={onOpenTogether}
        >
          <svg
            width="17"
            height="17"
            viewBox="0 0 24 24"
            fill="none"
            stroke="currentColor"
            stroke-width="1.85"
            stroke-linecap="round"
            stroke-linejoin="round"
            aria-hidden="true"
          >
            <path d="M16 21v-2a4 4 0 0 0-4-4H6a4 4 0 0 0-4 4v2" />
            <circle cx="9" cy="7" r="3.5" />
            <path d="M22 21v-2a4 4 0 0 0-3-3.87" />
            <path d="M16 3.13a3.5 3.5 0 0 1 0 6.75" />
          </svg>
          {#if togetherLive}
            <span class="together-btn-dot" aria-hidden="true"></span>
          {/if}
        </button>
      {/if}

      <Discord />

      {#if onOpenSettings}
        <button
          class="icon-button settings-icon-btn"
          aria-label={t("Pengaturan")}
          title={t("Pengaturan")}
          onclick={onOpenSettings}
        >
          <svg
            width="18"
            height="18"
            viewBox="0 0 24 24"
            fill="none"
            stroke="currentColor"
            stroke-width="1.8"
            stroke-linecap="round"
            stroke-linejoin="round"
            aria-hidden="true"
          >
            <circle cx="12" cy="12" r="3" />
            <path
              d="M19.4 15a1.65 1.65 0 0 0 .33 1.82l.06.06a2 2 0 1 1-2.83 2.83l-.06-.06a1.65 1.65 0 0 0-1.82-.33 1.65 1.65 0 0 0-1 1.51V21a2 2 0 1 1-4 0v-.09A1.65 1.65 0 0 0 9 19.4a1.65 1.65 0 0 0-1.82.33l-.06.06a2 2 0 1 1-2.83-2.83l.06-.06a1.65 1.65 0 0 0 .33-1.82 1.65 1.65 0 0 0-1.51-1H3a2 2 0 1 1 0-4h.09A1.65 1.65 0 0 0 4.6 9a1.65 1.65 0 0 0-.33-1.82l-.06-.06a2 2 0 1 1 2.83-2.83l.06.06a1.65 1.65 0 0 0 1.82.33H9a1.65 1.65 0 0 0 1-1.51V3a2 2 0 1 1 4 0v.09a1.65 1.65 0 0 0 1 1.51 1.65 1.65 0 0 0 1.82-.33l.06-.06a2 2 0 1 1 2.83 2.83l-.06.06a1.65 1.65 0 0 0-.33 1.82V9c.26.6.79 1 1.51 1H21a2 2 0 1 1 0 4h-.09a1.65 1.65 0 0 0-1.51 1Z"
            />
          </svg>
        </button>
      {/if}

      <AccountMenu />
    </div>

    {#if desktop}
      <div class="window-controls" aria-label="Window controls">
        <button
          type="button"
          class="win-btn"
          aria-label="Minimize"
          title="Minimize"
          onclick={() => void getCurrentWindow().minimize().catch(() => {})}
        >
          <svg width="11" height="11" viewBox="0 0 12 12" aria-hidden="true">
            <path d="M1.5 6h9" stroke="currentColor" stroke-width="1.2" />
          </svg>
        </button>
        <button
          type="button"
          class="win-btn"
          aria-label={maximized ? "Restore" : "Maximize"}
          title={maximized ? "Restore" : "Maximize"}
          onclick={() =>
            void getCurrentWindow()
              .toggleMaximize()
              .then(() => getCurrentWindow().isMaximized())
              .then((m) => (maximized = m))
              .catch(() => {})}
        >
          <svg
            width="11"
            height="11"
            viewBox="0 0 12 12"
            fill="none"
            aria-hidden="true"
          >
            {#if maximized}
              <path
                d="M3.5 3.5V1.8h6.7v6.7H8.5"
                stroke="currentColor"
                stroke-width="1.15"
              />
              <rect
                x="1.8"
                y="3.5"
                width="6.7"
                height="6.7"
                stroke="currentColor"
                stroke-width="1.15"
              />
            {:else}
              <rect
                x="1.8"
                y="1.8"
                width="8.4"
                height="8.4"
                rx="1"
                stroke="currentColor"
                stroke-width="1.15"
              />
            {/if}
          </svg>
        </button>
        <button
          type="button"
          class="win-btn win-close"
          aria-label="Close"
          title="Close"
          onclick={() => void getCurrentWindow().close().catch(() => {})}
        >
          <svg width="11" height="11" viewBox="0 0 12 12" aria-hidden="true">
            <path
              d="M2 2l8 8M10 2l-8 8"
              stroke="currentColor"
              stroke-width="1.25"
              stroke-linecap="round"
            />
          </svg>
        </button>
      </div>
    {/if}
  </div>

  {#if failure}
    <p role="alert" class="player-error">
      {error || errorText(pbState.error)}
      {#if error}
        <button aria-label={t("Tutup pesan")} onclick={() => (error = "")}>
          ×
        </button>
      {/if}
    </p>
  {/if}
</footer>
