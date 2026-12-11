import { invoke } from "@tauri-apps/api/core";
import { changePlayback, playback, playTrack } from "./playback.svelte";
import { submitTrackFeedback, getTrackFeedback } from "./genreDiscovery.svelte";
import { getSavedSession, resumeSavedSession } from "./lastSession";
import { showToast } from "./toast.svelte";
import { translate, resolveLocale } from "./translations";

let initialized = false;
let lastNonZeroVolume = 80;

function trNow(key: string): string {
  const lang = document.documentElement.lang || "id";
  const locale = resolveLocale(lang, navigator.language);
  return translate(locale, key);
}

function isEditableTarget(target: EventTarget | null): boolean {
  if (!(target instanceof HTMLElement)) return false;
  const tag = target.tagName;
  if (tag === "INPUT" || tag === "TEXTAREA" || tag === "SELECT") return true;
  return target.isContentEditable;
}

export async function toggleMuteVolume(): Promise<number> {
  const current = playback.state?.volume ?? 100;
  let next: number;
  if (current > 0) {
    lastNonZeroVolume = Math.max(10, Math.round(current));
    next = 0;
  } else {
    next = lastNonZeroVolume;
  }
  await invoke("set_volume", { volume: next });
  return next;
}

export function initializeKeyboardShortcuts() {
  if (initialized) return;
  initialized = true;

  window.addEventListener("keydown", (event) => {
    if (document.querySelector("dialog[open]")) return;
    if (isEditableTarget(event.target)) return;
    if (event.ctrlKey || event.metaKey || event.altKey) return;

    const key = event.key;

    if (key === "?" || (key === "/" && event.shiftKey)) {
      event.preventDefault();
      window.dispatchEvent(new Event("open-shortcuts-dialog"));
      return;
    }

    if (key === " ") {
      event.preventDefault();
      const st = playback.state;
      const saved = getSavedSession();
      if (!st || !st.track || st.position === null || st.ended || st.error) {
        if (playback.current) {
          void playTrack(playback.current.track, playback.current.entry_id).catch(() => {});
        } else if (saved) {
          void resumeSavedSession(saved).catch(() => {});
        }
      } else {
        void invoke("set_paused", { paused: !st.paused }).catch(() => {});
      }
      return;
    }

    if (key === "ArrowLeft" && event.shiftKey) {
      event.preventDefault();
      void changePlayback("playback_previous").catch(() => {});
      return;
    }

    if (key === "ArrowRight" && event.shiftKey) {
      event.preventDefault();
      void changePlayback("playback_next").catch(() => {});
      return;
    }

    if (key === "ArrowLeft" || key === "ArrowRight") {
      const st = playback.state;
      if (!st || st.position === null || !st.duration) return;
      event.preventDefault();
      const delta = key === "ArrowRight" ? 5 : -5;
      const next = Math.max(0, Math.min(st.duration - 0.5, st.position + delta));
      void invoke("seek", { seconds: next }).catch(() => {});
      return;
    }

    if (key === "ArrowUp" || key === "ArrowDown") {
      const st = playback.state;
      if (!st) return;
      event.preventDefault();
      const delta = key === "ArrowUp" ? 5 : -5;
      const next = Math.max(0, Math.min(100, Math.round((st.volume ?? 100) + delta)));
      if (next > 0) lastNonZeroVolume = next;
      void invoke("set_volume", { volume: next }).catch(() => {});
      return;
    }

    if (key.toLowerCase() === "m") {
      event.preventDefault();
      void toggleMuteVolume()
        .then((vol) => showToast(vol === 0 ? trNow("Suara dibisukan") : `${trNow("Volume")}: ${vol}%`))
        .catch(() => {});
      return;
    }

    if (key.toLowerCase() === "l") {
      const track = playback.selected ?? playback.current?.track;
      if (!track) return;
      event.preventDefault();
      const currentSig = getTrackFeedback(track.id);
      const nextSig = currentSig === 1 ? 0 : 1;
      void submitTrackFeedback(track, nextSig)
        .then(() =>
          showToast(
            nextSig === 1
              ? trNow("Ditambahkan ke Lagu yang Disukai")
              : trNow("Dihapus dari Lagu yang Disukai"),
          ),
        )
        .catch(() => {});
      return;
    }

    if (key.toLowerCase() === "q") {
      event.preventDefault();
      window.dispatchEvent(new Event("toggle-queue"));
      return;
    }

    if (key.toLowerCase() === "f") {
      if (playback.current || playback.selected) {
        event.preventDefault();
        window.dispatchEvent(new Event("toggle-now-playing"));
      }
    }
  });
}
