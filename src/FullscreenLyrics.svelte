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
  import {
    ensureFeedbackLoaded,
    feedbackStore,
    submitTrackFeedback,
  } from "./genreDiscovery.svelte";
  import { i18n, t } from "./i18n.svelte";
  import { createVolumeWriter } from "./volume";
  import { toggleMuteVolume } from "./shortcuts";
  import Icon from "./Icon.svelte";
  import SelaIcon from "./SelaIcon.svelte";

  type VisualPreset = "aurora" | "vinyl" | "oled" | "crt";
  type AudioVizLevel = {
    energy: number;
    bass: number;
    treble: number;
    left: number;
    right: number;
    peak: number;
  };
  type RGB = [number, number, number];

  const PRESETS: { id: VisualPreset; label: string }[] = [
    { id: "aurora", label: "Aurora" },
    { id: "vinyl", label: "Vinyl" },
    { id: "oled", label: "OLED" },
    { id: "crt", label: "CRT" },
  ];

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
  let canvasEl = $state<HTMLCanvasElement | null>(null);
  let smoothPos = $state(0);

  // Enhanced UX state
  let showRemaining = $state(true);
  let layoutMode = $state<"split" | "center">("split");
  let preset = $state<VisualPreset>(
    (() => {
      try {
        const saved = localStorage.getItem("sela.fsLyricsPreset");
        if (saved === "aurora" || saved === "vinyl" || saved === "oled" || saved === "crt") {
          return saved;
        }
      } catch {
        // ignore
      }
      return "aurora";
    })(),
  );
  let userScrolling = $state(false);
  let chromeIdle = $state(false);
  let volumeDrag = $state<number | null>(null);
  let lyricOffset = $state(0);
  let showOffsetControl = $state(false);

  // Real-time audio-reactive beat state
  let beatPulse = $state(0);
  let audioEnergy = $state(0);

  // Deep, moody, dark-jewel palette (NEVER bright/washed-out!)
  let paletteRgb = $state<{ c1: RGB; c2: RGB; c3: RGB }>({
    c1: [118, 52, 26],   // deep warm amber/rust
    c2: [24, 52, 118],   // deep midnight sapphire
    c3: [108, 22, 54],   // deep crimson/wine
  });

  let userScrollTimer: number | undefined;
  let chromeIdleTimer: number | undefined;
  let ignoreScrollUntil = 0;

  // Live non-reactive telemetry shared with 60fps canvas loop
  const liveAudio = {
    energy: 0,
    bass: 0,
    treble: 0,
    left: 0,
    right: 0,
    peak: 0,
    smoothEnergy: 0,
    smoothBass: 0,
    smoothTreble: 0,
    avgBass: 0.12,
    beat: 0,
  };

  const volumeWriter = createVolumeWriter(
    (value) => invoke("set_volume", { volume: value }),
    () => {},
  );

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
  const currentVolume = $derived(volumeDrag ?? playback.state?.volume ?? 100);
  const audioInfo = $derived(playback.state?.audioInfo ?? null);
  const liked = $derived(Boolean(track && (feedbackStore.map[track.id] ?? 0) === 1));

  const lines = $derived(
    track && lyricStore.trackId === track.id ? lyricStore.lines : [],
  );
  const plainLyrics = $derived(
    track && lyricStore.trackId === track.id
      ? (lyricStore.result?.plainLyrics ?? "")
      : "",
  );

  function setPreset(next: VisualPreset) {
    preset = next;
    try {
      localStorage.setItem("sela.fsLyricsPreset", next);
    } catch {
      // ignore
    }
  }

  function cyclePreset() {
    const idx = PRESETS.findIndex((p) => p.id === preset);
    setPreset(PRESETS[(idx + 1) % PRESETS.length].id);
  }

  // Convert raw RGB into a rich, DEEP, moody tone (low luminance, never glaring/bright)
  function moodyTone(r: number, g: number, b: number, maxL = 0.28): RGB {
    const rn = r / 255;
    const gn = g / 255;
    const bn = b / 255;
    const max = Math.max(rn, gn, bn);
    const min = Math.min(rn, gn, bn);
    let h = 0;
    let s = 0;
    let l = (max + min) / 2;
    const d = max - min;
    if (d !== 0) {
      s = l > 0.5 ? d / (2 - max - min) : d / (max + min);
      if (max === rn) h = ((gn - bn) / d + (gn < bn ? 6 : 0)) / 6;
      else if (max === gn) h = ((bn - rn) / d + 2) / 6;
      else h = ((rn - gn) / d + 4) / 6;
    }
    // Keep colors rich & moody (dark jewel tones, never pastel/yellow wash)
    s = Math.min(0.86, Math.max(0.46, s * 1.25 + 0.14));
    l = Math.min(maxL, Math.max(0.14, l * 0.52 + 0.08));
    const hue2rgb = (p: number, q: number, t: number) => {
      let tt = t;
      if (tt < 0) tt += 1;
      if (tt > 1) tt -= 1;
      if (tt < 1 / 6) return p + (q - p) * 6 * tt;
      if (tt < 1 / 2) return q;
      if (tt < 2 / 3) return p + (q - p) * (2 / 3 - tt) * 6;
      return p;
    };
    const q = l < 0.5 ? l * (1 + s) : l + s - l * s;
    const p = 2 * l - q;
    return [
      Math.round(hue2rgb(p, q, h + 1 / 3) * 255),
      Math.round(hue2rgb(p, q, h) * 255),
      Math.round(hue2rgb(p, q, h - 1 / 3) * 255),
    ];
  }

  // Extract deep moody palette from track artwork
  $effect(() => {
    const src = artwork;
    if (!open || !src) return;
    let alive = true;
    const img = new Image();
    img.crossOrigin = "anonymous";
    img.onload = () => {
      if (!alive) return;
      try {
        const canvas = document.createElement("canvas");
        canvas.width = 24;
        canvas.height = 24;
        const ctx = canvas.getContext("2d");
        if (!ctx) return;
        ctx.drawImage(img, 0, 0, 24, 24);
        const data = ctx.getImageData(0, 0, 24, 24).data;
        const sampleQuad = (x0: number, y0: number, x1: number, y1: number): RGB => {
          let r = 0, g = 0, b = 0, w = 0;
          for (let y = y0; y < y1; y++) {
            for (let x = x0; x < x1; x++) {
              const i = (y * 24 + x) * 4;
              const pr = data[i], pg = data[i + 1], pb = data[i + 2];
              const sat = Math.max(pr, pg, pb) - Math.min(pr, pg, pb);
              const weight = 0.2 + (sat / 255) * 2.4;
              r += pr * weight;
              g += pg * weight;
              b += pb * weight;
              w += weight;
            }
          }
          if (w <= 0) return [90, 40, 28];
          return [r / w, g / w, b / w];
        };
        const q1 = sampleQuad(0, 0, 12, 12);
        const q2 = sampleQuad(12, 0, 24, 24);
        const q3 = sampleQuad(0, 12, 12, 24);
        paletteRgb = {
          c1: moodyTone(q1[0], q1[1], q1[2], 0.27),
          c2: moodyTone(q2[0], q2[1], q2[2], 0.24),
          c3: moodyTone(q3[0], q3[1], q3[2], 0.25),
        };
      } catch {
        // keep default dark moody palette
      }
    };
    img.src = src;
    return () => {
      alive = false;
    };
  });

  // Poll real-time libmpv audio telemetry (~24fps) when open & playing on desktop
  $effect(() => {
    if (!open || paused || !desktop) {
      liveAudio.energy = 0;
      liveAudio.bass = 0;
      liveAudio.treble = 0;
      liveAudio.left = 0;
      liveAudio.right = 0;
      liveAudio.peak = 0;
      return;
    }
    let alive = true;
    let inFlight = false;
    const poll = () => {
      if (!alive || inFlight) return;
      inFlight = true;
      void invoke<AudioVizLevel>("audio_visualizer_level")
        .then((lvl) => {
          if (!alive) return;
          liveAudio.energy = lvl.energy;
          liveAudio.bass = lvl.bass;
          liveAudio.treble = lvl.treble;
          liveAudio.left = lvl.left;
          liveAudio.right = lvl.right;
          liveAudio.peak = lvl.peak;
        })
        .catch(() => {})
        .finally(() => {
          inFlight = false;
        });
    };
    poll();
    const timer = window.setInterval(poll, 42);
    return () => {
      alive = false;
      clearInterval(timer);
    };
  });

  // Real-time 60fps Fluid Dark Aurora Canvas + Beat Pulse Engine
  $effect(() => {
    if (!open) return;
    let raf = 0;
    let phase = 0;
    let lastTs = performance.now();

    const frame = (now: number) => {
      const dt = Math.min(0.05, Math.max(0.004, (now - lastTs) / 1000));
      lastTs = now;

      const isPlaying = !paused;
      // Smooth attack/release envelopes for organic audio reactivity
      const targetE = isPlaying ? liveAudio.energy : 0;
      const targetB = isPlaying ? liveAudio.bass : 0;
      const targetT = isPlaying ? liveAudio.treble : 0;

      liveAudio.smoothEnergy += (targetE - liveAudio.smoothEnergy) * (targetE > liveAudio.smoothEnergy ? 0.42 : 0.12);
      liveAudio.smoothBass += (targetB - liveAudio.smoothBass) * (targetB > liveAudio.smoothBass ? 0.5 : 0.14);
      liveAudio.smoothTreble += (targetT - liveAudio.smoothTreble) * (targetT > liveAudio.smoothTreble ? 0.45 : 0.14);

      // Adaptive rolling average for real kick/beat transient detection
      liveAudio.avgBass += (liveAudio.smoothBass - liveAudio.avgBass) * 0.04;
      const deltaBass = Math.max(0, liveAudio.smoothBass - liveAudio.avgBass * 1.08);
      const rawBeat = Math.min(1, deltaBass * 3.8 + liveAudio.peak * 0.35);
      if (rawBeat > liveAudio.beat) {
        liveAudio.beat += (rawBeat - liveAudio.beat) * 0.65;
      } else {
        liveAudio.beat *= Math.pow(0.08, dt);
      }

      const beat = isPlaying ? Math.min(1, liveAudio.beat) : 0;
      const energy = isPlaying ? liveAudio.smoothEnergy : 0;
      beatPulse = beat;
      audioEnergy = energy;

      // Advance fluid motion phase slowly for a dreamy, cinematic flow
      phase += dt * (isPlaying ? 0.16 + energy * 0.22 + beat * 0.18 : 0.04);

      // Render 60fps Deep Moody Flowing Aurora Canvas (for aurora & vinyl presets)
      const canvas = canvasEl;
      if (canvas && (preset === "aurora" || preset === "vinyl")) {
        const ctx = canvas.getContext("2d");
        if (ctx) {
          const w = canvas.width;
          const h = canvas.height;
          // Pure deep obsidian base so it's NEVER bright or washed out
          ctx.globalCompositeOperation = "source-over";
          ctx.fillStyle = "#050508";
          ctx.fillRect(0, 0, w, h);

          const { c1, c2, c3 } = paletteRgb;
          const boost = 1 + beat * 0.36 + energy * 0.22;

          const drawGlow = (
            cx: number,
            cy: number,
            radius: number,
            rgb: RGB,
            alpha: number,
          ) => {
            const g = ctx.createRadialGradient(cx, cy, 0, cx, cy, radius);
            const r = Math.min(255, Math.round(rgb[0] * boost));
            const gr = Math.min(255, Math.round(rgb[1] * boost));
            const b = Math.min(255, Math.round(rgb[2] * boost));
            g.addColorStop(0, `rgba(${r}, ${gr}, ${b}, ${alpha.toFixed(3)})`);
            g.addColorStop(0.45, `rgba(${r}, ${gr}, ${b}, ${(alpha * 0.42).toFixed(3)})`);
            g.addColorStop(1, "rgba(5, 5, 8, 0)");
            ctx.fillStyle = g;
            ctx.fillRect(0, 0, w, h);
          };

          // Smoothly orbiting dark-jewel aurora pools (slow, hypnotic 60fps drift)
          ctx.globalCompositeOperation = "lighter";

          // Orb 1: Slow diagonal drift across right/lyrics side (warm deep tone)
          const x1 = w * (0.58 + 0.28 * Math.sin(phase * 0.65));
          const y1 = h * (0.36 + 0.26 * Math.cos(phase * 0.48));
          drawGlow(x1, y1, w * (0.52 + beat * 0.1), c1, 0.5 + beat * 0.18);

          // Orb 2: Counter-orbiting deep sapphire/accent glow behind artwork & lower right
          const x2 = w * (0.32 + 0.3 * Math.cos(phase * 0.55 + 1.4));
          const y2 = h * (0.64 + 0.24 * Math.sin(phase * 0.44 + 0.8));
          drawGlow(x2, y2, w * (0.56 + energy * 0.1), c2, 0.46 + energy * 0.18);

          // Orb 3: Flowing crimson/accent ribbon sweeping top-left to bottom-right
          const x3 = w * (0.5 + 0.34 * Math.sin(phase * 0.4 + 2.7));
          const y3 = h * (0.48 + 0.3 * Math.cos(phase * 0.58 + 2.1));
          drawGlow(x3, y3, w * (0.44 + beat * 0.12), c3, 0.4 + beat * 0.16);

          // Subtle diagonal sweeping light beam (soft breathing spotlight)
          ctx.save();
          ctx.translate(w * (0.66 + 0.16 * Math.sin(phase * 0.34)), h * 0.32);
          ctx.rotate(-0.48 + 0.15 * Math.sin(phase * 0.28));
          const beam = ctx.createLinearGradient(-w * 0.45, 0, w * 0.45, 0);
          const br = Math.min(255, Math.round(c1[0] * 1.2));
          const bg = Math.min(255, Math.round(c1[1] * 1.2));
          const bb = Math.min(255, Math.round(c1[2] * 1.2));
          const beamAlpha = 0.13 + beat * 0.11 + energy * 0.06;
          beam.addColorStop(0, "rgba(0,0,0,0)");
          beam.addColorStop(0.5, `rgba(${br}, ${bg}, ${bb}, ${beamAlpha.toFixed(3)})`);
          beam.addColorStop(1, "rgba(0,0,0,0)");
          ctx.fillStyle = beam;
          ctx.fillRect(-w * 0.5, -h * 0.22, w, h * 0.44);
          ctx.restore();
        }
      }

      raf = requestAnimationFrame(frame);
    };

    raf = requestAnimationFrame(frame);
    return () => cancelAnimationFrame(raf);
  });

  // Smooth 60fps clock for fluid word-by-word, interlude dots, and line-sweep progress
  $effect(() => {
    if (!open) return;
    ensureFeedbackLoaded();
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
  const effectivePos = $derived(Math.max(0, displayPos - lyricOffset));
  const progressPct = $derived(
    duration > 0 ? Math.min(100, Math.max(0, (displayPos / duration) * 100)) : 0,
  );

  const activeIndex = $derived.by(() => {
    if (!lines.length) return -1;
    let idx = -1;
    for (let i = 0; i < lines.length; i++) {
      if (lines[i].time <= effectivePos) idx = i;
      else break;
    }
    return idx;
  });

  // Detect Apple Music-style instrumental interlude before first line or during long gaps
  const introInterlude = $derived.by(() => {
    if (!lines.length) return null;
    const firstTime = lines[0].time;
    if (activeIndex === -1 && firstTime >= 2.5 && effectivePos < firstTime) {
      const progress = Math.min(1, Math.max(0, effectivePos / firstTime));
      return { progress };
    }
    return null;
  });

  const gapInterlude = $derived.by(() => {
    if (!lines.length || activeIndex < 0) return null;
    const cur = lines[activeIndex];
    const next = lines[activeIndex + 1];
    if (!next) return null;

    const textEmpty = !cur.text.trim() || cur.text.trim() === "♪";
    if (textEmpty) {
      const span = Math.max(0.5, next.time - cur.time);
      const progress = Math.min(1, Math.max(0, (effectivePos - cur.time) / span));
      return { afterIndex: activeIndex, replaceCurrent: true, progress };
    }

    const lastWordEnd =
      cur.words && cur.words.length > 0
        ? cur.words[cur.words.length - 1].end
        : null;
    const estVocalEnd =
      cur.end ??
      lastWordEnd ??
      Math.min(
        cur.time + Math.max(2.6, Math.min(5.2, cur.text.length * 0.085)),
        next.time,
      );
    const gap = next.time - estVocalEnd;
    if (gap >= 4.5 && effectivePos >= estVocalEnd + 0.6 && effectivePos < next.time - 0.15) {
      const progress = Math.min(
        1,
        Math.max(0, (effectivePos - (estVocalEnd + 0.6)) / Math.max(0.5, gap - 0.75)),
      );
      return { afterIndex: activeIndex, replaceCurrent: false, progress };
    }
    return null;
  });

  // Reset per-track state on track change
  $effect(() => {
    const _id = track?.id ?? null;
    translatedLines = null;
    lyricOffset = 0;
    userScrolling = false;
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

  function scrollToActive(instant = false) {
    const panel = scrollEl;
    if (!panel) return;
    const el =
      panel.querySelector<HTMLElement>('[data-interlude-active="true"]') ??
      panel.querySelector<HTMLElement>('[aria-current="true"]');
    if (!el) return;
    const anchorRatio = layoutMode === "center" ? 0.44 : 0.34;
    const top =
      el.getBoundingClientRect().top -
      panel.getBoundingClientRect().top +
      panel.scrollTop -
      panel.clientHeight * anchorRatio +
      el.clientHeight / 2;
    ignoreScrollUntil = performance.now() + 520;
    panel.scrollTo({
      top: Math.max(0, top),
      behavior:
        instant || matchMedia("(prefers-reduced-motion: reduce)").matches
          ? "auto"
          : "smooth",
    });
  }

  $effect(() => {
    if (!open) return;
    const _idx = activeIndex;
    const _gap = Boolean(gapInterlude);
    const _mode = layoutMode;
    if (userScrolling) return;
    if (_idx < 0 && !introInterlude) return;
    requestAnimationFrame(() => scrollToActive(false));
  });

  function handleUserScroll() {
    if (performance.now() < ignoreScrollUntil) return;
    userScrolling = true;
    clearTimeout(userScrollTimer);
    userScrollTimer = window.setTimeout(() => {
      userScrolling = false;
      scrollToActive(false);
    }, 4200);
  }

  function wakeChrome() {
    chromeIdle = false;
    clearTimeout(chromeIdleTimer);
    chromeIdleTimer = window.setTimeout(() => {
      if (!showOffsetControl) chromeIdle = true;
    }, 3600);
  }

  // Keyboard shortcuts, pointer idle chrome, and OS fullscreen cleanup
  $effect(() => {
    if (!open) return;
    let alive = true;
    wakeChrome();
    void platform
      .then((p) => {
        if (alive) desktop = p !== "android";
      })
      .catch(() => {});

    const onKey = (event: KeyboardEvent) => {
      if (event.target instanceof HTMLInputElement && event.key !== "Escape") {
        return;
      }
      wakeChrome();
      if (event.key === "Escape") {
        event.preventDefault();
        event.stopPropagation();
        if (showOffsetControl) {
          showOffsetControl = false;
        } else {
          void closeStage();
        }
      } else if (
        (event.key === "F11" ||
          (event.key.toLowerCase() === "f" && !event.ctrlKey && !event.metaKey)) &&
        desktop
      ) {
        event.preventDefault();
        void toggleOsFullscreen();
      } else if (
        event.key === " " &&
        !(event.target instanceof HTMLButtonElement)
      ) {
        event.preventDefault();
        void togglePlay();
      } else if (event.key === "ArrowRight") {
        event.preventDefault();
        const target = Math.min(duration || displayPos + 5, displayPos + 5);
        void invoke("seek", { seconds: Math.max(0, target) }).catch(() => {});
      } else if (event.key === "ArrowLeft") {
        event.preventDefault();
        const target = Math.max(0, displayPos - 5);
        void invoke("seek", { seconds: target }).catch(() => {});
      } else if (event.key === "ArrowUp") {
        event.preventDefault();
        const nextVol = Math.min(100, Math.round(currentVolume + 5));
        volumeWriter.set(nextVol);
      } else if (event.key === "ArrowDown") {
        event.preventDefault();
        const nextVol = Math.max(0, Math.round(currentVolume - 5));
        volumeWriter.set(nextVol);
      } else if (event.key.toLowerCase() === "m") {
        event.preventDefault();
        void toggleMuteVolume().catch(() => {});
      } else if (event.key.toLowerCase() === "t") {
        event.preventDefault();
        showTranslate = !showTranslate;
      } else if (event.key.toLowerCase() === "v") {
        event.preventDefault();
        cyclePreset();
      }
    };
    window.addEventListener("keydown", onKey, true);
    return () => {
      alive = false;
      clearTimeout(userScrollTimer);
      clearTimeout(chromeIdleTimer);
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

  async function toggleLike() {
    if (!track) return;
    try {
      await submitTrackFeedback(track, liked ? 0 : 1);
    } catch {
      // ignore
    }
  }

  function seekToLine(time: number) {
    userScrolling = false;
    clearTimeout(userScrollTimer);
    void invoke("seek", { seconds: Math.max(0, time + lyricOffset) }).catch(() => {});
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
    const span = Math.max(0.8, Math.min(10, nextStart - start));
    const pct = ((effectivePos - start) / span) * 100;
    return Math.min(100, Math.max(0, pct));
  }

  function dotIntensity(progress: number, dotIndex: number): number {
    const segStart = dotIndex / 3;
    const segEnd = (dotIndex + 1) / 3;
    if (progress <= segStart) return 0.24;
    if (progress >= segEnd) return 1;
    return 0.24 + ((progress - segStart) / (segEnd - segStart)) * 0.76;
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

  const c1Css = $derived(`rgb(${paletteRgb.c1[0]}, ${paletteRgb.c1[1]}, ${paletteRgb.c1[2]})`);
  const c2Css = $derived(`rgb(${paletteRgb.c2[0]}, ${paletteRgb.c2[1]}, ${paletteRgb.c2[2]})`);
</script>

{#if open && track}
  <!-- svelte-ignore a11y_no_static_element_interactions -->
  <section
    class={`fs-lyrics-overlay fs-preset-${preset} ${paused ? "is-paused" : "is-playing"} ${layoutMode === "center" ? "is-center-layout" : "is-split-layout"} ${chromeIdle ? "is-chrome-idle" : ""}`}
    style={`${artwork ? `--artwork: url("${artwork}"); ` : ""}--c1: ${c1Css}; --c2: ${c2Css}; --beat: ${beatPulse.toFixed(3)}; --energy: ${audioEnergy.toFixed(3)};`}
    aria-label={t("Layar Penuh Lirik")}
    onpointermove={wakeChrome}
    onpointerdown={wakeChrome}
  >
    <!-- 60fps Deep Moody Flowing Aurora Canvas (Aurora & Vinyl presets) -->
    {#if preset === "aurora" || preset === "vinyl"}
      <canvas
        class="fs-aurora-canvas"
        bind:this={canvasEl}
        width="160"
        height="90"
        aria-hidden="true"
      ></canvas>
    {/if}

    <!-- Retro CRT Scanlines & Phosphor Vignette (CRT preset) -->
    {#if preset === "crt"}
      <div class="fs-crt-fx" aria-hidden="true"></div>
    {/if}

    <!-- Floating Minimal Top Bar (Auto-fades when idle) -->
    <header class="fs-floating-bar">
      <div class="fs-floating-brand">
        <SelaIcon size={18} />
        <span>Sela</span>
        {#if preset === "crt"}
          <span class="fs-crt-hud">{paused ? "PAUSE ❚❚" : "PLAY ▶"}</span>
        {:else if audioInfo?.lossless}
          <span class="fs-quality-pill">Lossless</span>
        {:else if audioInfo?.codec}
          <span class="fs-quality-pill">{audioInfo.codec.toUpperCase()}</span>
        {/if}
      </div>

      <!-- Visual Theme Preset Switcher (V) -->
      <div class="fs-preset-bar" role="group" aria-label={t("Preset visual")}>
        {#each PRESETS as item (item.id)}
          <button
            type="button"
            class={`fs-preset-chip ${preset === item.id ? "is-active" : ""}`}
            aria-pressed={preset === item.id}
            title={`${item.label} (V)`}
            onclick={() => setPreset(item.id)}
          >
            {item.label}
          </button>
        {/each}
      </div>

      <div class="fs-floating-actions">
        {#if lines.length > 0 || plainLyrics.trim()}
          <button
            type="button"
            class={`fs-glass-btn ${showTranslate ? "is-active" : ""}`}
            aria-pressed={showTranslate}
            title={`${t("Terjemahan")} (T)`}
            onclick={() => (showTranslate = !showTranslate)}
          >
            <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
              <path d="m5 8 6 6M4 14l6-6 2-3M2 5h12M7 2h1M22 22l-5-10-5 10M14 18h6" />
            </svg>
            <span>{translating ? t("Menerjemahkan…") : t("Terjemahan")}</span>
          </button>
        {/if}

        {#if lines.length > 0}
          <div class="fs-offset-anchor">
            <button
              type="button"
              class={`fs-glass-btn ${lyricOffset !== 0 || showOffsetControl ? "is-active" : ""}`}
              aria-expanded={showOffsetControl}
              title={t("Sinkronisasi lirik")}
              onclick={() => (showOffsetControl = !showOffsetControl)}
            >
              <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                <circle cx="12" cy="12" r="9" />
                <path d="M12 7v5l3 2" />
              </svg>
              {#if lyricOffset !== 0}
                <span>{lyricOffset > 0 ? `+${lyricOffset.toFixed(1)}s` : `${lyricOffset.toFixed(1)}s`}</span>
              {/if}
            </button>

            {#if showOffsetControl}
              <div class="fs-offset-popover" role="group" aria-label={t("Timing (detik)")}>
                <button
                  type="button"
                  onclick={() => (lyricOffset = Math.max(-15, +(lyricOffset - 0.25).toFixed(2)))}
                >
                  −0.25s
                </button>
                <button
                  type="button"
                  class="fs-offset-reset"
                  onclick={() => (lyricOffset = 0)}
                >
                  {lyricOffset === 0 ? "0.0s" : `${lyricOffset > 0 ? "+" : ""}${lyricOffset.toFixed(2)}s`}
                </button>
                <button
                  type="button"
                  onclick={() => (lyricOffset = Math.min(15, +(lyricOffset + 0.25).toFixed(2)))}
                >
                  +0.25s
                </button>
              </div>
            {/if}
          </div>
        {/if}

        {#if desktop}
          <button
            type="button"
            class={`fs-glass-btn fs-glass-icon ${layoutMode === "center" ? "is-active" : ""}`}
            aria-label={layoutMode === "split" ? t("Mode Fokus Tengah") : t("Mode Split Artwork")}
            title={layoutMode === "split" ? t("Mode Fokus Tengah") : t("Mode Split Artwork")}
            onclick={() => (layoutMode = layoutMode === "split" ? "center" : "split")}
          >
            {#if layoutMode === "split"}
              <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                <line x1="4" y1="6" x2="20" y2="6" />
                <line x1="7" y1="12" x2="17" y2="12" />
                <line x1="5" y1="18" x2="19" y2="18" />
              </svg>
            {:else}
              <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                <rect x="3" y="4" width="8" height="16" rx="2" />
                <line x1="15" y1="8" x2="21" y2="8" />
                <line x1="15" y1="12" x2="21" y2="12" />
                <line x1="15" y1="16" x2="19" y2="16" />
              </svg>
            {/if}
          </button>
        {/if}

        {#if desktop && !isLocal && onOpenKaraoke}
          <button
            type="button"
            class="fs-glass-btn"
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
            class={`fs-glass-btn fs-glass-icon ${osFullscreen ? "is-active" : ""}`}
            aria-pressed={osFullscreen}
            aria-label={osFullscreen ? t("Keluar Layar Penuh") : t("Layar Penuh (F11)")}
            title={osFullscreen ? t("Keluar Layar Penuh") : t("Layar Penuh (F11)")}
            onclick={() => void toggleOsFullscreen()}
          >
            {#if osFullscreen}
              <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                <path d="M8 3v3a2 2 0 0 1-2 2H3m18 0h-3a2 2 0 0 1-2-2V3m0 18v-3a2 2 0 0 1 2-2h3M3 16h3a2 2 0 0 1 2 2v3" />
              </svg>
            {:else}
              <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                <path d="M15 3h6v6M9 21H3v-6M21 3l-7 7M3 21l7-7" />
              </svg>
            {/if}
          </button>
        {/if}

        <button
          type="button"
          class="fs-glass-btn fs-glass-icon fs-close-btn"
          aria-label={t("Tutup Layar Penuh Lirik")}
          title={t("Keluar (Esc)")}
          onclick={() => void closeStage()}
        >
          <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
            <path d="M18 6 6 18M6 6l12 12" />
          </svg>
        </button>
      </div>
    </header>

    <!-- Main Two-Column Stage -->
    <div class="fs-stage-grid">
      <!-- Left Column: Hero Artwork / Vinyl Turntable + Audio Visualizer + Controls -->
      <aside class="fs-left-panel">
        {#if preset === "vinyl" && layoutMode === "split"}
          <div class="fs-vinyl-stage" aria-hidden="true">
            <div class="fs-vinyl-disc">
              <div class="fs-vinyl-grooves"></div>
              <div class="fs-vinyl-sheen"></div>
              <div class="fs-vinyl-label">
                {#if artwork}
                  <img src={artwork} alt="" draggable="false" />
                {:else}
                  <SelaIcon size={36} />
                {/if}
              </div>
              <div class="fs-vinyl-spindle"></div>
            </div>
            <div class="fs-vinyl-arm">
              <div class="fs-vinyl-arm-base"></div>
              <div class="fs-vinyl-arm-rod"></div>
            </div>
          </div>
        {:else}
          <div class="fs-art-frame">
            {#if artwork}
              <img src={artwork} alt={track.title} draggable="false" />
            {:else}
              <div class="fs-art-fallback">
                <SelaIcon size={72} />
              </div>
            {/if}
          </div>
        {/if}

        <div class="fs-track-row">
          <div class="fs-track-meta">
            <h2 title={track.title}>{track.title}</h2>
            <p title={track.channel ?? "Sela"}>{track.channel ?? "Sela"}</p>
          </div>

          <button
            type="button"
            class={`fs-like-btn ${liked ? "is-liked" : ""}`}
            aria-pressed={liked}
            aria-label={liked ? t("Hapus dari disukai") : t("Suka lagu ini")}
            title={liked ? t("Disukai") : t("Suka")}
            onclick={() => void toggleLike()}
          >
            <svg width="19" height="19" viewBox="0 0 24 24" fill={liked ? "currentColor" : "none"} stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
              <path d="M19 14c1.49-1.46 3-3.21 3-5.5A5.5 5.5 0 0 0 16.5 3c-1.76 0-3 .5-4.5 2-1.5-1.5-2.74-2-4.5-2A5.5 5.5 0 0 0 2 8.5c0 2.3 1.5 4.05 3 5.5l7 7Z" />
            </svg>
          </button>
        </div>

        <!-- Scrubber with Elapsed & Remaining Time -->
        <div class="fs-scrubber-block">
          <input
            type="range"
            class="fs-apple-range"
            aria-label={t("Posisi lagu")}
            min="0"
            max={duration || 1}
            step="0.25"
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
          <div class="fs-time-row">
            <span class="fs-clock">{clock(displayPos)}</span>
            <button
              type="button"
              class="fs-clock fs-clock-toggle"
              title={t("Ubah format waktu")}
              onclick={() => (showRemaining = !showRemaining)}
            >
              {showRemaining && duration > 0
                ? `-${clock(Math.max(0, duration - displayPos))}`
                : clock(duration)}
            </button>
          </div>
        </div>

        <!-- Tactile Transport Controls -->
        <div class="fs-transport-row">
          <button
            type="button"
            class="fs-ctrl-btn"
            aria-label={t("Lagu sebelumnya")}
            disabled={playback.loading}
            onclick={() => void changePlayback("playback_previous").catch(() => {})}
          >
            <Icon name="previous" />
          </button>

          <button
            type="button"
            class="fs-ctrl-play"
            aria-label={paused ? t("Putar") : t("Jeda")}
            disabled={playback.loading}
            onclick={() => void togglePlay()}
          >
            <Icon name={paused ? "play" : "pause"} />
          </button>

          <button
            type="button"
            class="fs-ctrl-btn"
            aria-label={t("Lagu berikutnya")}
            disabled={playback.loading}
            onclick={() => void changePlayback("playback_next").catch(() => {})}
          >
            <Icon name="next" />
          </button>
        </div>

        <!-- Subtle Volume Slider (Desktop) -->
        {#if desktop}
          <div class="fs-volume-row">
            <button
              type="button"
              class="fs-vol-icon"
              aria-label={t("Bisukan")}
              onclick={() => void toggleMuteVolume().catch(() => {})}
            >
              <Icon name="volume" />
            </button>
            <input
              type="range"
              class="fs-apple-range fs-vol-range"
              aria-label={t("Volume")}
              min="0"
              max="100"
              step="1"
              value={currentVolume}
              style={`--range-progress: ${currentVolume}%`}
              oninput={(e) => {
                const v = Number(e.currentTarget.value);
                volumeDrag = v;
                volumeWriter.set(v);
              }}
              onchange={() => {
                volumeDrag = null;
              }}
            />
          </div>
        {/if}
      </aside>

      <!-- Right Column: Kinetic Synced Lyrics -->
      <div class="fs-right-panel">
        <div
          class={`fs-lyrics-stage ${userScrolling ? "is-browsing" : ""}`}
          bind:this={scrollEl}
          onscroll={handleUserScroll}
        >
          {#if lines.length > 0}
            <div class="fs-lyrics-list">
              {#if introInterlude}
                <div
                  class="fs-interlude is-visible"
                  data-interlude-active="true"
                  aria-hidden="true"
                >
                  {#each [0, 1, 2] as dotIdx (dotIdx)}
                    <span
                      style={`--dot-o: ${dotIntensity(introInterlude.progress, dotIdx).toFixed(2)}`}
                    ></span>
                  {/each}
                </div>
              {/if}

              {#each lines as line, idx (idx)}
                {@const dist =
                  activeIndex >= 0 ? Math.abs(idx - activeIndex) : Math.min(idx + 1, 4)}
                {@const isCurrent =
                  idx === activeIndex && !(gapInterlude && !gapInterlude.replaceCurrent)}
                {@const isReplacedByDots =
                  Boolean(gapInterlude?.replaceCurrent && gapInterlude.afterIndex === idx)}
                {@const sub = translationSub(idx, line.text)}

                {#if isReplacedByDots && gapInterlude}
                  <div
                    class="fs-interlude is-visible"
                    data-interlude-active="true"
                    aria-hidden="true"
                  >
                    {#each [0, 1, 2] as dotIdx (dotIdx)}
                      <span
                        style={`--dot-o: ${dotIntensity(gapInterlude.progress, dotIdx).toFixed(2)}`}
                      ></span>
                    {/each}
                  </div>
                {:else}
                  <button
                    type="button"
                    class={`fs-lyric-line ${isCurrent ? "is-active" : idx <= activeIndex ? "is-past" : "is-upcoming"}`}
                    data-dist={Math.min(dist, 4)}
                    aria-current={isCurrent ? "true" : undefined}
                    onclick={() => seekToLine(line.time)}
                  >
                    {#if isCurrent && line.words && line.words.length > 0}
                      <span class="fs-lyric-words">
                        {#each line.words as word, wIdx (wIdx)}
                          {@const wStart = word.start}
                          {@const wEnd = Math.max(wStart + 0.08, word.end)}
                          {@const wp =
                            effectivePos <= wStart
                              ? 0
                              : effectivePos >= wEnd
                                ? 100
                                : ((effectivePos - wStart) / (wEnd - wStart)) * 100}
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
                {/if}

                {#if gapInterlude && !gapInterlude.replaceCurrent && gapInterlude.afterIndex === idx}
                  <div
                    class="fs-interlude is-visible"
                    data-interlude-active="true"
                    aria-hidden="true"
                  >
                    {#each [0, 1, 2] as dotIdx (dotIdx)}
                      <span
                        style={`--dot-o: ${dotIntensity(gapInterlude.progress, dotIdx).toFixed(2)}`}
                      ></span>
                    {/each}
                  </div>
                {/if}
              {/each}
            </div>
          {:else if plainLyrics.trim()}
            <div class="fs-lyrics-plain-wrap">
              <p class="fs-lyrics-plain">{plainLyrics}</p>
            </div>
          {:else}
            <div class="fs-lyrics-empty">
              {#if lyricStore.status === "loading"}
                <div class="fs-interlude is-visible is-loading-dots" aria-hidden="true">
                  <span></span>
                  <span></span>
                  <span></span>
                </div>
                <p>{t("Mencari lirik…")}</p>
              {:else if lyricStore.result?.instrumental}
                <div class="fs-interlude is-visible is-loading-dots" aria-hidden="true">
                  <span></span>
                  <span></span>
                  <span></span>
                </div>
                <p>{t("Instrumental")}</p>
              {:else}
                <p>{t("Lirik tidak tersedia untuk lagu ini.")}</p>
              {/if}
            </div>
          {/if}
        </div>

        {#if userScrolling && lines.length > 0}
          <button
            type="button"
            class="fs-resync-pill"
            onclick={() => {
              userScrolling = false;
              clearTimeout(userScrollTimer);
              scrollToActive(false);
            }}
          >
            <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
              <path d="M12 5v14M5 12l7 7 7-7" />
            </svg>
            {t("Kembali ke lirik aktif")}
          </button>
        {/if}
      </div>
    </div>
  </section>
{/if}
