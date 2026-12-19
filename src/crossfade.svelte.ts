import { invoke } from "@tauri-apps/api/core";
import { changePlayback, playback, platform } from "./playback.svelte";

const STORAGE_KEY = "sela.crossfadeSecs";
const AUTOMIX_KEY = "sela.automix";

function readInitial(): number {
  try {
    const raw = Number(localStorage.getItem(STORAGE_KEY) ?? "0");
    return Number.isFinite(raw) ? Math.max(0, Math.min(12, Math.round(raw))) : 0;
  } catch {
    return 0;
  }
}

function readInitialAutoMix(): boolean {
  try {
    return localStorage.getItem(AUTOMIX_KEY) === "1";
  } catch {
    return false;
  }
}

export const crossfadeStore = $state({
  secs: readInitial(),
  automix: readInitialAutoMix(),
});

let initialized = false;
let transitioning = false;
let lastTrackKey = "";
let fadeInTimer: ReturnType<typeof setInterval> | null = null;
let targetVolume = 100;

export function getCrossfadeSecs(): number {
  return crossfadeStore.secs;
}

export function setCrossfadeSecs(value: number) {
  const clamped = Math.max(0, Math.min(12, Math.round(value)));
  crossfadeStore.secs = clamped;
  try {
    localStorage.setItem(STORAGE_KEY, String(clamped));
  } catch {
    // ignore
  }
}

export function setAutoMix(enabled: boolean) {
  crossfadeStore.automix = Boolean(enabled);
  try {
    localStorage.setItem(AUTOMIX_KEY, enabled ? "1" : "0");
  } catch {
    // ignore
  }
}

function clearFadeIn() {
  if (fadeInTimer !== null) {
    clearInterval(fadeInTimer);
    fadeInTimer = null;
  }
}

async function runCrossfadeOutAndAdvance(secs: number, useEqualPower: boolean) {
  transitioning = true;
  clearFadeIn();
  const baseVol = Math.max(10, Math.min(100, playback.state?.volume ?? 100));
  targetVolume = baseVol;

  const fadeOutDurationMs = Math.max(
    700,
    Math.min(secs * 1000 * (useEqualPower ? 0.72 : 0.65), 5500),
  );
  const steps = Math.max(8, Math.round(fadeOutDurationMs / 120));
  const stepMs = fadeOutDurationMs / steps;

  for (let i = 1; i <= steps; i += 1) {
    if (
      playback.state?.paused ||
      (crossfadeStore.secs === 0 && !crossfadeStore.automix)
    ) {
      transitioning = false;
      void invoke("set_volume", { volume: baseVol }).catch(() => {});
      return;
    }
    const p = i / steps;
    const gain = useEqualPower
      ? Math.cos((p * Math.PI) / 2)
      : Math.pow(1 - p, 1.35);
    const nextVol = Math.max(4, Math.round(baseVol * gain));
    void invoke("set_volume", { volume: nextVol }).catch(() => {});
    await new Promise((r) => setTimeout(r, stepMs));
  }

  try {
    await changePlayback("playback_next");
  } catch {
    void invoke("set_volume", { volume: baseVol }).catch(() => {});
    transitioning = false;
    return;
  }

  const fadeInMs = Math.max(
    600,
    Math.min(secs * 1000 * (useEqualPower ? 0.62 : 0.55), 4200),
  );
  const inSteps = Math.max(8, Math.round(fadeInMs / 120));
  let step = 0;
  let waited = 0;
  fadeInTimer = setInterval(() => {
    if (playback.loading || playback.state?.loading) {
      waited += 1;
      if (waited < 40) return;
    }
    step += 1;
    const p = Math.min(1, step / inSteps);
    const gain = useEqualPower
      ? Math.sin((p * Math.PI) / 2)
      : Math.pow(p, 0.85);
    const vol = Math.min(
      targetVolume,
      Math.max(5, Math.round(targetVolume * gain)),
    );
    void invoke("set_volume", { volume: vol }).catch(() => {});
    if (p >= 1) {
      clearFadeIn();
      transitioning = false;
    }
  }, fadeInMs / inSteps);
}

export function initializeCrossfade() {
  if (initialized) return;
  initialized = true;

  void platform
    .then(async (p) => {
      if (p === "android") return;
      try {
        const fx = await invoke<{ crossfadeSecs?: number; automix?: boolean }>(
          "get_audio_effects",
        );
        if (typeof fx.crossfadeSecs === "number") {
          setCrossfadeSecs(fx.crossfadeSecs);
        }
        if (typeof fx.automix === "boolean") {
          setAutoMix(fx.automix);
        }
      } catch {
        // ignore
      }
    })
    .catch(() => {});

  window.addEventListener("playback-state", () => {
    if ((crossfadeStore.secs <= 0 && !crossfadeStore.automix) || transitioning) {
      return;
    }
    const st = playback.state;
    if (!st || st.paused || st.loading || st.ended) return;
    if (!st.duration || st.duration < 25 || st.position === null) return;
    if (st.repeat === "song" || st.repeat === "once") return;
    const trackKey = `${st.entryId ?? ""}:${st.track?.id ?? ""}`;
    if (!trackKey || trackKey === lastTrackKey) return;

    const effectiveSecs =
      crossfadeStore.secs > 0
        ? crossfadeStore.secs
        : crossfadeStore.automix
          ? st.duration > 90
            ? 6
            : 3
          : 0;
    if (effectiveSecs <= 0) return;

    const remaining = st.duration - st.position;
    if (remaining > 0.6 && remaining <= effectiveSecs) {
      lastTrackKey = trackKey;
      void runCrossfadeOutAndAdvance(effectiveSecs, crossfadeStore.automix);
    }
  });

  window.addEventListener("playback-changed", () => {
    const currentKey = `${playback.current?.entry_id ?? ""}:${playback.current?.track.id ?? ""}`;
    if (currentKey !== lastTrackKey && !transitioning) {
      lastTrackKey = "";
    }
  });
}
