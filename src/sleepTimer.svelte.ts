import { invoke } from "@tauri-apps/api/core";
import { playback } from "./playback.svelte";

export type SleepTimerMode = "off" | "countdown" | "end-of-track";

export type SleepTimerSnapshot = {
  mode: SleepTimerMode;
  remainingSeconds: number;
  endAt: number | null;
  fading: boolean;
  targetTrackId: string | null;
};

export const sleepTimer = $state<SleepTimerSnapshot>({
  mode: "off",
  remainingSeconds: 0,
  endAt: null,
  fading: false,
  targetTrackId: null,
});

let tickTimer: ReturnType<typeof setInterval> | null = null;
let fadeTimer: ReturnType<typeof setInterval> | null = null;
let savedVolume: number | null = null;
let initialized = false;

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
  sleepTimer.mode = "off";
  sleepTimer.remainingSeconds = 0;
  sleepTimer.endAt = null;
  sleepTimer.fading = false;
  sleepTimer.targetTrackId = null;
  savedVolume = null;
  try {
    await invoke("set_paused", { paused: true });
    setTimeout(() => {
      void invoke("set_volume", {
        volume: Math.max(5, Math.min(100, baseVolume)),
      }).catch(() => {});
    }, 350);
  } catch {
    // ignore
  }
}

function beginFadeOut() {
  if (sleepTimer.fading) return;
  const startVolume = playback.state?.volume ?? 100;
  savedVolume = startVolume;
  sleepTimer.fading = true;

  if (playback.state?.paused) {
    void finishSleepTimer();
    return;
  }

  const steps = 16;
  const stepMs = 500;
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
  if (sleepTimer.mode !== "end-of-track") return;
  const currentId = playback.current?.track.id ?? playback.state?.track?.id ?? null;
  if (sleepTimer.targetTrackId && currentId && currentId !== sleepTimer.targetTrackId) {
    void finishSleepTimer();
  }
}

function handlePlaybackState() {
  if (sleepTimer.mode !== "end-of-track") return;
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
  sleepTimer.mode = "countdown";
  sleepTimer.remainingSeconds = totalSecs;
  sleepTimer.endAt = endAt;
  sleepTimer.fading = false;
  sleepTimer.targetTrackId = null;

  tickTimer = setInterval(() => {
    if (!sleepTimer.endAt) return;
    const rem = Math.max(0, Math.ceil((sleepTimer.endAt - Date.now()) / 1000));
    if (rem <= 8 && !sleepTimer.fading) {
      sleepTimer.remainingSeconds = rem;
      beginFadeOut();
      return;
    }
    if (rem <= 0) {
      void finishSleepTimer();
      return;
    }
    if (rem !== sleepTimer.remainingSeconds) {
      sleepTimer.remainingSeconds = rem;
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
  sleepTimer.mode = "end-of-track";
  sleepTimer.remainingSeconds = 0;
  sleepTimer.endAt = null;
  sleepTimer.fading = false;
  sleepTimer.targetTrackId = currentId;
}

export function cancelSleepTimer() {
  clearTimers();
  const restore = savedVolume;
  savedVolume = null;
  sleepTimer.mode = "off";
  sleepTimer.remainingSeconds = 0;
  sleepTimer.endAt = null;
  sleepTimer.fading = false;
  sleepTimer.targetTrackId = null;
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
