import { invoke } from "@tauri-apps/api/core";
import { playback } from "./playback.svelte";

export type AbLoopSnapshot = {
  trackId: string | null;
  pointA: number | null;
  pointB: number | null;
};

export const abLoop = $state<AbLoopSnapshot>({
  trackId: null,
  pointA: null,
  pointB: null,
});

let initialized = false;
let lastSeekAt = 0;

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
  const nextB =
    abLoop.trackId === trackId && abLoop.pointB !== null && abLoop.pointB > pos + 1
      ? abLoop.pointB
      : null;
  abLoop.trackId = trackId;
  abLoop.pointA = pos;
  abLoop.pointB = nextB;
}

export function setLoopB() {
  const st = playback.state;
  const trackId = st?.track?.id ?? playback.current?.track.id ?? null;
  if (!trackId || st?.position == null) return;
  const pos = Math.max(0, st.position);
  const baseA = abLoop.trackId === trackId && abLoop.pointA !== null ? abLoop.pointA : 0;
  if (pos <= baseA + 1) return;
  abLoop.trackId = trackId;
  abLoop.pointA = baseA;
  abLoop.pointB = pos;
}

export function clearAbLoop() {
  if (abLoop.pointA === null && abLoop.pointB === null) return;
  abLoop.trackId = null;
  abLoop.pointA = null;
  abLoop.pointB = null;
}

export function initializeAbLoop() {
  if (initialized) return;
  initialized = true;

  window.addEventListener("playback-changed", () => {
    const activeId = playback.current?.track.id ?? playback.state?.track?.id ?? null;
    if (abLoop.trackId && activeId && abLoop.trackId !== activeId) {
      clearAbLoop();
    }
  });

  window.addEventListener("playback-state", () => {
    if (abLoop.pointA === null || abLoop.pointB === null) return;
    const st = playback.state;
    if (!st || st.paused || st.loading || st.position === null) return;
    const activeId = st.track?.id ?? playback.current?.track.id ?? null;
    if (abLoop.trackId && activeId && abLoop.trackId !== activeId) {
      clearAbLoop();
      return;
    }
    const now = Date.now();
    if (st.position >= abLoop.pointB && now - lastSeekAt > 900) {
      lastSeekAt = now;
      void invoke("seek", { seconds: abLoop.pointA }).catch(() => {});
    }
  });
}
