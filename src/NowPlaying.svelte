<script lang="ts">
  import { onMount } from "svelte";
  import { invoke } from "@tauri-apps/api/core";
  import { t, errorText } from "./i18n.svelte";
  import {
    playback,
    platform,
    changePlayback,
    playTrack,
    switchActiveStream,
    type StreamOption,
  } from "./playback.svelte";
  import { trackArtworkUrl } from "./artwork";
  import { settingsStore } from "./settings.svelte";
  import Hls from "hls.js";
  import Lyrics from "./Lyrics.svelte";
  import Queue from "./Queue.svelte";
  import Comments from "./Comments.svelte";
  import Icon from "./Icon.svelte";
  import SelaIcon from "./SelaIcon.svelte";
  import {
    ensureFeedbackLoaded,
    feedbackStore,
    submitTrackFeedback,
  } from "./genreDiscovery.svelte";
  import { formatSleepCountdown, sleepTimer } from "./sleepTimer.svelte";
  import {
    clearAbLoop,
    formatLoopTime,
    setLoopA,
    setLoopB,
    abLoop,
  } from "./abLoop.svelte";
  import { openChannel } from "./channelNav";
  import { showToast } from "./toast.svelte";
  import type { RepeatMode } from "./advance";
  import "./PlayerLyrics.css";

  function clock(seconds: number | null | undefined) {
    if (seconds == null || !Number.isFinite(seconds)) return "0:00";
    return `${Math.floor(seconds / 60)}:${Math.floor(seconds % 60)
      .toString()
      .padStart(2, "0")}`;
  }

  let tab = $state<"queue" | "lyrics" | "comments">("lyrics");
  let mobileTab = $state<"player" | "lyrics" | "comments" | "queue">("player");
  let phase = $state<"closed" | "entering" | "open" | "closing">("closed");
  let desktop = $state(document.documentElement.dataset.platform !== "android");
  let switching = $state(false);
  let error = $state("");
  let showQualityPop = $state(false);
  let streamOptions = $state<StreamOption[]>([]);
  let loadingOptions = $state(false);
  let optionsTrackId = $state<string | null>(null);
  let switchingSourceId = $state<string | null>(null);

  async function loadStreamOptions(force = false) {
    if (!track || isLocalTrack) {
      streamOptions = [];
      return;
    }
    if (!force && optionsTrackId === track.id && streamOptions.length > 0) {
      return;
    }
    const targetId = track.id;
    loadingOptions = true;
    try {
      const list = await invoke<StreamOption[]>("list_track_stream_options", {
        title: track.title,
        artist: track.channel ?? "",
        durationSec: playback.state?.duration
          ? Math.round(playback.state.duration)
          : null,
        videoId: targetId,
      });
      if (track?.id === targetId) {
        streamOptions = list;
        optionsTrackId = targetId;
      }
    } catch {
      if (track?.id === targetId) streamOptions = [];
    } finally {
      loadingOptions = false;
    }
  }

  async function handleSelectStream(opt: StreamOption) {
    if (!opt.available || switchingSourceId) return;
    switchingSourceId = opt.id;
    try {
      await switchActiveStream(opt);
      showToast(
        t("Beralih ke {source} · {quality}", {
          source: opt.sourceName,
          quality: opt.qualityLabel,
        }),
      );
      showQualityPop = false;
    } catch (e) {
      showToast(errorText(e));
    } finally {
      switchingSourceId = null;
    }
  }

  let backBtn = $state<HTMLButtonElement | null>(null);
  let surfaceEl = $state<HTMLDivElement | null>(null);
  let panelEl = $state<HTMLElement | null>(null);
  let canvasVideoEl = $state<HTMLVideoElement | null>(null);
  let canvasUrl = $state<string | null>(null);
  let canvasReady = $state(false);
  let surfaceWrites = Promise.resolve();

  const open = $derived(phase !== "closed");
  const track = $derived(
    playback.selected ?? playback.current?.track ?? playback.state?.track ?? null,
  );
  const trackId = $derived(track?.id ?? null);
  const isLocalTrack = $derived(
    Boolean(
      track && (track.id.startsWith("local:") || track.id.startsWith("content:")),
    ),
  );
  const artwork = $derived(
    track && !isLocalTrack
      ? trackArtworkUrl(track, "hqdefault") ||
          playback.state?.audioInfo?.artworkUrl ||
          ""
      : "",
  );
  const canvasEnabled = $derived(
    settingsStore.value?.animatedCanvas !== false &&
      open &&
      desktop &&
      playback.mode !== "video" &&
      !isLocalTrack,
  );

  // Fetch Apple Music Animated Album Canvas when track changes
  $effect(() => {
    const tr = track;
    const activeCanvas = canvasEnabled;
    if (!tr || !activeCanvas) {
      canvasUrl = null;
      canvasReady = false;
      return;
    }
    let alive = true;
    canvasUrl = null;
    canvasReady = false;
    void invoke<{ videoUrl?: string; tallVideoUrl?: string } | null>(
      "get_animated_canvas",
      {
        title: tr.title,
        artist: tr.channel ?? "",
        storefront: "us",
      },
    )
      .then((res) => {
        if (!alive) return;
        const url = res?.videoUrl || res?.tallVideoUrl || null;
        canvasUrl = url;
      })
      .catch(() => {
        if (alive) canvasUrl = null;
      });
    return () => {
      alive = false;
    };
  });

  // Attach hls.js cleanly to <video> and auto-pause when playback pauses
  $effect(() => {
    const video = canvasVideoEl;
    const url = canvasUrl;
    if (!video || !url || !canvasEnabled) {
      canvasReady = false;
      return;
    }
    let hls: Hls | null = null;
    canvasReady = false;
    if (url.includes(".m3u8") && Hls.isSupported()) {
      hls = new Hls({
        enableWorker: true,
        lowLatencyMode: false,
        maxBufferLength: 10,
      });
      hls.loadSource(url);
      hls.attachMedia(video);
      hls.on(Hls.Events.MANIFEST_PARSED, () => {
        if (!playback.state?.paused) {
          void video.play().catch(() => {});
        }
      });
      hls.on(Hls.Events.ERROR, (_ev, data) => {
        if (data.fatal) {
          canvasUrl = null;
          canvasReady = false;
        }
      });
    } else {
      video.src = url;
      if (!playback.state?.paused) {
        void video.play().catch(() => {});
      }
    }
    return () => {
      hls?.destroy();
      video.pause();
      video.removeAttribute("src");
      video.load();
    };
  });

  $effect(() => {
    const video = canvasVideoEl;
    if (!video || !canvasUrl) return;
    if (playback.state?.paused || !open) {
      video.pause();
    } else {
      void video.play().catch(() => {});
    }
  });

  onMount(() => {
    ensureFeedbackLoaded();
    void platform
      .then((value) => {
        desktop = value !== "android";
      })
      .catch((e) => {
        error = errorText(e);
      });

    const show = () => {
      if (document.documentElement.dataset.mini === "true") return;
      if (playback.current || playback.selected || playback.state?.track) {
        if (phase === "closed" || phase === "closing") {
          mobileTab = "player";
          phase = "entering";
        } else {
          phase = "closing";
        }
      }
    };
    const forceClose = () => {
      phase = "closed";
    };
    window.addEventListener("toggle-now-playing", show);
    window.addEventListener("close-now-playing", forceClose);
    return () => {
      window.removeEventListener("toggle-now-playing", show);
      window.removeEventListener("close-now-playing", forceClose);
    };
  });

  $effect(() => {
    if (phase !== "entering" && phase !== "closing") return;
    let active = true;
    const currentPhase = phase;
    const animations = panelEl?.getAnimations() ?? [];
    void Promise.allSettled(animations.map((a) => a.finished)).then(() => {
      if (active) phase = currentPhase === "closing" ? "closed" : "open";
    });
    return () => {
      active = false;
    };
  });

  $effect(() => {
    document.body.classList.toggle("now-playing-open", open);
    return () => {
      document.body.classList.remove("now-playing-open");
    };
  });

  $effect(() => {
    if (!open) return;
    const previous = document.activeElement as HTMLElement | null;
    backBtn?.focus();
    const shell = document.querySelector<HTMLElement>(".shell");
    if (shell) shell.inert = true;
    const overflow = document.body.style.overflow;
    document.body.style.overflow = "hidden";
    const key = (event: KeyboardEvent) => {
      if (event.key === "Escape" && !document.querySelector("dialog[open]")) {
        event.preventDefault();
        if (phase !== "closed") phase = "closing";
      }
    };
    window.addEventListener("keydown", key);
    return () => {
      window.removeEventListener("keydown", key);
      if (shell) shell.inert = false;
      document.body.style.overflow = overflow;
      previous?.focus();
    };
  });

  $effect(() => {
    if (!desktop || phase !== "open" || !surfaceEl || !trackId) return;
    let frame = 0;
    let alive = true;
    let busy = false;
    type Bounds = {
      x: number;
      y: number;
      width: number;
      height: number;
      visible: boolean;
    };
    let pending: Bounds | null = null;
    let lastSent: Bounds | null = null;

    const sameBounds = (a: Bounds | null, b: Bounds) => {
      if (!a) return false;
      if (!a.visible && !b.visible) return true;
      return (
        a.visible === b.visible &&
        Math.round(a.x) === Math.round(b.x) &&
        Math.round(a.y) === Math.round(b.y) &&
        Math.round(a.width) === Math.round(b.width) &&
        Math.round(a.height) === Math.round(b.height)
      );
    };

    const send = async () => {
      if (busy) return;
      busy = true;
      try {
        while (pending) {
          const bounds = pending;
          pending = null;
          if (sameBounds(lastSent, bounds)) continue;
          lastSent = bounds;
          surfaceWrites = surfaceWrites.then(async () => {
            if (!alive) return;
            try {
              await invoke("set_video_bounds", bounds);
            } catch (e) {
              if (alive) error = errorText(e);
            }
          });
          await surfaceWrites;
        }
      } finally {
        busy = false;
      }
    };

    const measure = () => {
      frame = 0;
      const rect = surfaceEl?.getBoundingClientRect();
      const clip = panelEl?.getBoundingClientRect();
      if (!rect || !clip) return;
      const fullyVisible =
        rect.top >= clip.top &&
        rect.bottom <= clip.bottom &&
        rect.left >= 0 &&
        rect.right <= window.innerWidth;
      const obscured = !!document.querySelector(
        "dialog[open],.queue-container.open,.karaoke-stage,.drive-mode",
      );
      pending = {
        x: rect.x,
        y: rect.y,
        width: rect.width,
        height: rect.height,
        visible:
          playback.mode === "video" &&
          !document.hidden &&
          fullyVisible &&
          !obscured,
      };
      void send();
    };

    const schedule = () => {
      if (!frame) frame = requestAnimationFrame(measure);
    };

    const observer = new ResizeObserver(schedule);
    observer.observe(surfaceEl);
    if (panelEl) observer.observe(panelEl);
    const overlays = new MutationObserver(schedule);
    overlays.observe(document.body, {
      subtree: true,
      attributes: true,
      attributeFilter: ["class", "open"],
      childList: true,
    });
    window.addEventListener("playback-changed", schedule);
    window.addEventListener("resize", schedule);
    window.addEventListener("scroll", schedule, true);
    document.addEventListener("visibilitychange", schedule);
    window.visualViewport?.addEventListener("resize", schedule);
    window.visualViewport?.addEventListener("scroll", schedule);
    schedule();

    return () => {
      alive = false;
      cancelAnimationFrame(frame);
      observer.disconnect();
      overlays.disconnect();
      window.removeEventListener("playback-changed", schedule);
      window.removeEventListener("resize", schedule);
      window.removeEventListener("scroll", schedule, true);
      document.removeEventListener("visibilitychange", schedule);
      window.visualViewport?.removeEventListener("resize", schedule);
      window.visualViewport?.removeEventListener("scroll", schedule);
      pending = null;
      surfaceWrites = surfaceWrites.then(async () => {
        try {
          await invoke("set_video_bounds", {
            x: 0,
            y: 0,
            width: 0,
            height: 0,
            visible: false,
          });
        } catch (e) {
          error = errorText(e);
        }
      });
    };
  });

  const mobileProgress = $derived(
    playback.state?.duration
      ? Math.min(
          100,
          Math.max(
            0,
            ((playback.state.position ?? 0) / playback.state.duration) * 100,
          ),
        )
      : 0,
  );
