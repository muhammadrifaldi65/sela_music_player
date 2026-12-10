import { useSyncExternalStore } from "react";
import { invoke } from "@tauri-apps/api/core";
import { playback } from "./playback";

export type AbLoopSnapshot = {
  trackId: string | null;
  pointA: number | null;
  pointB: number | null;
};

let state: AbLoopSnapshot = {
  trackId: null,
  pointA: null,
  pointB: null,
};

const listeners = new Set<() => void>();
let initialized = false;
let lastSeekAt = 0;

function emit() {
  for (const fn of listeners) fn();
}

export function formatLoopTime(seconds: number | null): string {
  if (seconds === null || !Number.isFinite(seconds)) return "--:--";
  const m = Math.floor(seconds / 60);
  const s = Math.floor(seconds % 60);
  return `${m}:${s.toString().padStart(2, "0")}`;
}

export function setLoopA() {
  const st = playback.state;
  const trackId = st?.track?.id ?? playback.current?.track.id ?? null;
  if (!trackId || st?.position == null) return;
  const pos = Math.max(0, st.position);
  const nextB = state.trackId === trackId && state.pointB !== null && state.pointB > pos + 1 ? state.pointB : null;
  state = { trackId, pointA: pos, pointB: nextB };
  emit();
}

export function setLoopB() {
  const st = playback.state;
  const trackId = st?.track?.id ?? playback.current?.track.id ?? null;
  if (!trackId || st?.position == null) return;
  const pos = Math.max(0, st.position);
  const baseA = state.trackId === trackId && state.pointA !== null ? state.pointA : 0;
  if (pos <= baseA + 1) return;
  state = { trackId, pointA: baseA, pointB: pos };
  emit();
}

export function clearAbLoop() {
  if (state.pointA === null && state.pointB === null) return;
  state = { trackId: null, pointA: null, pointB: null };
  emit();
}

export function initializeAbLoop() {
  if (initialized) return;
  initialized = true;

  window.addEventListener("playback-changed", () => {
    const activeId = playback.current?.track.id ?? playback.state?.track?.id ?? null;
    if (state.trackId && activeId && state.trackId !== activeId) {
      clearAbLoop();
    }
  });

  window.addEventListener("playback-state", () => {
    if (state.pointA === null || state.pointB === null) return;
    const st = playback.state;
    if (!st || st.paused || st.loading || st.position === null) return;
    const activeId = st.track?.id ?? playback.current?.track.id ?? null;
    if (state.trackId && activeId && state.trackId !== activeId) {
      clearAbLoop();
      return;
    }
    const now = Date.now();
    if (st.position >= state.pointB && now - lastSeekAt > 900) {
      lastSeekAt = now;
      void invoke("seek", { seconds: state.pointA }).catch(() => {});
    }
  });
}

export function useAbLoop(): AbLoopSnapshot {
  return useSyncExternalStore(
    (cb) => {
      listeners.add(cb);
      return () => listeners.delete(cb);
    },
    () => state,
  );
}
