import { useSyncExternalStore } from "react";
import { invoke } from "@tauri-apps/api/core";
import { playback } from "./playback";

export type SleepTimerMode = "off" | "countdown" | "end-of-track";

export type SleepTimerSnapshot = {
  mode: SleepTimerMode;
  remainingSeconds: number;
  endAt: number | null;
  fading: boolean;
  targetTrackId: string | null;
};

let state: SleepTimerSnapshot = {
  mode: "off",
  remainingSeconds: 0,
  endAt: null,
  fading: false,
  targetTrackId: null,
};

const listeners = new Set<() => void>();
let tickTimer: ReturnType<typeof setInterval> | null = null;
let fadeTimer: ReturnType<typeof setInterval> | null = null;
let savedVolume: number | null = null;
let initialized = false;

function emit() {
  for (const fn of listeners) fn();
}

function clearTimers() {
  if (tickTimer !== null) {
    clearInterval(tickTimer);
    tickTimer = null;
  }
  if (fadeTimer !== null) {
    clearInterval(fadeTimer);
    fadeTimer = null;
  }
}

async function finishSleepTimer() {
  clearTimers();
  const baseVolume = savedVolume ?? playback.state?.volume ?? 100;
  state = {
    mode: "off",
    remainingSeconds: 0,
    endAt: null,
    fading: false,
    targetTrackId: null,
  };
  savedVolume = null;
  emit();
  try {
    await invoke("set_paused", { paused: true });
    // Restore original volume cleanly after pausing so the next listening session isn't muted.
    setTimeout(() => {
      void invoke("set_volume", { volume: Math.max(5, Math.min(100, baseVolume)) }).catch(() => {});
    }, 350);
  } catch {
    // ignore if player is already idle
  }
}

function beginFadeOut() {
  if (state.fading) return;
  const startVolume = playback.state?.volume ?? 100;
  savedVolume = startVolume;
  state = { ...state, fading: true };
  emit();

  if (playback.state?.paused) {
    void finishSleepTimer();
    return;
  }

  const steps = 16;
  const stepMs = 500; // 8 seconds smooth fade-out
  let step = 0;

  fadeTimer = setInterval(() => {
    step += 1;
    const progress = Math.min(1, step / steps);
    const eased = Math.pow(1 - progress, 1.6);
    const nextVol = Math.max(0, Math.round(startVolume * eased));
    void invoke("set_volume", { volume: nextVol }).catch(() => {});
    if (progress >= 1) {
      void finishSleepTimer();
    }
  }, stepMs);
}

function handlePlaybackChange() {
  if (state.mode !== "end-of-track") return;
  const currentId = playback.current?.track.id ?? playback.state?.track?.id ?? null;
  if (state.targetTrackId && currentId && currentId !== state.targetTrackId) {
    void finishSleepTimer();
  }
}

function handlePlaybackState() {
  if (state.mode !== "end-of-track") return;
  const st = playback.state;
  if (!st) return;
  if (st.ended) {
    void finishSleepTimer();
    return;
  }
  if (
    !st.paused &&
    st.duration &&
    st.duration > 15 &&
    st.position !== null &&
    st.duration - st.position <= 1.2
  ) {
    void finishSleepTimer();
  }
}

export function initializeSleepTimer() {
  if (initialized) return;
  initialized = true;
  window.addEventListener("playback-changed", handlePlaybackChange);
  window.addEventListener("playback-state", handlePlaybackState);
}

export function startSleepTimerMinutes(minutes: number) {
  initializeSleepTimer();
  clearTimers();
  if (savedVolume !== null) {
    void invoke("set_volume", { volume: savedVolume }).catch(() => {});
    savedVolume = null;
  }
  const clamped = Math.max(1, Math.min(180, Math.round(minutes)));
  const totalSecs = clamped * 60;
  const endAt = Date.now() + totalSecs * 1000;
  state = {
    mode: "countdown",
    remainingSeconds: totalSecs,
    endAt,
    fading: false,
    targetTrackId: null,
  };
  emit();

  tickTimer = setInterval(() => {
    if (!state.endAt) return;
    const rem = Math.max(0, Math.ceil((state.endAt - Date.now()) / 1000));
    if (rem <= 8 && !state.fading) {
      state = { ...state, remainingSeconds: rem };
      emit();
      beginFadeOut();
      return;
    }
    if (rem <= 0) {
      void finishSleepTimer();
      return;
    }
    if (rem !== state.remainingSeconds) {
      state = { ...state, remainingSeconds: rem };
      emit();
    }
  }, 500);
}

export function startSleepTimerEndOfTrack() {
  initializeSleepTimer();
  clearTimers();
  if (savedVolume !== null) {
    void invoke("set_volume", { volume: savedVolume }).catch(() => {});
    savedVolume = null;
  }
  const currentId = playback.current?.track.id ?? playback.state?.track?.id ?? null;
  state = {
    mode: "end-of-track",
    remainingSeconds: 0,
    endAt: null,
    fading: false,
    targetTrackId: currentId,
  };
  emit();
}

export function cancelSleepTimer() {
  clearTimers();
  const restore = savedVolume;
  savedVolume = null;
  state = {
    mode: "off",
    remainingSeconds: 0,
    endAt: null,
    fading: false,
    targetTrackId: null,
  };
  emit();
  if (restore !== null) {
    void invoke("set_volume", { volume: restore }).catch(() => {});
  }
}

export function formatSleepCountdown(seconds: number): string {
  const hrs = Math.floor(seconds / 3600);
  const mins = Math.floor((seconds % 3600) / 60);
  const secs = Math.floor(seconds % 60);
  if (hrs > 0) {
    return `${hrs}:${mins.toString().padStart(2, "0")}:${secs.toString().padStart(2, "0")}`;
  }
  return `${mins}:${secs.toString().padStart(2, "0")}`;
}

export function useSleepTimer(): SleepTimerSnapshot {
  return useSyncExternalStore(
    (cb) => {
      listeners.add(cb);
      return () => listeners.delete(cb);
    },
    () => state,
  );
}