</script>

{#if open && track}
  <section
    bind:this={panelEl}
    class={`expanded-player is-${phase}`}
    style={artwork ? `--artwork: url("${artwork}")` : undefined}
    aria-label={t("Sedang diputar")}
  >
    <div class="mobile-sheet-grabber" aria-hidden="true"></div>
    <div class="expanded-header">
      <button
        bind:this={backBtn}
        class="back-player"
        onclick={() => (phase = "closing")}
      >
        <svg viewBox="0 0 24 24" aria-hidden="true">
          <path d="m6 9 6 6 6-6" />
        </svg>
        {t("Kembali")}
      </button>
      <span>{t("Sedang diputar")}</span>
      <div class="expanded-header-right">
        {#if !desktop}
          <button
            type="button"
            class="np-drive-btn"
            title={t("Layar Penuh Lirik")}
            onclick={() => {
              phase = "closed";
              setTimeout(() => window.dispatchEvent(new Event("open-fullscreen-lyrics")), 40);
            }}
          >
            <svg
              width="14"
              height="14"
              viewBox="0 0 24 24"
              fill="none"
              stroke="currentColor"
              stroke-width="2"
              stroke-linecap="round"
              stroke-linejoin="round"
              aria-hidden="true"
            >
              <path d="M12 3l1.6 3.8L17.5 8.5l-3.9 1.6L12 14l-1.6-3.9-3.9-1.6 3.9-1.7L12 3Z" />
              <path d="M5 17h14M7 21h10" />
            </svg>
            <span>{t("Stage")}</span>
          </button>
        {/if}
        <button
          type="button"
          class="np-drive-btn"
          title={t("Mode Fokus / Berkendara")}
          onclick={() => {
            phase = "closed";
            setTimeout(() => window.dispatchEvent(new Event("open-drive-mode")), 40);
          }}
        >
          <svg
            width="15"
            height="15"
            viewBox="0 0 24 24"
            fill="none"
            stroke="currentColor"
            stroke-width="2"
            stroke-linecap="round"
            stroke-linejoin="round"
            aria-hidden="true"
          >
            <circle cx="12" cy="12" r="9" />
            <circle cx="12" cy="12" r="2.5" />
            <path d="M12 14.5V21M3.5 10h17" />
          </svg>
          <span>{t("Fokus")}</span>
        </button>
        <span class="expanded-brand">
          <SelaIcon size={22} />
          Sela
        </span>
      </div>
    </div>

    <div class={`expanded-columns ${!desktop ? `is-mobile-tab-${mobileTab}` : ""}`}>
      {#if !desktop && mobileTab !== "player"}
        <div class="mobile-np-mini-bar">
          <span class="mobile-np-mini-art" aria-hidden="true">
            {#if artwork}
              <img src={artwork} alt="" draggable="false" />
            {:else}
              <SelaIcon size={20} />
            {/if}
          </span>
          <div class="mobile-np-mini-copy">
            <strong>{track.title}</strong>
            <span>{track.channel ?? "Sela"}</span>
          </div>
          <button
            type="button"
            class="mobile-np-mini-play"
            aria-label={playback.state?.paused || playback.state?.position == null
              ? t("Putar")
              : t("Jeda")}
            disabled={playback.loading}
            onclick={async () => {
              try {
                error = "";
                const s = playback.state;
                if (
                  (!s || s.position === null || s.ended || s.error) &&
                  playback.current
                ) {
                  await playTrack(playback.current.track, playback.current.entry_id);
                } else {
                  await invoke("set_paused", { paused: !s?.paused });
                }
              } catch (err) {
                error = errorText(err);
              }
            }}
          >
            <Icon
              name={playback.state?.paused || playback.state?.position == null
                ? "play"
                : "pause"}
            />
          </button>
        </div>
      {/if}

      <div class="expanded-art" hidden={!desktop && mobileTab !== "player"}>
        {#if desktop}
          <div class="media-mode-row">
            <div
              class="media-mode"
              role="group"
              aria-label={t("Mode pemutaran")}
            >
              {#each ["audio", "video"] as mode (mode)}
                <button
                  aria-pressed={playback.mode === mode}
                  disabled={switching || playback.loading}
                  onclick={async () => {
                    switching = true;
                    error = "";
                    try {
                      await changePlayback(
                        "set_video_mode",
                        mode as "audio" | "video",
                      );
                    } catch (e) {
                      error = errorText(e);
                    } finally {
                      switching = false;
                    }
                  }}
                >
                  {mode === "audio" ? t("Audio") : t("Video")}
                </button>
              {/each}
            </div>
            <button
              type="button"
              class="expand-video-btn"
              title={t("Layar Video Karaoke")}
              disabled={switching || playback.loading || isLocalTrack}
              onclick={() => {
                phase = "closed";
                setTimeout(() => window.dispatchEvent(new Event("open-karaoke")), 40);
              }}
            >
              <svg
                width="14"
                height="14"
                viewBox="0 0 24 24"
                fill="none"
                stroke="currentColor"
                stroke-width="2"
                stroke-linecap="round"
                stroke-linejoin="round"
                aria-hidden="true"
              >
                <path d="M15 3h6v6M9 21H3v-6M21 3l-7 7M3 21l7-7" />
              </svg>
              {t("Layar Besar")}
            </button>
          </div>
        {/if}

        <div
          class={`media-surface-stage ${playback.mode === "video" ? "is-video" : ""} ${!playback.state?.paused && playback.state?.position != null ? "is-playing" : ""}`}
        >
          <span class="vinyl-disc-peek" aria-hidden="true"></span>
          <div
            bind:this={surfaceEl}
            class={`media-surface ${playback.mode === "video" ? "video-mode" : ""} ${!playback.state?.paused && playback.state?.position != null ? "is-playing" : ""}`}
            aria-label={playback.mode === "video" ? t("Video lagu") : t("Artwork lagu")}
          >
            {#if artwork}
              <img
                src={artwork}
                alt={t("Artwork {title}", { title: track.title })}
              />
            {:else}
              <div
                class="empty-art"
                style="width: 100%; height: 100%; display: grid; place-items: center;"
              >
                <SelaIcon size={96} />
              </div>
            {/if}
            {#if canvasEnabled && canvasUrl}
              <video
                bind:this={canvasVideoEl}
                class={`np-canvas-video ${canvasReady ? "is-ready" : ""}`}
                autoplay
                loop
                muted
                playsinline
                oncanplay={() => (canvasReady = true)}
              ></video>
            {/if}
          </div>
        </div>

        {#if switching || playback.loading}
          <p role="status" class="media-status">{t("Menyiapkan media…")}</p>
        {/if}
        {#if error}
          <p role="alert">{error}</p>
        {/if}

        <div class="now-playing-meta-row">
          <div>
            <h2>{track.title}</h2>
            {#if track.channel && !isLocalTrack}
              <button
                type="button"
                class="np-channel-link"
                title={t("Lihat channel uploader")}
                onclick={() => openChannel(track.channel, track.id)}
              >
                {track.channel} ›
              </button>
            {:else}
              <p>{track.channel}</p>
            {/if}

            <div class="np-badges-row">
              {#if playback.state?.audioInfo}
                {@const ai = playback.state.audioInfo}
                {@const isHiFi = !ai.lossless && (ai.sourceKind === "jiosaavn" || ai.sourceKind === "audius" || (ai.bitrateKbps ?? 0) >= 256)}
                {@const activeKind = ai.sourceKind ?? (isLocalTrack ? "local" : "youtube")}
                <div class="np-quality-anchor">
                  <button
                    type="button"
                    class={`np-quality-icon-btn ${ai.lossless ? "is-lossless" : isHiFi ? "is-hifi" : ""}`}
                    aria-label={t("Info kualitas & sumber audio")}
                    aria-expanded={showQualityPop}
                    title={ai.lossless
                      ? `${t("Audio Lossless Asli")} · ${ai.sourceName ?? ai.codec}`
                      : isHiFi
                        ? `${t("Audio Hi-Fi")} · ${ai.sourceName ?? "JioSaavn"} (${ai.bitrateKbps ?? 320} kbps)`
                        : `${ai.sourceName ?? "YouTube Music"} · ${ai.codec}`}
                    onclick={() => {
                      showQualityPop = !showQualityPop;
                      if (showQualityPop) void loadStreamOptions(false);
                    }}
                  >
                    {#if ai.lossless}
                      <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.3" stroke-linecap="round" aria-hidden="true">
                        <path d="M2 12h2M6 8v8M10 5v14M14 8v8M18 10v4M22 12h-2" />
                      </svg>
                    {:else if isHiFi}
                      <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.1" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                        <path d="M3 18v-6a9 9 0 0 1 18 0v6" />
                        <path d="M21 19a2 2 0 0 1-2 2h-1a2 2 0 0 1-2-2v-3a2 2 0 0 1 2-2h3zM3 19a2 2 0 0 0 2 2h1a2 2 0 0 0 2-2v-3a2 2 0 0 0-2-2H3z" />
                      </svg>
                    {:else}
                      <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.1" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                        <path d="M4 10v4M8 7v10M12 4v16M16 7v10M20 10v4" />
                      </svg>
                    {/if}
                  </button>

                  {#if showQualityPop}
                    <div class="np-quality-popover" role="dialog" aria-label={t("Pilih sumber audio")}>
                      <div class="audio-info-pop-head">
                        <strong class={ai.lossless ? "is-lossless" : isHiFi ? "is-hifi" : ""}>
                          {ai.lossless
                            ? t("Audio Lossless Asli")
                            : isHiFi
                              ? t("Audio Hi-Fi 320 kbps")
                              : t("Audio Standar (Non-Lossless)")}
                        </strong>
                        <button
                          type="button"
                          class="audio-info-pop-close"
                          aria-label={t("Tutup")}
                          onclick={() => (showQualityPop = false)}
                        >
                          ×
                        </button>
                      </div>
                      <div class="audio-info-pop-meta">
                        <span>{t("Aktif")}: {ai.sourceName ?? (isLocalTrack ? t("File Lokal") : "YouTube Music")}</span>
                        <span>
                          {ai.codec}
                          {ai.bitDepth ? ` · ${ai.bitDepth}-bit` : ""}
                          {ai.sampleRate ? ` · ${(ai.sampleRate / 1000).toFixed(1)} kHz` : ""}
                          {!ai.lossless && ai.bitrateKbps ? ` · ${ai.bitrateKbps} kbps` : ""}
                        </span>
                      </div>

                      {#if !isLocalTrack && desktop}
                        <div class="stream-switcher-block">
                          <div class="stream-switcher-title">
                            <span>{t("Pilih sumber stream lagu ini")}</span>
                            <button
                              type="button"
                              class="stream-refresh-link"
                              disabled={loadingOptions}
                              onclick={() => void loadStreamOptions(true)}
                            >
                              {loadingOptions ? t("Memindai…") : t("Pindai ulang")}
                            </button>
                          </div>

                          {#if loadingOptions && streamOptions.length === 0}
                            <p class="stream-switcher-loading">{t("Mencari versi Lossless / Hi-Fi…")}</p>
                          {:else}
                            <div class="stream-option-list">
                              {#each streamOptions as opt (opt.id)}
                                {@const isActive =
                                  (opt.sourceKind === "addon" && ai.sourceId === opt.sourceId) ||
                                  (opt.sourceKind !== "addon" && activeKind === opt.sourceKind)}
                                <button
                                  type="button"
                                  class={`stream-option-row ${isActive ? "is-selected" : ""} ${opt.isLossless ? "is-lossless" : opt.sourceKind === "jiosaavn" && opt.available ? "is-hifi" : ""}`}
                                  disabled={!opt.available || Boolean(switchingSourceId)}
                                  onclick={() => void handleSelectStream(opt)}
                                >
                                  <div class="stream-option-main">
                                    <strong>{opt.sourceName}</strong>
                                    <span>{opt.qualityLabel}</span>
                                  </div>
                                  <div class="stream-option-badge">
                                    {#if switchingSourceId === opt.id}
                                      <span>…</span>
                                    {:else if isActive}
                                      <span class="stream-pill active">{t("Aktif")}</span>
                                    {:else if opt.isLossless}
                                      <span class="stream-pill lossless">FLAC</span>
                                    {:else if opt.sourceKind === "jiosaavn" && opt.available}
                                      <span class="stream-pill hifi">320k</span>
                                    {:else if !opt.available}
                                      <span class="stream-pill unavailable">{t("N/A")}</span>
                                    {:else}
                                      <span class="stream-pill">{t("Pilih")}</span>
                                    {/if}
                                  </div>
                                </button>
                              {/each}
                            </div>
                          {/if}
                        </div>

                        {#if !streamOptions.some((o) => o.isLossless) && !ai.lossless}
                          <button
                            type="button"
                            class="audio-info-manage-btn"
                            onclick={() => {
                              showQualityPop = false;
                              window.dispatchEvent(new Event("open-settings-dialog"));
                            }}
                          >
                            {t("+ Tambah Server Lossless FLAC di Pengaturan")}
                          </button>
                        {/if}
                      {/if}
                    </div>
                  {/if}
                </div>
              {/if}

              <span class="ab-loop-mini" role="group" aria-label="A-B Loop">
                <button
                  type="button"
                  class={abLoop.pointA !== null ? "is-active" : undefined}
                  title={t("Tandai awal loop (A)")}
                  onclick={setLoopA}
                >
                  A{abLoop.pointA !== null ? ` ${formatLoopTime(abLoop.pointA)}` : ""}
                </button>
                <button
                  type="button"
                  class={abLoop.pointB !== null ? "is-active" : undefined}
                  title={t("Tandai akhir loop (B)")}
                  onclick={setLoopB}
                >
                  B{abLoop.pointB !== null ? ` ${formatLoopTime(abLoop.pointB)}` : ""}
                </button>
                {#if abLoop.pointA !== null || abLoop.pointB !== null}
                  <button
                    type="button"
                    title={t("Hapus A-B Loop")}
                    onclick={clearAbLoop}
                  >
                    ✕
                  </button>
                {/if}
              </span>
            </div>
          </div>

          <div
            class="now-playing-feedback"
            role="group"
            aria-label={t("Umpan balik lagu")}
          >
            <button
              type="button"
              class="np-fb-btn"
              aria-pressed={!isLocalTrack && feedbackStore.map[track.id] === 1}
              disabled={isLocalTrack}
              aria-label={feedbackStore.map[track.id] === 1
                ? t("Hapus suka")
                : t("Sukai lagu ini")}
              title={feedbackStore.map[track.id] === 1
                ? t("Hapus suka")
                : t("Sukai lagu ini")}
              onclick={() => {
                const nextSignal = feedbackStore.map[track.id] === 1 ? 0 : 1;
                void submitTrackFeedback(track, nextSignal).catch((e) => {
                  error = errorText(e);
                });
              }}
            >
              <svg
                width="18"
                height="18"
                viewBox="0 0 24 24"
                fill={feedbackStore.map[track.id] === 1 ? "currentColor" : "none"}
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
              type="button"
              class="np-fb-btn"
              aria-pressed={!isLocalTrack && feedbackStore.map[track.id] === -1}
              disabled={isLocalTrack}
              aria-label={t("Kurangi lagu seperti ini")}
              title={t("Kurangi lagu seperti ini")}
              onclick={() => {
                const nextSignal = feedbackStore.map[track.id] === -1 ? 0 : -1;
                void submitTrackFeedback(track, nextSignal).catch((e) => {
                  error = errorText(e);
                });
              }}
            >
              <svg
                width="17"
                height="17"
                viewBox="0 0 24 24"
                fill={feedbackStore.map[track.id] === -1 ? "currentColor" : "none"}
                stroke="currentColor"
                stroke-width="1.9"
                stroke-linecap="round"
                stroke-linejoin="round"
                aria-hidden="true"
              >
                <path
                  d="M17 14V2M9 18.12 10 14H4.17a2 2 0 0 1-1.92-2.56l2.33-8A2 2 0 0 1 6.5 2H20a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2h-2.76a2 2 0 0 0-1.79 1.11L12 22a3.13 3.13 0 0 1-3-3.88Z"
                />
              </svg>
            </button>
            <button
              type="button"
              class={`np-fb-btn ${sleepTimer.mode !== "off" ? "is-timer-active" : ""}`}
              aria-pressed={sleepTimer.mode !== "off"}
              aria-label={t("Timer Tidur")}
              title={sleepTimer.mode === "countdown"
                ? `${t("Timer Tidur")}: ${formatSleepCountdown(sleepTimer.remainingSeconds)}`
                : t("Timer Tidur")}
              onclick={() => window.dispatchEvent(new Event("open-sleep-timer"))}
            >
              <svg
                width="17"
                height="17"
                viewBox="0 0 24 24"
                fill={sleepTimer.mode !== "off" ? "currentColor" : "none"}
                stroke="currentColor"
                stroke-width="1.9"
                stroke-linecap="round"
                stroke-linejoin="round"
                aria-hidden="true"
              >
                <path d="M21 12.79A9 9 0 1 1 11.21 3a7 7 0 0 0 9.79 9.79Z" />
              </svg>
            </button>
          </div>
        </div>

        <div class="mobile-sheet-controls">
          <div class="mobile-sheet-scrubber">
            <input
              aria-label={t("Posisi lagu")}
              type="range"
              min="0"
              max={playback.state?.duration ?? 0}
              step="1"
              value={playback.state?.position ?? 0}
              style={`--range-progress: ${mobileProgress}%`}
              disabled={!playback.state?.duration || playback.loading}
              oninput={(e) =>
                void invoke("seek", { seconds: Number(e.currentTarget.value) }).catch(
                  (err) => {
                    error = errorText(err);
                  },
                )}
            />
            <div class="mobile-sheet-times">
              <span>{clock(playback.state?.position)}</span>
              <span>{clock(playback.state?.duration)}</span>
            </div>
          </div>

          <div class="mobile-sheet-transport">
            <button
              type="button"
              class="icon-button mobile-sheet-aux"
              aria-label={t("Acak antrean")}
              title={t("Acak antrean")}
              disabled={playback.loading}
              onclick={async () => {
                try {
                  await invoke("shuffle_queue");
                  window.dispatchEvent(new Event("queue-changed"));
                  showToast(t("Antrean diacak."));
                } catch (err) {
                  error = errorText(err);
                }
              }}
            >
              <svg
                width="17"
                height="17"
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
              type="button"
              class="icon-button"
              aria-label={t("Lagu sebelumnya")}
              disabled={playback.loading}
              onclick={() =>
                void changePlayback("playback_previous").catch((err) => {
                  error = errorText(err);
                })}
            >
              <Icon name="previous" />
            </button>
            <button
              type="button"
              class="mobile-sheet-play"
              aria-label={playback.state?.paused || playback.state?.position == null
                ? t("Putar")
                : t("Jeda")}
              disabled={playback.loading}
              onclick={async () => {
                try {
                  error = "";
                  const s = playback.state;
                  if (
                    (!s || s.position === null || s.ended || s.error) &&
                    playback.current
                  ) {
                    await playTrack(
                      playback.current.track,
                      playback.current.entry_id,
                    );
                  } else {
                    await invoke("set_paused", { paused: !s?.paused });
                  }
                } catch (err) {
                  error = errorText(err);
                }
              }}
            >
              <Icon
                name={playback.state?.paused || playback.state?.position == null
                  ? "play"
                  : "pause"}
              />
            </button>
            <button
              type="button"
              class="icon-button"
              aria-label={t("Lagu berikutnya")}
              disabled={playback.loading}
              onclick={() =>
                void changePlayback("playback_next").catch((err) => {
                  error = errorText(err);
                })}
            >
              <Icon name="next" />
            </button>
            <button
              type="button"
              class={`icon-button mobile-sheet-aux ${
                playback.state?.repeat && playback.state.repeat !== "off"
                  ? "is-repeat-on"
                  : ""
              }`}
              aria-label={t("Ulang")}
              title={t("Ulang")}
              disabled={playback.loading}
              onclick={async () => {
                const modes: RepeatMode[] = ["off", "once", "song", "queue"];
                const cur = playback.state?.repeat ?? "off";
                const nextMode = modes[(modes.indexOf(cur) + 1) % modes.length];
                try {
                  await invoke("set_playback_options", {
                    repeat: nextMode,
                    autoplay: playback.state?.autoplay ?? true,
                  });
                } catch (err) {
                  error = errorText(err);
                }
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
            </button>
          </div>
        </div>
      </div>

      <aside class="player-sidebar" hidden={!desktop && mobileTab === "player"}>
        {#if desktop}
          <div
            class="player-tabs"
            role="group"
            aria-label={t("Tampilan pemutar")}
          >
            <button
              aria-pressed={tab === "queue"}
              onclick={() => (tab = "queue")}
            >
              <Icon name="queue" />
              {t("Antrean")}
            </button>
            <button
              aria-pressed={tab === "lyrics"}
              onclick={() => (tab = "lyrics")}
            >
              <svg viewBox="0 0 24 24" aria-hidden="true">
                <path
                  d="M12 15a3 3 0 0 0 3-3V6a3 3 0 1 0-6 0v6a3 3 0 0 0 3 3Zm5-3a5 5 0 0 1-10 0M12 17v4M8.5 21h7"
                />
              </svg>
              {t("Lirik")}
            </button>
            <button
              aria-pressed={tab === "comments"}
              onclick={() => (tab = "comments")}
            >
              <svg viewBox="0 0 24 24" aria-hidden="true">
                <path
                  d="M21 15a2 2 0 0 1-2 2H7l-4 4V5a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2z"
                />
              </svg>
              {t("Komentar")}
            </button>
          </div>
        {/if}
        {#if desktop ? tab === "queue" : mobileTab === "queue"}
          <Queue />
        {:else if desktop ? tab === "comments" : mobileTab === "comments"}
          <Comments />
        {:else}
          <Lyrics />
        {/if}
      </aside>
    </div>

    {#if !desktop}
      <nav
        class="mobile-np-tabs"
        aria-label={t("Tampilan pemutar")}
      >
        <button
          type="button"
          aria-pressed={mobileTab === "player"}
          onclick={() => (mobileTab = "player")}
        >
          <svg viewBox="0 0 24 24" aria-hidden="true">
            <circle cx="12" cy="12" r="9" />
            <path d="M10 9l5 3-5 3V9z" fill="currentColor" stroke="none" />
          </svg>
          <span>{t("Pemutar")}</span>
        </button>
        <button
          type="button"
          aria-pressed={mobileTab === "lyrics"}
          onclick={() => (mobileTab = "lyrics")}
        >
          <svg viewBox="0 0 24 24" aria-hidden="true">
            <path
              d="M12 15a3 3 0 0 0 3-3V6a3 3 0 1 0-6 0v6a3 3 0 0 0 3 3Zm5-3a5 5 0 0 1-10 0M12 17v4M8.5 21h7"
            />
          </svg>
          <span>{t("Lirik")}</span>
        </button>
        <button
          type="button"
          aria-pressed={mobileTab === "comments"}
          onclick={() => (mobileTab = "comments")}
        >
          <svg viewBox="0 0 24 24" aria-hidden="true">
            <path
              d="M21 15a2 2 0 0 1-2 2H7l-4 4V5a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2z"
            />
          </svg>
          <span>{t("Komentar")}</span>
        </button>
        <button
          type="button"
          aria-pressed={mobileTab === "queue"}
          onclick={() => (mobileTab = "queue")}
        >
          <Icon name="queue" />
          <span>{t("Antrean")}</span>
        </button>
      </nav>
    {/if}
  </section>
{/if}
