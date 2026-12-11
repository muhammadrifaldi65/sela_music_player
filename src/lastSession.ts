import { invoke } from "@tauri-apps/api/core";
import { playback, playTrack, type Entry, type Track } from "./playback.svelte";

const STORAGE_KEY = "sela.lastSession.v1";

export type SavedSession = {
  track: Track;
  entryId: number | null;
  position: number;
  updatedAt: number;
};

let cachedSession: SavedSession | null = readFromStorage();
let initialized = false;
let lastWriteAt = 0;

function readFromStorage(): SavedSession | null {
  try {
    const raw = localStorage.getItem(STORAGE_KEY);
    if (!raw) return null;
    const parsed = JSON.parse(raw) as Partial<SavedSession>;
    if (
      !parsed ||
      !parsed.track ||
      typeof parsed.track.id !== "string" ||
      !parsed.track.id ||
      typeof parsed.track.title !== "string"
    ) {
      return null;
    }
    return {
      track: {
        id: parsed.track.id,
        title: parsed.track.title,
        channel: parsed.track.channel ?? null,
      },
      entryId: typeof parsed.entryId === "number" ? parsed.entryId : null,
      position:
        typeof parsed.position === "number" && Number.isFinite(parsed.position)
          ? Math.max(0, parsed.position)
          : 0,
      updatedAt: typeof parsed.updatedAt === "number" ? parsed.updatedAt : Date.now(),
    };
  } catch {
    return null;
  }
}

function writeSession(session: SavedSession) {
  cachedSession = session;
  try {
    localStorage.setItem(STORAGE_KEY, JSON.stringify(session));
  } catch {
    // ignore storage errors
  }
}

export function getSavedSession(): SavedSession | null {
  return cachedSession;
}

export function clearSavedSessionPosition() {
  if (!cachedSession) return;
  writeSession({ ...cachedSession, position: 0, updatedAt: Date.now() });
}

export async function resumeSavedSession(session: SavedSession): Promise<void> {
  let matchingEntryId: number | undefined;
  if (session.entryId != null) {
    try {
      const entries = await invoke<Entry[]>("queue_entries");
      if (
        entries.some(
          (e) =>
            e.entry_id === session.entryId && e.track.id === session.track.id,
        )
      ) {
        matchingEntryId = session.entryId;
      }
    } catch {
      // fallback to enqueuing fresh
    }
  }

  const targetSeconds = session.position > 5 ? session.position : 0;
  let cleanupSeek: (() => void) | null = null;
  if (targetSeconds > 0) {
    let settled = false;
    const trySeek = () => {
      if (settled) return;
      const st = playback.state;
      if (
        st &&
        !st.loading &&
        st.track?.id === session.track.id &&
        st.duration &&
        st.duration > targetSeconds + 1
      ) {
        settled = true;
        cleanupSeek?.();
        void invoke("seek", { seconds: targetSeconds }).catch(() => {});
      }
    };
    const timeout = setTimeout(() => {
      settled = true;
      cleanupSeek?.();
    }, 15000);
    cleanupSeek = () => {
      clearTimeout(timeout);
      window.removeEventListener("playback-state", trySeek);
    };
    window.addEventListener("playback-state", trySeek);
  }

  try {
    await playTrack(session.track, matchingEntryId);
  } catch (error) {
    cleanupSeek?.();
    throw error;
  }
}

export function initializeLastSession() {
  if (initialized) return;
  initialized = true;

  const persistNow = (force = false) => {
    const now = Date.now();
    if (!force && now - lastWriteAt < 4000) return;
    const track = playback.state?.track ?? playback.current?.track;
    if (!track || track.id.startsWith("local:") || track.id.startsWith("content:")) return;
    lastWriteAt = now;
    const pos = playback.state?.position ?? 0;
    const dur = playback.state?.duration ?? null;
    // If near the very end of the track, reset saved position to 0 so next launch starts fresh
    const cleanPos = dur && dur > 10 && dur - pos < 4 ? 0 : Math.floor(Math.max(0, pos));
    writeSession({
      track,
      entryId: playback.state?.entryId ?? playback.current?.entry_id ?? null,
      position: cleanPos,
      updatedAt: now,
    });
  };

  window.addEventListener("playback-changed", () => persistNow(true));
  window.addEventListener("playback-state", () => persistNow(false));
  window.addEventListener("beforeunload", () => persistNow(true));
}
