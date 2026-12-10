import { useSyncExternalStore } from "react";
import { invoke } from "@tauri-apps/api/core";
import { changePlayback, playback, platform } from "./playback";

const STORAGE_KEY = "sela.crossfadeSecs";

function readInitial(): number {
  try {
    const raw = Number(localStorage.getItem(STORAGE_KEY) ?? "0");
    return Number.isFinite(raw) ? Math.max(0, Math.min(10, Math.round(raw))) : 0;
  } catch {
    return 0;
  }
}

let crossfadeSecs = readInitial();
const listeners = new Set<() => void>();
let initialized = false;
let transitioning = false;
let lastTrackKey = "";
let fadeInTimer: ReturnType<typeof setInterval> | null = null;
let targetVolume = 100;

function emit() {
  for (const fn of listeners) fn();
}

export function getCrossfadeSecs(): number {
  return crossfadeSecs;
}

export function setCrossfadeSecs(value: number) {
  const clamped = Math.max(0, Math.min(10, Math.round(value)));
  crossfadeSecs = clamped;
  try {
    localStorage.setItem(STORAGE_KEY, String(clamped));
  } catch {
    // ignore storage errors
  }
  emit();
}

export function useCrossfadeSecs(): number {
  return useSyncExternalStore(
    (cb) => {
      listeners.add(cb);
      return () => listeners.delete(cb);
    },
    () => crossfadeSecs,
  );
}

function clearFadeIn() {
  if (fadeInTimer !== null) {
    clearInterval(fadeInTimer);
    fadeInTimer = null;
  }
}

async function runCrossfadeOutAndAdvance(secs: number) {
  transitioning = true;
  clearFadeIn();
  const baseVol = Math.max(10, Math.min(100, playback.state?.volume ?? 100));
  targetVolume = baseVol;

  const fadeOutDurationMs = Math.max(600, Math.min(secs * 1000 * 0.65, 4500));
  const steps = Math.max(6, Math.round(fadeOutDurationMs / 150));
  const stepMs = fadeOutDurationMs / steps;

  for (let i = 1; i <= steps; i += 1) {
    if (playback.state?.paused || crossfadeSecs === 0) {
      transitioning = false;
      void invoke("set_volume", { volume: baseVol }).catch(() => {});
      return;
    }
    const ratio = 1 - i / steps;
    const nextVol = Math.max(4, Math.round(baseVol * Math.pow(ratio, 1.35)));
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

  // Smooth fade-in on the incoming track (wait until track stops loading so mobile never stutters)
  const fadeInMs = Math.max(500, Math.min(secs * 1000 * 0.55, 3500));
  const inSteps = Math.max(6, Math.round(fadeInMs / 150));
  let step = 0;
  let waited = 0;
  fadeInTimer = setInterval(() => {
    if (playback.loading || playback.state?.loading) {
      waited += 1;
      if (waited < 40) return;
    }
    step += 1;
    const ratio = Math.min(1, step / inSteps);
    const vol = Math.min(targetVolume, Math.max(5, Math.round(targetVolume * Math.pow(ratio, 0.85))));
    void invoke("set_volume", { volume: vol }).catch(() => {});
    if (ratio >= 1) {
      clearFadeIn();
      transitioning = false;
    }
  }, fadeInMs / inSteps);
}

export function initializeCrossfade() {
  if (initialized) return;
  initialized = true;

  // Sync persisted value from desktop audio_fx if available
  void platform
    .then(async (p) => {
      if (p === "android") return;
      try {
        const fx = await invoke<{ crossfadeSecs?: number }>("get_audio_effects");
        if (typeof fx.crossfadeSecs === "number") {
          setCrossfadeSecs(fx.crossfadeSecs);
        }
      } catch {
        // ignore
      }
    })
    .catch(() => {});

  window.addEventListener("playback-state", () => {
    if (crossfadeSecs <= 0 || transitioning) return;
    const st = playback.state;
    if (!st || st.paused || st.loading || st.ended) return;
    if (!st.duration || st.duration < 25 || st.position === null) return;
    if (st.repeat === "song" || st.repeat === "once") return;
    const trackKey = `${st.entryId ?? ""}:${st.track?.id ?? ""}`;
    if (!trackKey || trackKey === lastTrackKey) return;

    const remaining = st.duration - st.position;
    if (remaining > 0.6 && remaining <= crossfadeSecs) {
      lastTrackKey = trackKey;
      void runCrossfadeOutAndAdvance(crossfadeSecs);
    }
  });

  window.addEventListener("playback-changed", () => {
    const currentKey = `${playback.current?.entry_id ?? ""}:${playback.current?.track.id ?? ""}`;
    if (currentKey !== lastTrackKey && !transitioning) {
      lastTrackKey = "";
    }
  });
}
