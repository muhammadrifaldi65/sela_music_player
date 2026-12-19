<script lang="ts">
  import { onMount } from "svelte";
  import { invoke } from "@tauri-apps/api/core";
  import { changePlayback, playback, playTrack } from "./playback.svelte";
  import { settingsStore } from "./settings.svelte";
  import {
    ensureFeedbackLoaded,
    feedbackStore,
    submitTrackFeedback,
  } from "./genreDiscovery.svelte";
  import { t } from "./i18n.svelte";
  import Icon from "./Icon.svelte";
  import SelaIcon from "./SelaIcon.svelte";

  let { hidden = false }: { hidden?: boolean } = $props();

  let expanded = $state(false);
  let seekDrag = $state<number | null>(null);
  let smoothPos = $state(0);
  let wave = $state<[number, number, number, number]>([0.24, 0.42, 0.34, 0.22]);
  let offsetY = $state(
    (() => {
      try {
        const raw = Number(localStorage.getItem("sela.androidIslandOffsetY"));
        return Number.isFinite(raw) ? Math.max(-8, Math.min(20, raw)) : 0;
      } catch {
        return 0;
      }
    })(),
  );
  let touchStartY = 0;

  const enabled = $derived(settingsStore.value?.dynamicIsland !== false);
  const track = $derived(
    playback.selected ?? playback.current?.track ?? playback.state?.track ?? null,
  );
  const isLocal = $derived(
    Boolean(
      track && (track.id.startsWith("local:") || track.id.startsWith("content:")),
    ),
  );
  const artwork = $derived(
    track && !isLocal
      ? `https://i.ytimg.com/vi/${track.id}/hqdefault.jpg`
      : "",
  );
  const paused = $derived(
    Boolean(
      !playback.state ||
        playback.state.paused ||
        playback.state.position === null,
    ),
  );
  const duration = $derived(playback.state?.duration ?? 0);
  const displayPos = $derived(seekDrag ?? smoothPos);
  const progressPct = $derived(
    duration > 0 ? Math.min(100, Math.max(0, (displayPos / duration) * 100)) : 0,
  );
  const remaining = $derived(Math.max(0, duration - displayPos));
  const liked = $derived(
    Boolean(track && !isLocal && (feedbackStore.map[track.id] ?? 0) === 1),
  );

  function clock(secs: number) {
    if (!Number.isFinite(secs) || secs < 0) return "0:00";
    const s = Math.floor(secs);
    return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, "0")}`;
  }

  function closeIsland() {
    expanded = false;
  }

  function toggleIsland() {
    if (!track) {
      return;
    }
    expanded = !expanded;
  }

  async function togglePlay(e: MouseEvent) {
    e.stopPropagation();
    try {
      const s = playback.state;
      if (
        (!s || s.position === null || s.ended || s.error) &&
        playback.current
      ) {
        await playTrack(playback.current.track, playback.current.entry_id);
      } else {
        await invoke("set_paused", { paused: !s?.paused });
      }
    } catch {
      // ignore
    }
  }

  function openNowPlaying(e: MouseEvent) {
    e.stopPropagation();
    expanded = false;
    if (!document.body.classList.contains("now-playing-open")) {
      window.dispatchEvent(new Event("toggle-now-playing"));
    }
  }

  async function toggleLike(e: MouseEvent) {
    e.stopPropagation();
    if (!track || isLocal) return;
    try {
      await submitTrackFeedback(track, liked ? 0 : 1);
    } catch {
      // ignore
    }
  }

  // Smooth 60fps progress interpolation ONLY while expanded & playing
  $effect(() => {
    const base = playback.state?.position ?? 0;
    smoothPos = base;
    if (paused || !expanded || !enabled || hidden) return;
    const anchor = performance.now();
    let raf = 0;
    const tick = () => {
      smoothPos = base + (performance.now() - anchor) / 1000;
      raf = requestAnimationFrame(tick);
    };
    raf = requestAnimationFrame(tick);
    return () => cancelAnimationFrame(raf);
  });

  // Auto-close when disabled or hidden
  $effect(() => {
    if (!enabled || hidden) {
      expanded = false;
    }
  });

  onMount(() => {
    ensureFeedbackLoaded();
    let alive = true;
    let phase = 0;

    const vizTimer = window.setInterval(() => {
      if (!alive) return;
      if (!enabled || hidden || document.hidden || paused || !track) {
        if (wave[0] !== 0.22) wave = [0.22, 0.3, 0.28, 0.22];
        return;
      }
      phase += 0.48;
      wave = [
        Math.min(1, 0.28 + 0.64 * Math.abs(Math.sin(phase * 1.15))),
        Math.min(1, 0.34 + 0.62 * Math.abs(Math.sin(phase * 1.48 + 1.1))),
        Math.min(1, 0.3 + 0.66 * Math.abs(Math.sin(phase * 1.72 + 2.2))),
        Math.min(1, 0.24 + 0.6 * Math.abs(Math.sin(phase * 1.25 + 3.4))),
      ];
    }, 95);

    const onOffsetChange = (ev: Event) => {
      const next = (ev as CustomEvent<number>).detail;
      if (typeof next === "number" && Number.isFinite(next)) {
        offsetY = Math.max(-8, Math.min(20, next));
      }
    };
    const onCloseReq = () => {
      expanded = false;
    };
    window.addEventListener("sela-island-offset-changed", onOffsetChange);
    window.addEventListener("close-mobile-island", onCloseReq);

    return () => {
      alive = false;
      clearInterval(vizTimer);
      window.removeEventListener("sela-island-offset-changed", onOffsetChange);
      window.removeEventListener("close-mobile-island", onCloseReq);
    };
  });
</script>

{#if enabled && !hidden}
  {#if expanded}
    <button
      type="button"
      class="m-island-backdrop"
      aria-label={t("Tutup Dynamic Island")}
      onclick={closeIsland}
    ></button>
  {/if}

  <!-- svelte-ignore a11y_no_static_element_interactions -->
  <div
    class={`m-island-anchor ${expanded ? "is-expanded" : "is-compact"} ${paused ? "is-paused" : "is-playing"} ${track ? "has-track" : "is-idle"}`}
    style={`--m-island-offset-y: ${offsetY}px`}
    ontouchstart={(e) => {
      touchStartY = e.touches[0]?.clientY ?? 0;
    }}
    ontouchend={(e) => {
      const endY = e.changedTouches[0]?.clientY ?? touchStartY;
      if (expanded && touchStartY - endY > 28) {
        expanded = false;
      } else if (!expanded && track && endY - touchStartY > 24) {
        expanded = true;
      }
    }}
  >
    <div class="m-island-shell">
      {#if !expanded}
        <button
          type="button"
          class="m-island-compact"
          onclick={toggleIsland}
          aria-expanded={expanded}
          aria-label={track ? `${track.title} · Dynamic Island` : "Sela Dynamic Island"}
        >
          <span class="m-island-wing-left">
            <span class="m-island-mini-art">
              {#if artwork}
                <img src={artwork} alt="" draggable="false" />
              {:else}
                <SelaIcon size={15} />
              {/if}
            </span>
          </span>

          <!-- Physical Center Camera Punch-Hole Cradle (Poco F4 & Android center punch-hole) -->
          <span class="m-island-camera-cradle" aria-hidden="true"></span>

          <span class="m-island-wing-right">
            {#if track}
              <span class="m-island-wave" aria-hidden="true">
                {#each wave as h, idx (idx)}
                  <i style={`--w: ${(h * 100).toFixed(0)}%`}></i>
                {/each}
              </span>
            {:else}
              <span class="m-island-idle-dot" aria-hidden="true"></span>
            {/if}
          </span>
        </button>
      {:else if track}
        <div class="m-island-expanded">
          <!-- Header row flanking the center camera punch-hole -->
          <div class="m-island-exp-top">
            <span class="m-island-brand-pill">
              <SelaIcon size={12} />
              <span>Sela</span>
            </span>

            <span class="m-island-camera-cradle" aria-hidden="true"></span>

            <div class="m-island-exp-top-right">
              <span class="m-island-wave" aria-hidden="true">
                {#each wave as h, idx (idx)}
                  <i style={`--w: ${(h * 100).toFixed(0)}%`}></i>
                {/each}
              </span>
              <button
                type="button"
                class="m-island-close-btn"
                aria-label={t("Tutup")}
                onclick={closeIsland}
              >
                <svg width="11" height="11" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.6" stroke-linecap="round" aria-hidden="true">
                  <path d="M18 6 6 18M6 6l12 12" />
                </svg>
              </button>
            </div>
          </div>

          <!-- Track Info Row -->
          <div class="m-island-exp-hero">
            <button
              type="button"
              class="m-island-exp-art"
              onclick={openNowPlaying}
              aria-label={t("Sedang diputar")}
            >
              {#if artwork}
                <img src={artwork} alt="" draggable="false" />
              {:else}
                <SelaIcon size={28} />
              {/if}
            </button>

            <button
              type="button"
              class="m-island-exp-meta"
              onclick={openNowPlaying}
            >
              <strong>{track.title}</strong>
              <span>{track.channel ?? "Sela"}</span>
            </button>

            {#if !isLocal}
              <button
                type="button"
                class={`m-island-like ${liked ? "is-liked" : ""}`}
                aria-pressed={liked}
                aria-label={liked ? t("Hapus suka") : t("Sukai lagu ini")}
                onclick={(e) => void toggleLike(e)}
              >
                <svg width="16" height="16" viewBox="0 0 24 24" fill={liked ? "currentColor" : "none"} stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                  <path d="M19 14c1.49-1.46 3-3.21 3-5.5A5.5 5.5 0 0 0 16.5 3c-1.76 0-3 .5-4.5 2-1.5-1.5-2.74-2-4.5-2A5.5 5.5 0 0 0 2 8.5c0 2.3 1.5 4.05 3 5.5l7 7Z" />
                </svg>
              </button>
            {/if}
          </div>

          <!-- Scrubber -->
          <div class="m-island-scrubber">
            <span>{clock(displayPos)}</span>
            <input
              type="range"
              aria-label={t("Posisi lagu")}
              min="0"
              max={duration || 1}
              step="0.5"
              value={displayPos}
              style={`--p: ${progressPct}%`}
              disabled={!duration}
              oninput={(e) => {
                seekDrag = Number(e.currentTarget.value);
              }}
              onchange={(e) => {
                const target = Number(e.currentTarget.value);
                seekDrag = null;
                void invoke("seek", { seconds: target }).catch(() => {});
              }}
            />
            <span>-{clock(remaining)}</span>
          </div>

          <!-- Transport Controls -->
          <div class="m-island-controls">
            <button
              type="button"
              class="m-island-ctrl"
              aria-label={t("Lagu sebelumnya")}
              onclick={(e) => {
                e.stopPropagation();
                void changePlayback("playback_previous").catch(() => {});
              }}
            >
              <Icon name="previous" />
            </button>

            <button
              type="button"
              class="m-island-play"
              aria-label={paused ? t("Putar") : t("Jeda")}
              onclick={(e) => void togglePlay(e)}
            >
              <Icon name={paused ? "play" : "pause"} />
            </button>

            <button
              type="button"
              class="m-island-ctrl"
              aria-label={t("Lagu berikutnya")}
              onclick={(e) => {
                e.stopPropagation();
                void changePlayback("playback_next").catch(() => {});
              }}
            >
              <Icon name="next" />
            </button>

            <button
              type="button"
              class="m-island-open-pill"
              onclick={openNowPlaying}
            >
              {t("Pemutar")}
            </button>
          </div>
        </div>
      {/if}
    </div>
  </div>
{/if}

<style>
  .m-island-backdrop {
    position: fixed;
    inset: 0;
    z-index: 58;
    border: 0;
    padding: 0;
    background: rgba(0, 0, 0, 0.36);
    backdrop-filter: blur(4px);
    -webkit-backdrop-filter: blur(4px);
    animation: m-island-fade 220ms ease both;
  }

  .m-island-anchor {
    position: fixed;
    top: calc(var(--sela-cutout-top, 6px) + var(--m-island-offset-y, 0px));
    left: 50%;
    transform: translateX(-50%);
    z-index: 60;
    pointer-events: auto;
    user-select: none;
    -webkit-user-select: none;
    -webkit-tap-highlight-color: transparent;
    touch-action: manipulation;
  }

  .m-island-shell {
    background: #000000;
    color: #ffffff;
    border: 1px solid rgba(255, 255, 255, 0.09);
    box-shadow:
      0 10px 28px rgba(0, 0, 0, 0.65),
      inset 0 0.5px 0 rgba(255, 255, 255, 0.14);
    overflow: hidden;
    will-change: width, height, border-radius, transform;
    transition:
      width 420ms cubic-bezier(0.22, 1.12, 0.36, 1),
      height 420ms cubic-bezier(0.22, 1.12, 0.36, 1),
      border-radius 420ms cubic-bezier(0.22, 1.12, 0.36, 1),
      box-shadow 320ms ease,
      transform 200ms cubic-bezier(0.22, 1, 0.36, 1);
  }

  .m-island-anchor.is-compact .m-island-shell {
    width: calc(var(--sela-cutout-width, 28px) + 96px);
    height: max(32px, calc(var(--sela-cutout-height, 26px) + 6px));
    border-radius: 9999px;
  }

  .m-island-anchor.is-compact.is-idle .m-island-shell {
    width: calc(var(--sela-cutout-width, 28px) + 68px);
  }

  .m-island-anchor.is-compact:active .m-island-shell {
    transform: scale(0.95);
  }

  .m-island-anchor.is-expanded .m-island-shell {
    width: min(calc(100vw - 24px), 368px);
    height: calc(184px + var(--sela-cutout-height, 26px));
    border-radius: 30px;
    border-color: rgba(255, 255, 255, 0.14);
    box-shadow:
      0 24px 60px rgba(0, 0, 0, 0.85),
      0 0 0 1px rgba(255, 255, 255, 0.06),
      inset 0 1px 0 rgba(255, 255, 255, 0.14);
  }

  .m-island-compact {
    width: 100%;
    height: 100%;
    padding: 0 10px;
    border: 0;
    background: transparent;
    color: #ffffff;
    display: grid;
    grid-template-columns: 1fr auto 1fr;
    align-items: center;
    cursor: pointer;
    min-height: 0;
  }

  .m-island-wing-left {
    display: inline-flex;
    align-items: center;
    justify-content: flex-start;
  }

  .m-island-wing-right {
    display: inline-flex;
    align-items: center;
    justify-content: flex-end;
  }

  /* Dedicated dark dead-zone so center camera punch-hole never covers art or waveform */
  .m-island-camera-cradle {
    display: block;
    width: max(30px, calc(var(--sela-cutout-width, 26px) + 10px));
    height: var(--sela-cutout-height, 26px);
    flex-shrink: 0;
  }

  .m-island-mini-art {
    width: 22px;
    height: 22px;
    border-radius: 50%;
    overflow: hidden;
    background: #14151a;
    display: grid;
    place-items: center;
    flex-shrink: 0;
  }

  .m-island-mini-art img {
    width: 100%;
    height: 100%;
    object-fit: cover;
    transform: scale(1.38);
  }

  .m-island-idle-dot {
    width: 6px;
    height: 6px;
    border-radius: 50%;
    background: var(--accent, #a8c9f5);
    opacity: 0.72;
  }

  .m-island-wave {
    display: inline-flex;
    align-items: center;
    gap: 2.2px;
    height: 13px;
    flex-shrink: 0;
  }

  .m-island-wave i {
    display: block;
    width: 2.2px;
    height: var(--w, 30%);
    min-height: 3px;
    border-radius: 9999px;
    background: linear-gradient(180deg, #ffffff, var(--accent, #a8c9f5));
    transition: height 110ms ease-out;
  }

  .m-island-anchor.is-paused .m-island-wave i {
    background: rgba(255, 255, 255, 0.34);
  }

  /* Expanded OLED Island */
  .m-island-expanded {
    width: 100%;
    height: 100%;
    padding: 8px 16px 14px;
    box-sizing: border-box;
    display: flex;
    flex-direction: column;
    justify-content: space-between;
    gap: 10px;
    animation: m-island-pop 280ms cubic-bezier(0.22, 1, 0.36, 1) both;
  }

  .m-island-exp-top {
    display: grid;
    grid-template-columns: 1fr auto 1fr;
    align-items: center;
    min-height: var(--sela-cutout-height, 26px);
  }

  .m-island-brand-pill {
    justify-self: start;
    display: inline-flex;
    align-items: center;
    gap: 5px;
    padding: 3px 9px;
    border-radius: 9999px;
    background: rgba(255, 255, 255, 0.11);
    font-size: 11px;
    font-weight: 600;
    color: rgba(255, 255, 255, 0.92);
  }

  .m-island-exp-top-right {
    justify-self: end;
    display: inline-flex;
    align-items: center;
    gap: 8px;
  }

  .m-island-close-btn {
    width: 22px;
    height: 22px;
    min-width: 22px;
    min-height: 22px;
    padding: 0;
    border: 0;
    border-radius: 50%;
    background: rgba(255, 255, 255, 0.12);
    color: rgba(255, 255, 255, 0.8);
    display: grid;
    place-items: center;
  }

  .m-island-exp-hero {
    display: flex;
    align-items: center;
    gap: 12px;
    min-width: 0;
  }

  .m-island-exp-art {
    width: 52px;
    height: 52px;
    padding: 0;
    border: 0;
    border-radius: 13px;
    overflow: hidden;
    background: #14151a;
    flex-shrink: 0;
    display: grid;
    place-items: center;
  }

  .m-island-exp-art img {
    width: 100%;
    height: 100%;
    object-fit: cover;
    transform: scale(1.36);
  }

  .m-island-exp-meta {
    flex: 1;
    min-width: 0;
    padding: 0;
    border: 0;
    background: transparent;
    text-align: left;
    display: grid;
    gap: 2px;
  }

  .m-island-exp-meta strong {
    font-family: var(--font-headline);
    font-size: 14.5px;
    font-weight: 700;
    color: #ffffff;
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
  }

  .m-island-exp-meta span {
    font-size: 12px;
    color: rgba(255, 255, 255, 0.58);
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
  }

  .m-island-like {
    width: 34px;
    height: 34px;
    min-width: 34px;
    min-height: 34px;
    padding: 0;
    border: 0;
    border-radius: 50%;
    background: rgba(255, 255, 255, 0.08);
    color: rgba(255, 255, 255, 0.72);
    display: grid;
    place-items: center;
    flex-shrink: 0;
  }

  .m-island-like.is-liked {
    background: rgba(250, 45, 72, 0.22);
    color: #ff4d6d;
  }

  .m-island-scrubber {
    display: grid;
    grid-template-columns: auto minmax(0, 1fr) auto;
    align-items: center;
    gap: 8px;
  }

  .m-island-scrubber span {
    font-family: "Red Hat Mono", monospace;
    font-size: 10.5px;
    color: rgba(255, 255, 255, 0.52);
  }

  .m-island-scrubber input[type="range"] {
    width: 100%;
    height: 4px;
    margin: 0;
    padding: 0;
    appearance: none;
    -webkit-appearance: none;
    border-radius: 9999px;
    background: linear-gradient(
      to right,
      #ffffff 0%,
      #ffffff var(--p, 0%),
      rgba(255, 255, 255, 0.2) var(--p, 0%),
      rgba(255, 255, 255, 0.2) 100%
    );
  }

  .m-island-scrubber input[type="range"]::-webkit-slider-thumb {
    -webkit-appearance: none;
    width: 12px;
    height: 12px;
    border-radius: 50%;
    background: #ffffff;
  }

  .m-island-controls {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 8px;
  }

  .m-island-ctrl {
    width: 38px;
    height: 38px;
    min-width: 38px;
    min-height: 38px;
    padding: 0;
    border: 0;
    border-radius: 50%;
    background: rgba(255, 255, 255, 0.08);
    color: #ffffff;
    display: grid;
    place-items: center;
  }

  .m-island-play {
    width: 44px;
    height: 44px;
    min-width: 44px;
    min-height: 44px;
    padding: 0;
    border: 0;
    border-radius: 50%;
    background: #ffffff;
    color: #000000;
    display: grid;
    place-items: center;
  }

  .m-island-open-pill {
    margin-left: auto;
    height: 34px;
    min-height: 34px;
    padding: 0 13px;
    border: 0;
    border-radius: 9999px;
    background: rgba(255, 255, 255, 0.14);
    color: #ffffff;
    font-size: 12px;
    font-weight: 600;
  }

  .m-island-ctrl:active,
  .m-island-play:active,
  .m-island-like:active,
  .m-island-open-pill:active,
  .m-island-close-btn:active {
    transform: scale(0.9);
  }

  @keyframes m-island-fade {
    from {
      opacity: 0;
    }
    to {
      opacity: 1;
    }
  }

  @keyframes m-island-pop {
    from {
      opacity: 0;
      transform: translateY(-6px) scale(0.96);
    }
    to {
      opacity: 1;
      transform: translateY(0) scale(1);
    }
  }
</style>
