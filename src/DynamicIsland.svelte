<script lang="ts">
  import { onMount } from "svelte";
  import { invoke } from "@tauri-apps/api/core";
  import type { PlaybackState } from "./playback.svelte";
  import Icon from "./Icon.svelte";
  import SelaIcon from "./SelaIcon.svelte";

  type AudioVizLevel = {
    energy: number;
    bass: number;
    treble: number;
    left: number;
    right: number;
    peak: number;
  };

  const initialPinned = (() => {
    try {
      return localStorage.getItem("sela.notchPinned") === "1";
    } catch {
      return false;
    }
  })();

  let pbState = $state<PlaybackState | null>(null);
  let pinned = $state(initialPinned);
  let expanded = $state(initialPinned);
  let seekDrag = $state<number | null>(null);
  let smoothPos = $state(0);
  let wave = $state<[number, number, number, number]>([0.25, 0.45, 0.35, 0.2]);
  let now = $state(new Date());
  let collapseTimer: number | undefined;
  let shrinkWinTimer: number | undefined;
  let dragging = false;

  const track = $derived(pbState?.track ?? null);
  const isLocal = $derived(
    Boolean(track && (track.id.startsWith("local:") || track.id.startsWith("content:"))),
  );
  const artwork = $derived(
    track && !isLocal ? `https://i.ytimg.com/vi/${track.id}/hqdefault.jpg` : "",
  );
  const paused = $derived(Boolean(!pbState || pbState.paused || pbState.position === null));
  const duration = $derived(pbState?.duration ?? 0);
  const displayPos = $derived(seekDrag ?? smoothPos);
  const progressPct = $derived(
    duration > 0 ? Math.min(100, Math.max(0, (displayPos / duration) * 100)) : 0,
  );
  const remaining = $derived(Math.max(0, duration - displayPos));

  const monthLabel = $derived(
    now.toLocaleDateString("en-US", { month: "short" }),
  );
  const timeLabel = $derived(
    now.toLocaleTimeString([], { hour: "2-digit", minute: "2-digit", hour12: false }),
  );
  const calendarDays = $derived.by(() => {
    const items: { dayName: string; dateNum: string; isToday: boolean }[] = [];
    for (let offset = -1; offset <= 2; offset++) {
      const d = new Date(now);
      d.setDate(now.getDate() + offset);
      items.push({
        dayName: d
          .toLocaleDateString("en-US", { weekday: "short" })
          .toUpperCase()
          .slice(0, offset === 0 ? 3 : 1),
        dateNum: String(d.getDate()).padStart(2, "0"),
        isToday: offset === 0,
      });
    }
    return items;
  });

  function clock(secs: number) {
    if (!Number.isFinite(secs) || secs < 0) return "0:00";
    const s = Math.floor(secs);
    return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, "0")}`;
  }

  function collapseNow() {
    clearTimeout(collapseTimer);
    clearTimeout(shrinkWinTimer);
    expanded = false;
    shrinkWinTimer = window.setTimeout(() => {
      if (!expanded && !pinned) {
        void invoke("set_island_expanded", { expanded: false }).catch(() => {});
      }
    }, 350);
  }

  function togglePinned(e: MouseEvent) {
    e.stopPropagation();
    const next = !pinned;
    pinned = next;
    try {
      localStorage.setItem("sela.notchPinned", next ? "1" : "0");
    } catch {
      // ignore
    }
    void invoke("set_island_pinned", { pinned: next }).catch(() => {});
    if (next) {
      clearTimeout(collapseTimer);
      clearTimeout(shrinkWinTimer);
      expanded = true;
    } else {
      collapseNow();
    }
  }

  function expandIsland() {
    clearTimeout(collapseTimer);
    clearTimeout(shrinkWinTimer);
    if (expanded) return;
    void invoke("set_island_expanded", { expanded: true }).catch(() => {});
    expanded = true;
  }

  function scheduleCollapse() {
    clearTimeout(collapseTimer);
    if (dragging || pinned) return;
    collapseTimer = window.setTimeout(() => {
      if (dragging || pinned) return;
      collapseNow();
    }, 200);
  }

  async function togglePlay(e: MouseEvent) {
    e.stopPropagation();
    try {
      await invoke("set_paused", { paused: !paused });
      const next = await invoke<PlaybackState>("playback_state");
      pbState = next;
    } catch {
      // ignore
    }
  }

  async function skip(cmd: "playback_previous" | "playback_next", e: MouseEvent) {
    e.stopPropagation();
    try {
      await invoke(cmd);
      const next = await invoke<PlaybackState>("playback_state");
      pbState = next;
    } catch {
      // ignore
    }
  }

  async function restoreMain(e?: MouseEvent) {
    e?.stopPropagation();
    expanded = false;
    await invoke("restore_from_island").catch(() => {});
  }

  async function dismiss(e: MouseEvent) {
    e.stopPropagation();
    expanded = false;
    await invoke("dismiss_island").catch(() => {});
  }

  function handleCompactClick(e: MouseEvent) {
    e.stopPropagation();
    if (!expanded) {
      expandIsland();
    } else {
      void restoreMain(e);
    }
  }

  function handleCompactDblClick(e: MouseEvent) {
    e.stopPropagation();
    void restoreMain(e);
  }

  let pageVisible = $state(!document.hidden);

  // Smooth 60fps clock interpolation ONLY when expanded, playing, and visible
  $effect(() => {
    const base = pbState?.position ?? 0;
    smoothPos = base;
    if (paused || !expanded || !pageVisible) return;
    const anchor = performance.now();
    let raf = 0;
    const tick = () => {
      smoothPos = base + (performance.now() - anchor) / 1000;
      raf = requestAnimationFrame(tick);
    };
    raf = requestAnimationFrame(tick);
    return () => cancelAnimationFrame(raf);
  });

  onMount(() => {
    document.documentElement.classList.add("island-mode");
    document.body.classList.add("island-mode");

    let alive = true;
    let phase = 0;

    const onVisibility = () => {
      pageVisible = !document.hidden;
      if (pageVisible) pollState();
    };
    document.addEventListener("visibilitychange", onVisibility);

    const pollState = () => {
      if (document.hidden) return;
      void invoke<PlaybackState>("playback_state")
        .then((next) => {
          if (alive) pbState = next;
        })
        .catch(() => {});
    };
    pollState();
    const stateTimer = window.setInterval(pollState, 650);
    const clockTimer = window.setInterval(() => {
      if (alive && !document.hidden) now = new Date();
    }, 15000);

    const vizTimer = window.setInterval(() => {
      if (!alive || document.hidden) return;
      if (paused) {
        if (wave[0] !== 0.22) wave = [0.22, 0.28, 0.28, 0.22];
        return;
      }
      phase += 0.55;
      void invoke<AudioVizLevel>("audio_visualizer_level")
        .then((lvl) => {
          if (!alive) return;
          const e = Math.max(0.18, lvl.energy);
          const b = Math.max(0.15, lvl.bass);
          const t = Math.max(0.15, lvl.treble);
          wave = [
            Math.min(1, 0.22 + b * 0.78 * (0.65 + 0.35 * Math.sin(phase * 1.1))),
            Math.min(1, 0.28 + e * 0.82 * (0.65 + 0.35 * Math.sin(phase * 1.5 + 1.2))),
            Math.min(1, 0.26 + (e * 0.6 + t * 0.5) * (0.65 + 0.35 * Math.sin(phase * 1.8 + 2.4))),
            Math.min(1, 0.2 + t * 0.78 * (0.65 + 0.35 * Math.sin(phase * 1.3 + 3.6))),
          ];
        })
        .catch(() => {});
    }, 95);

    const onBlur = () => {
      if (!dragging && !pinned) scheduleCollapse();
    };
    const onStorage = (ev: StorageEvent) => {
      if (ev.key === "sela.notchPinned") {
        const next = ev.newValue === "1";
        pinned = next;
        if (next) {
          expandIsland();
        } else {
          collapseNow();
        }
      }
    };
    if (pinned) {
      void invoke("set_island_pinned", { pinned: true }).catch(() => {});
    }
    window.addEventListener("blur", onBlur);
    window.addEventListener("storage", onStorage);

    return () => {
      alive = false;
      clearTimeout(collapseTimer);
      clearTimeout(shrinkWinTimer);
      clearInterval(stateTimer);
      clearInterval(clockTimer);
      clearInterval(vizTimer);
      document.removeEventListener("visibilitychange", onVisibility);
      window.removeEventListener("blur", onBlur);
      window.removeEventListener("storage", onStorage);
    };
  });
</script>

<!-- svelte-ignore a11y_no_static_element_interactions -->
<div class="notch-host">
  <div
    class={`notch-wrap ${expanded ? "is-expanded" : "is-compact"} ${paused ? "is-paused" : "is-playing"}`}
    onmouseenter={expandIsland}
    onmouseleave={scheduleCollapse}
  >
    <!-- Left concave corner ear (blends seamlessly into top screen bezel) -->
    <svg class="notch-ear notch-ear-left" width="16" height="16" viewBox="0 0 16 16" aria-hidden="true">
      <path d="M16 0H0C8.83656 0 16 7.16344 16 16V0Z" fill="#000000" />
    </svg>

    <div class="notch-shell">
      <!-- Compact Flush Top-Edge Notch (stays mounted for zero-glitch crossfade) -->
      <button
        type="button"
        class={`notch-compact-btn ${expanded ? "is-hidden" : "is-shown"}`}
        tabindex={expanded ? -1 : 0}
        aria-hidden={expanded}
        onclick={handleCompactClick}
        ondblclick={handleCompactDblClick}
        aria-label="Perluas Dynamic Island atau klik ganda untuk buka Sela"
      >
        <span class="notch-mini-art">
          {#if artwork}
            <img src={artwork} alt="" draggable="false" />
          {:else}
            <SelaIcon size={16} />
          {/if}
        </span>

        <span class="notch-mini-title">
          {track?.title ?? "Sela"}
        </span>

        <span class="notch-wave" aria-hidden="true">
          {#each wave as h, idx (idx)}
            <i style={`--w: ${(h * 100).toFixed(0)}%`}></i>
          {/each}
        </span>
      </button>

      <!-- Expanded macOS Nook-style Horizontal Notch -->
      <div
        class={`notch-expanded ${expanded ? "is-shown" : "is-hidden"}`}
        aria-hidden={!expanded}
      >
          <!-- Top Mini Bar -->
          <div class="notch-topbar">
            <div class="notch-tabs">
              <span class="notch-pill-tab is-active">
                <SelaIcon size={13} />
                <span>Sela</span>
              </span>
              <span class="notch-clock-chip">{timeLabel}</span>
            </div>

            <div class="notch-top-right">
              <span class="notch-wave" aria-hidden="true">
                {#each wave as h, idx (idx)}
                  <i style={`--w: ${(h * 100).toFixed(0)}%`}></i>
                {/each}
              </span>
              <button
                type="button"
                class={`notch-icon-btn ${pinned ? "is-pinned" : ""}`}
                aria-pressed={pinned}
                aria-label={pinned ? "Buka kunci ukuran notch" : "Kunci selalu besar"}
                title={pinned ? "Mode Selalu Besar (klik untuk kembali ke kecil/hover)" : "Kunci Selalu Besar"}
                onclick={togglePinned}
              >
                <svg width="11" height="11" viewBox="0 0 24 24" fill={pinned ? "currentColor" : "none"} stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                  <path d="M12 17v5M9 10.76a2 2 0 0 1-1.11 1.79l-1.78.9A2 2 0 0 0 5 15.24V16h14v-.76a2 2 0 0 0-1.11-1.79l-1.78-.9A2 2 0 0 1 15 10.76V7a1 1 0 0 1 1-1 2 2 0 0 0 0-4H8a2 2 0 0 0 0 4 1 1 0 0 1 1 1Z" />
                </svg>
              </button>
              <button
                type="button"
                class="notch-icon-btn"
                aria-label="Sembunyikan Notch"
                title="Sembunyikan"
                onclick={(e) => void dismiss(e)}
              >
                <svg width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" aria-hidden="true">
                  <path d="M18 6 6 18M6 6l12 12" />
                </svg>
              </button>
            </div>
          </div>

          <!-- 3-Column Horizontal Content (Art + Controls | Calendar | Action Circle) -->
          <div class="notch-content">
            <!-- Left: Artwork + Corner Sela Badge -->
            <button
              type="button"
              class="notch-art-wrap"
              title="Buka Sela"
              onclick={(e) => void restoreMain(e)}
            >
              <span class="notch-art-box">
                {#if artwork}
                  <img src={artwork} alt={track?.title ?? "Sela"} draggable="false" />
                {:else}
                  <SelaIcon size={34} />
                {/if}
              </span>
              <span class="notch-corner-badge" aria-hidden="true">
                <SelaIcon size={13} />
              </span>
            </button>

            <!-- Center-Left: Title, Artist, Inline Controls & Scrubber -->
            <div class="notch-player-col">
              <button
                type="button"
                class="notch-meta"
                title="Buka Sela"
                onclick={(e) => void restoreMain(e)}
              >
                <strong>{track?.title ?? "Sela Music"}</strong>
                <span>{track?.channel ?? (paused ? "Dijeda" : "Sedang diputar")}</span>
              </button>

              <div class="notch-controls">
                <button
                  type="button"
                  class="notch-ctrl"
                  aria-label="Lagu sebelumnya"
                  onclick={(e) => void skip("playback_previous", e)}
                >
                  <Icon name="previous" />
                </button>
                <button
                  type="button"
                  class="notch-ctrl notch-play"
                  aria-label={paused ? "Putar" : "Jeda"}
                  onclick={(e) => void togglePlay(e)}
                >
                  <Icon name={paused ? "play" : "pause"} />
                </button>
                <button
                  type="button"
                  class="notch-ctrl"
                  aria-label="Lagu berikutnya"
                  onclick={(e) => void skip("playback_next", e)}
                >
                  <Icon name="next" />
                </button>
              </div>

              <div class="notch-scrubber-row">
                <span class="notch-time">{clock(displayPos)}</span>
                <input
                  type="range"
                  class="notch-range"
                  aria-label="Posisi lagu"
                  min="0"
                  max={duration || 1}
                  step="0.5"
                  value={displayPos}
                  style={`--p: ${progressPct}%`}
                  disabled={!duration}
                  onpointerdown={() => {
                    dragging = true;
                    clearTimeout(collapseTimer);
                  }}
                  oninput={(e) => {
                    seekDrag = Number(e.currentTarget.value);
                  }}
                  onchange={(e) => {
                    const target = Number(e.currentTarget.value);
                    seekDrag = null;
                    dragging = false;
                    void invoke("seek", { seconds: target }).catch(() => {});
                  }}
                  onpointerup={() => {
                    dragging = false;
                  }}
                />
                <span class="notch-time">-{clock(remaining)}</span>
              </div>
            </div>

            <!-- Center-Right: Live Mini Calendar Strip (like Nook!) -->
            <div class="notch-cal-col">
              <div class="notch-cal-strip">
                <span class="notch-cal-month">{monthLabel}</span>
                {#each calendarDays as day (day.dateNum)}
                  <div class={`notch-cal-day ${day.isToday ? "is-today" : ""}`}>
                    <small>{day.dayName}</small>
                    <b>{day.dateNum}</b>
                  </div>
                {/each}
              </div>
              <div class="notch-cal-sub">
                <svg width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                  <path d="M9 18V5l12-2v13" />
                  <circle cx="6" cy="18" r="3" />
                  <circle cx="18" cy="16" r="3" />
                </svg>
                <span>{paused ? "Paused" : "Now Playing"}</span>
              </div>
            </div>

            <!-- Far Right: Circular Open Sela Action Button (like Mirror circle!) -->
            <button
              type="button"
              class="notch-circle-action"
              title="Buka Sela"
              onclick={(e) => void restoreMain(e)}
            >
              <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                <path d="M15 3h6v6M9 21H3v-6M21 3l-7 7M3 21l7-7" />
              </svg>
              <span>Buka</span>
            </button>
          </div>
      </div>
    </div>

    <!-- Right concave corner ear (blends seamlessly into top screen bezel) -->
    <svg class="notch-ear notch-ear-right" width="16" height="16" viewBox="0 0 16 16" aria-hidden="true">
      <path d="M0 0H16C7.16344 0 0 7.16344 0 16V0Z" fill="#000000" />
    </svg>
  </div>
</div>

<style>
  :global(html.island-mode),
  :global(body.island-mode),
  :global(body.island-mode #root) {
    background: transparent !important;
    margin: 0;
    padding: 0;
    width: 100%;
    height: 100%;
    overflow: hidden;
    user-select: none;
    -webkit-user-select: none;
  }

  :global(body.island-mode)::before,
  :global(body.island-mode)::after {
    display: none !important;
    content: none !important;
  }

  .notch-host {
    width: 100%;
    height: 100%;
    display: flex;
    align-items: flex-start;
    justify-content: center;
    padding: 0;
    background: transparent;
    pointer-events: none;
  }

  .notch-wrap {
    display: flex;
    align-items: flex-start;
    justify-content: center;
    pointer-events: auto;
  }

  .notch-ear {
    display: block;
    flex-shrink: 0;
    pointer-events: none;
  }

  .notch-shell {
    position: relative;
    background: #000000;
    color: #ffffff;
    box-shadow: none;
    overflow: hidden;
    will-change: width, height, border-radius, transform;
    transition:
      width 300ms cubic-bezier(0.22, 1, 0.36, 1),
      height 300ms cubic-bezier(0.22, 1, 0.36, 1),
      border-radius 300ms cubic-bezier(0.22, 1, 0.36, 1),
      transform 160ms cubic-bezier(0.22, 1, 0.36, 1);
  }

  .notch-wrap.is-compact:active .notch-shell {
    transform: scale(0.97);
  }

  .notch-wrap.is-compact .notch-shell {
    width: 288px;
    height: 42px;
    border-radius: 0 0 20px 20px;
  }

  .notch-wrap.is-expanded .notch-shell {
    width: 560px;
    height: 170px;
    border-radius: 0 0 28px 28px;
  }

  /* Compact Flush Notch */
  .notch-compact-btn {
    position: absolute;
    inset: 0;
    width: 288px;
    height: 42px;
    margin: 0 auto;
    padding: 0 16px 2px 12px;
    border: 0;
    background: transparent;
    color: #ffffff;
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 10px;
    cursor: pointer;
    min-height: 0;
    transition: opacity 180ms ease, transform 220ms cubic-bezier(0.22, 1, 0.36, 1);
  }

  .notch-compact-btn.is-hidden {
    opacity: 0;
    pointer-events: none;
    transform: scale(0.94);
  }

  .notch-compact-btn.is-shown {
    opacity: 1;
    pointer-events: auto;
    transform: scale(1);
    transition-delay: 80ms;
  }

  .notch-mini-art {
    width: 26px;
    height: 26px;
    border-radius: 7px;
    overflow: hidden;
    flex-shrink: 0;
    background: #141418;
    display: grid;
    place-items: center;
  }

  .notch-mini-art img {
    width: 100%;
    height: 100%;
    object-fit: cover;
    transform: scale(1.36);
  }

  .notch-mini-title {
    flex: 1;
    min-width: 0;
    text-align: left;
    font-size: 12.5px;
    font-weight: 600;
    letter-spacing: -0.01em;
    color: rgba(255, 255, 255, 0.94);
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
  }

  /* Live 4-Bar Audio Waveform */
  .notch-wave {
    display: inline-flex;
    align-items: center;
    gap: 2.8px;
    height: 15px;
    flex-shrink: 0;
  }

  .notch-wave i {
    display: block;
    width: 2.6px;
    height: var(--w, 30%);
    min-height: 3px;
    border-radius: 9999px;
    background: linear-gradient(180deg, #93c5fd, #60a5fa);
    transition: height 110ms ease-out;
  }

  .notch-wrap.is-paused .notch-wave i {
    background: rgba(255, 255, 255, 0.32);
  }

  /* Expanded Nook-Style Horizontal Notch */
  .notch-expanded {
    position: absolute;
    inset: 0;
    width: 560px;
    height: 170px;
    padding: 10px 18px 16px;
    box-sizing: border-box;
    display: flex;
    flex-direction: column;
    justify-content: space-between;
    gap: 10px;
    transition: opacity 160ms ease, transform 240ms cubic-bezier(0.22, 1, 0.36, 1);
  }

  .notch-expanded.is-hidden {
    opacity: 0;
    pointer-events: none;
    transform: translateY(-6px) scale(0.96);
  }

  .notch-expanded.is-shown {
    opacity: 1;
    pointer-events: auto;
    transform: translateY(0) scale(1);
    transition-delay: 70ms;
  }

  .notch-topbar {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 10px;
  }

  .notch-tabs {
    display: inline-flex;
    align-items: center;
    gap: 8px;
  }

  .notch-pill-tab {
    display: inline-flex;
    align-items: center;
    gap: 5px;
    padding: 3px 10px;
    border-radius: 9999px;
    background: rgba(255, 255, 255, 0.14);
    color: #ffffff;
    font-size: 11.5px;
    font-weight: 600;
  }

  .notch-clock-chip {
    font-family: "Red Hat Mono", monospace;
    font-size: 11px;
    font-weight: 500;
    color: rgba(255, 255, 255, 0.5);
  }

  .notch-top-right {
    display: inline-flex;
    align-items: center;
    gap: 10px;
  }

  .notch-icon-btn {
    width: 22px;
    height: 22px;
    min-width: 22px;
    min-height: 22px;
    padding: 0;
    border: 0;
    border-radius: 50%;
    background: rgba(255, 255, 255, 0.09);
    color: rgba(255, 255, 255, 0.65);
    display: grid;
    place-items: center;
    cursor: pointer;
    transition: background 150ms ease, color 150ms ease;
  }

  .notch-icon-btn:hover {
    background: rgba(255, 255, 255, 0.2);
    color: #ffffff;
  }

  .notch-icon-btn.is-pinned {
    background: rgba(59, 130, 246, 0.28);
    color: #60a5fa;
  }

  /* 3-Column Horizontal Content */
  .notch-content {
    flex: 1;
    display: grid;
    grid-template-columns: 84px minmax(0, 1.35fr) auto 72px;
    align-items: center;
    gap: 14px;
    min-width: 0;
  }

  .notch-art-wrap {
    position: relative;
    width: 84px;
    height: 84px;
    padding: 0;
    border: 0;
    background: transparent;
    cursor: pointer;
    flex-shrink: 0;
    transition: transform 160ms ease;
  }

  .notch-art-wrap:hover {
    transform: scale(1.03);
  }

  .notch-art-box {
    display: grid;
    place-items: center;
    width: 100%;
    height: 100%;
    border-radius: 16px;
    overflow: hidden;
    background: #141418;
  }

  .notch-art-box img {
    width: 100%;
    height: 100%;
    object-fit: cover;
    transform: scale(1.36);
  }

  .notch-corner-badge {
    position: absolute;
    right: -4px;
    bottom: -4px;
    width: 24px;
    height: 24px;
    border-radius: 50%;
    background: #101218;
    border: 2px solid #000000;
    display: grid;
    place-items: center;
  }

  .notch-player-col {
    min-width: 0;
    display: flex;
    flex-direction: column;
    gap: 6px;
  }

  .notch-meta {
    padding: 0;
    border: 0;
    background: transparent;
    text-align: left;
    display: grid;
    gap: 2px;
    cursor: pointer;
    min-height: 0;
  }

  .notch-meta strong {
    font-family: var(--font-headline);
    font-size: 13.5px;
    font-weight: 700;
    line-height: 1.22;
    color: #ffffff;
    display: -webkit-box;
    -webkit-line-clamp: 2;
    line-clamp: 2;
    -webkit-box-orient: vertical;
    overflow: hidden;
  }

  .notch-meta span {
    font-size: 11.5px;
    font-weight: 500;
    color: rgba(255, 255, 255, 0.55);
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
  }

  .notch-controls {
    display: inline-flex;
    align-items: center;
    gap: 10px;
    margin-top: 1px;
  }

  .notch-ctrl {
    width: 26px;
    height: 26px;
    min-width: 26px;
    min-height: 26px;
    padding: 0;
    border: 0;
    border-radius: 50%;
    background: transparent;
    color: #ffffff;
    display: grid;
    place-items: center;
    cursor: pointer;
    transition: background 140ms ease, transform 140ms ease;
  }

  .notch-ctrl:hover {
    background: rgba(255, 255, 255, 0.14);
  }

  .notch-ctrl:active {
    transform: scale(0.86);
  }

  .notch-ctrl :global(svg) {
    width: 16px;
    height: 16px;
  }

  .notch-play :global(svg) {
    width: 19px;
    height: 19px;
  }

  .notch-scrubber-row {
    display: flex;
    align-items: center;
    gap: 6px;
  }

  .notch-time {
    font-family: "Red Hat Mono", monospace;
    font-size: 9.5px;
    font-variant-numeric: tabular-nums;
    color: rgba(255, 255, 255, 0.45);
    flex-shrink: 0;
  }

  .notch-range {
    -webkit-appearance: none;
    appearance: none;
    flex: 1;
    min-width: 0;
    height: 3.5px;
    border-radius: 9999px;
    background: linear-gradient(
      to right,
      rgba(255, 255, 255, 0.85) 0%,
      rgba(255, 255, 255, 0.85) var(--p, 0%),
      rgba(255, 255, 255, 0.18) var(--p, 0%),
      rgba(255, 255, 255, 0.18) 100%
    );
    outline: none;
    cursor: pointer;
  }

  .notch-range::-webkit-slider-thumb {
    -webkit-appearance: none;
    appearance: none;
    width: 8px;
    height: 8px;
    border-radius: 50%;
    background: #ffffff;
    opacity: 0;
    transition: opacity 140ms ease;
  }

  .notch-range:hover::-webkit-slider-thumb {
    opacity: 1;
  }

  /* Mini Calendar Widget (Nook-style) */
  .notch-cal-col {
    display: flex;
    flex-direction: column;
    align-items: center;
    gap: 10px;
    padding: 0 6px;
  }

  .notch-cal-strip {
    display: flex;
    align-items: flex-end;
    gap: 8px;
  }

  .notch-cal-month {
    font-family: var(--font-headline);
    font-size: 17px;
    font-weight: 700;
    color: rgba(255, 255, 255, 0.72);
    line-height: 1;
    margin-right: 2px;
  }

  .notch-cal-day {
    display: flex;
    flex-direction: column;
    align-items: center;
    gap: 2px;
    color: rgba(255, 255, 255, 0.44);
  }

  .notch-cal-day small {
    font-size: 9px;
    font-weight: 600;
    letter-spacing: 0.04em;
  }

  .notch-cal-day b {
    font-size: 13.5px;
    font-weight: 700;
    line-height: 1;
  }

  .notch-cal-day.is-today small {
    color: rgba(255, 255, 255, 0.85);
  }

  .notch-cal-day.is-today b {
    color: #3b82f6;
    font-size: 16px;
  }

  .notch-cal-sub {
    display: inline-flex;
    align-items: center;
    gap: 5px;
    font-size: 11px;
    font-weight: 500;
    color: rgba(255, 255, 255, 0.5);
  }

  /* Circular Action Button (Nook Mirror-style) */
  .notch-circle-action {
    width: 72px;
    height: 72px;
    min-width: 72px;
    min-height: 72px;
    padding: 0;
    border: 1px solid rgba(255, 255, 255, 0.08);
    border-radius: 50%;
    background: rgba(255, 255, 255, 0.08);
    color: rgba(255, 255, 255, 0.86);
    display: flex;
    flex-direction: column;
    align-items: center;
    justify-content: center;
    gap: 4px;
    cursor: pointer;
    transition: background 160ms ease, transform 150ms ease, color 160ms ease;
  }

  .notch-circle-action:hover {
    background: rgba(255, 255, 255, 0.16);
    color: #ffffff;
    transform: scale(1.04);
  }

  .notch-circle-action:active {
    transform: scale(0.94);
  }

  .notch-circle-action span {
    font-size: 11px;
    font-weight: 600;
  }
</style>
