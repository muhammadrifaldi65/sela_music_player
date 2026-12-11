<script lang="ts">
  import { untrack } from "svelte";
  import { invoke } from "@tauri-apps/api/core";
  import { getCurrentWindow } from "@tauri-apps/api/window";
  import {
    changePlayback,
    playback,
    platform,
    playTrack,
  } from "./playback.svelte";
  import { lyricStore } from "./lyricState.svelte";
  import { i18n, t } from "./i18n.svelte";
  import Icon from "./Icon.svelte";
  import SelaIcon from "./SelaIcon.svelte";

  let {
    open = false,
    onClose,
    onOpenKaraoke,
  }: {
    open?: boolean;
    onClose: () => void;
    onOpenKaraoke?: () => void;
  } = $props();

  let desktop = $state(document.documentElement.dataset.platform !== "android");
  let osFullscreen = $state(false);
  let wasMaximizedBeforeFs = false;
  let showTranslate = $state(false);
  let translating = $state(false);
  let translatedLines = $state<
    { original: string; translated: string; romanized?: string | null }[] | null
  >(null);
  let seekDrag = $state<number | null>(null);
  let scrollEl = $state<HTMLDivElement | null>(null);
  let smoothPos = $state(0);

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
  const polledPos = $derived(playback.state?.position ?? 0);
  const duration = $derived(playback.state?.duration ?? 0);
  const paused = $derived(
    Boolean(playback.state?.paused || playback.state?.position === null),
  );
  const lines = $derived(
    track && lyricStore.trackId === track.id ? lyricStore.lines : [],
  );
  const plainLyrics = $derived(
    track && lyricStore.trackId === track.id
      ? (lyricStore.result?.plainLyrics ?? "")
      : "",
  );

  // Smooth 60fps clock for fluid word-by-word and line-sweep progress
  $effect(() => {
    if (!open) return;
    const base = polledPos;
    smoothPos = base;
    if (paused) return;
    const anchor = performance.now();
    let raf = 0;
    const tick = () => {
      smoothPos = base + (performance.now() - anchor) / 1000;
      raf = requestAnimationFrame(tick);
    };
    raf = requestAnimationFrame(tick);
    return () => cancelAnimationFrame(raf);
  });

  const displayPos = $derived(seekDrag ?? smoothPos);
  const progressPct = $derived(
    duration > 0 ? Math.min(100, Math.max(0, (displayPos / duration) * 100)) : 0,
  );

  const activeIndex = $derived.by(() => {
    if (!lines.length) return -1;
    let idx = -1;
    for (let i = 0; i < lines.length; i++) {
      if (lines[i].time <= displayPos) idx = i;
      else break;
    }
    return idx;
  });

  // Reset translations on track change
  $effect(() => {
    const _id = track?.id ?? null;
    translatedLines = null;
  });

  // Fetch translations when toggled on
  $effect(() => {
    if (!open || !showTranslate) return;
    const trackId = track?.id;
    const locale = i18n.locale;
    const srcLines =
      lines.length > 0
        ? lines.map((l) => l.text || "♪")
        : plainLyrics
            .split(/\r?\n/)
            .map((l) => l.trim())
            .filter(Boolean);
    if (!trackId || !srcLines.length) return;
    let alive = true;
    translating = true;
    void invoke<
      { original: string; translated: string; romanized?: string | null }[]
    >("translate_lyric_lines", {
      trackId,
      lines: srcLines,
      targetLang: locale === "en" ? "en" : "id",
    })
      .then((rows) => {
        if (alive) translatedLines = rows;
      })
      .catch(() => {})
      .finally(() => {
        if (alive) translating = false;
      });
    return () => {
      alive = false;
    };
  });

  // Auto-center active lyric line smoothly
  $effect(() => {
    if (!open) return;
    const idx = activeIndex;
    const panel = scrollEl;
    if (idx < 0 || !panel) return;
    const el = panel.querySelector<HTMLElement>('[aria-current="true"]');
    if (!el) return;
    const top =
      el.getBoundingClientRect().top -
      panel.getBoundingClientRect().top +
      panel.scrollTop -
      panel.clientHeight / 2 +
      el.clientHeight / 2;
    panel.scrollTo({
      top: Math.max(0, top),
      behavior: matchMedia("(prefers-reduced-motion: reduce)").matches
        ? "auto"
        : "smooth",
    });
  });

  // Keyboard shortcuts + OS fullscreen cleanup
  $effect(() => {
    if (!open) return;
    let alive = true;
    void platform
      .then((p) => {
        if (alive) desktop = p !== "android";
      })
      .catch(() => {});

    const onKey = (event: KeyboardEvent) => {
      if (event.key === "Escape") {
        event.preventDefault();
        event.stopPropagation();
        void closeStage();
      } else if (event.key === "F11" && desktop) {
        event.preventDefault();
        void toggleOsFullscreen();
      } else if (
        event.key === " " &&
        !(event.target instanceof HTMLInputElement) &&
        !(event.target instanceof HTMLButtonElement)
      ) {
        event.preventDefault();
        void togglePlay();
      }
    };
    window.addEventListener("keydown", onKey, true);
    return () => {
      alive = false;
      window.removeEventListener("keydown", onKey, true);
      if (untrack(() => osFullscreen)) {
        osFullscreen = false;
        const win = getCurrentWindow();
        void win
          .setFullscreen(false)
          .then(() => {
            if (wasMaximizedBeforeFs) {
              wasMaximizedBeforeFs = false;
              return win.maximize();
            }
          })
          .catch(() => {});
      }
    };
  });

  async function toggleOsFullscreen() {
    if (!desktop) return;
    try {
      const win = getCurrentWindow();
      const next = !osFullscreen;
      if (next) {
        wasMaximizedBeforeFs = await win.isMaximized().catch(() => false);
        if (wasMaximizedBeforeFs) {
          await win.unmaximize().catch(() => {});
        }
        await win.setFullscreen(true);
      } else {
        await win.setFullscreen(false);
        if (wasMaximizedBeforeFs) {
          wasMaximizedBeforeFs = false;
          await win.maximize().catch(() => {});
        }
      }
      osFullscreen = next;
    } catch {
      // ignore
    }
  }

  async function closeStage() {
    if (osFullscreen && desktop) {
      osFullscreen = false;
      const win = getCurrentWindow();
      await win.setFullscreen(false).catch(() => {});
      if (wasMaximizedBeforeFs) {
        wasMaximizedBeforeFs = false;
        await win.maximize().catch(() => {});
      }
    }
    onClose();
  }

  async function togglePlay() {
    try {
      const st = playback.state;
      if ((!st || st.position === null || st.ended || st.error) && playback.current) {
        await playTrack(playback.current.track, playback.current.entry_id);
      } else {
        await invoke("set_paused", { paused: !st?.paused });
      }
    } catch {
      // ignore
    }
  }

  function clock(secs: number) {
    if (!Number.isFinite(secs) || secs < 0) return "0:00";
    const s = Math.floor(secs);
    return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, "0")}`;
  }

  function lineSweepPercent(index: number): number {
    if (index !== activeIndex) return index < activeIndex ? 100 : 0;
    const start = lines[index]?.time ?? 0;
    const nextStart =
      index + 1 < lines.length
        ? lines[index + 1].time
        : Math.max(start + 4.5, duration || start + 5);
    const span = Math.max(0.8, Math.min(12, nextStart - start));
    const pct = ((displayPos - start) / span) * 100;
    return Math.min(100, Math.max(0, pct));
  }

  function translationSub(index: number, original: string): string {
    if (!showTranslate || !translatedLines?.[index]) return "";
    const row = translatedLines[index];
    return [
      row.romanized,
      row.translated &&
      row.translated.toLowerCase() !== original.trim().toLowerCase()
        ? row.translated
        : "",
    ]
      .filter(Boolean)
      .join(" · ");
  }
</script>

{#if open && track}
  <section
    class="fs-lyrics-overlay"
    style={artwork ? `--artwork: url("${artwork}")` : undefined}
    aria-label={t("Layar Penuh Lirik")}
  >
    <div class="fs-lyrics-orb" aria-hidden="true"></div>

    <!-- Top Floating Pill Controls -->
    <header class="fs-lyrics-top">
      <div class="fs-lyrics-pill">
        <div class="fs-pill-track">
          <span class="fs-pill-art" aria-hidden="true">
            {#if artwork}
              <img src={artwork} alt="" draggable="false" />
            {:else}
              <SelaIcon size={22} />
            {/if}
          </span>
          <div class="fs-pill-meta">
            <strong>{track.title}</strong>
            <span>{track.channel ?? "Sela"}</span>
          </div>
        </div>

        <div class="fs-pill-controls">
          <button
            type="button"
            class="fs-pill-icon"
            aria-label={t("Lagu sebelumnya")}
            disabled={playback.loading}
            onclick={() => void changePlayback("playback_previous").catch(() => {})}
          >
            <Icon name="previous" />
          </button>

          <button
            type="button"
            class="fs-pill-play"
            aria-label={paused ? t("Putar") : t("Jeda")}
            disabled={playback.loading}
            onclick={() => void togglePlay()}
          >
            <Icon name={paused ? "play" : "pause"} />
          </button>

          <button
            type="button"
            class="fs-pill-icon"
            aria-label={t("Lagu berikutnya")}
            disabled={playback.loading}
            onclick={() => void changePlayback("playback_next").catch(() => {})}
          >
            <Icon name="next" />
          </button>

          <button
            type="button"
            class="fs-pill-icon fs-pill-close"
            aria-label={t("Tutup Layar Penuh Lirik")}
            title={t("Keluar (Esc)")}
            onclick={() => void closeStage()}
          >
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
              <path d="M4 14h6v6M20 10h-6V4M14 10l7-7M3 21l7-7" />
            </svg>
          </button>
        </div>
      </div>
    </header>

    <!-- Center Immersive Synced Lyrics -->
    <div class="fs-lyrics-stage" bind:this={scrollEl}>
      {#if lines.length > 0}
        <div class="fs-lyrics-list">
          {#each lines as line, idx (idx)}
            {@const dist = activeIndex >= 0 ? Math.abs(idx - activeIndex) : Math.min(idx, 3)}
            {@const isCurrent = idx === activeIndex}
            {@const sub = translationSub(idx, line.text)}
            <button
              type="button"
              class={`fs-lyric-line ${isCurrent ? "is-active" : idx < activeIndex ? "is-past" : "is-upcoming"}`}
              data-dist={Math.min(dist, 3)}
              aria-current={isCurrent ? "true" : undefined}
              onclick={() =>
                void invoke("seek", { seconds: Math.max(0, line.time) }).catch(() => {})}
            >
              {#if isCurrent && line.words && line.words.length > 0}
                <span class="fs-lyric-words">
                  {#each line.words as word, wIdx (wIdx)}
                    {@const wStart = word.start}
                    {@const wEnd = Math.max(wStart + 0.08, word.end)}
                    {@const wp =
                      displayPos <= wStart
                        ? 0
                        : displayPos >= wEnd
                          ? 100
                          : ((displayPos - wStart) / (wEnd - wStart)) * 100}
                    <span
                      class={`fs-lyric-word ${wp >= 99 ? "is-sung" : wp > 0 ? "is-singing" : ""} ${word.bg ? "is-bg" : ""}`}
                      style={`--wp: ${wp.toFixed(1)}%`}
                    >{word.text}</span>
                  {/each}
                </span>
              {:else if isCurrent}
                <span
                  class="fs-lyric-sweep"
                  style={`--lp: ${lineSweepPercent(idx).toFixed(1)}%`}
                >
                  {line.text || "♪"}
                </span>
              {:else}
                <span>{line.text || "♪"}</span>
              {/if}
              {#if sub}
                <small class="fs-lyric-sub">{sub}</small>
              {/if}
            </button>
          {/each}
        </div>
      {:else if plainLyrics.trim()}
        <p class="fs-lyrics-plain">{plainLyrics}</p>
      {:else}
        <p class="fs-lyrics-empty">
          {lyricStore.status === "loading"
            ? t("Mencari lirik…")
            : lyricStore.result?.instrumental
              ? t("Instrumental")
              : t("Lirik tidak tersedia untuk lagu ini.")}
        </p>
      {/if}
    </div>

    <!-- Bottom Progress Bar & Glass Pills -->
    <footer class="fs-lyrics-bottom">
      <div class="fs-scrubber-wrap">
        <span class="fs-clock">{clock(displayPos)}</span>
        <input
          type="range"
          class="fs-scrubber"
          aria-label={t("Posisi lagu")}
          min="0"
          max={duration || 1}
          step="0.5"
          value={displayPos}
          style={`--range-progress: ${progressPct}%`}
          disabled={!duration || playback.loading}
          oninput={(e) => {
            seekDrag = Number(e.currentTarget.value);
          }}
          onchange={(e) => {
            const target = Number(e.currentTarget.value);
            seekDrag = null;
            void invoke("seek", { seconds: target }).catch(() => {});
          }}
        />
        <span class="fs-clock">{clock(duration)}</span>
      </div>

      <div class="fs-bottom-actions">
        {#if lines.length > 0 || plainLyrics.trim()}
          <button
            type="button"
            class={`fs-bottom-pill ${showTranslate ? "is-active" : ""}`}
            aria-pressed={showTranslate}
            onclick={() => (showTranslate = !showTranslate)}
          >
            {translating ? t("Menerjemahkan…") : t("Terjemahan")}
          </button>
        {/if}

        {#if desktop && !isLocal && onOpenKaraoke}
          <button
            type="button"
            class="fs-bottom-pill"
            onclick={() => {
              void closeStage().then(() => onOpenKaraoke?.());
            }}
          >
            {t("Karaoke")}
          </button>
        {/if}

        {#if desktop}
          <button
            type="button"
            class={`fs-bottom-pill ${osFullscreen ? "is-active" : ""}`}
            aria-pressed={osFullscreen}
            title={osFullscreen ? t("Keluar Layar Penuh") : t("Layar Penuh (F11)")}
            onclick={() => void toggleOsFullscreen()}
          >
            {osFullscreen ? t("Normal") : t("Layar Penuh")}
          </button>
        {/if}
      </div>
    </footer>
  </section>
{/if}
