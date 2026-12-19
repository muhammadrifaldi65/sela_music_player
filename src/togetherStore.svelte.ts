import { invoke } from "@tauri-apps/api/core";
import { playback, playTrack, type Track } from "./playback.svelte";

export type TogetherMessage = {
  sender: string;
  text: string;
  tsMs: number;
};

export type TogetherRoomState = {
  role: "host" | "guest" | "idle";
  roomCode: string;
  address: string;
  shareUri: string;
  inviteText: string;
  hostName: string;
  listeners: string[];
  messages: TogetherMessage[];
  track: Track | null;
  position: number;
  duration: number | null;
  paused: boolean;
  updatedAtMs: number;
};

export type RemoteHostInfo = {
  url: string;
  address: string;
  pin: string;
};

export const togetherStore = $state<{
  room: TogetherRoomState | null;
  remote: RemoteHostInfo | null;
  syncError: string;
}>({
  room: null,
  remote: null,
  syncError: "",
});

let pollTimer: ReturnType<typeof setInterval> | null = null;
let polling = false;
let lastSyncedTrackId: string | null = null;
let lastListenerCount = 0;
let lastSeekAt = 0;

function notifyTogetherChanged() {
  window.dispatchEvent(new Event("together-changed"));
}

async function applyGuestSync(state: TogetherRoomState) {
  if (state.role !== "guest") return;
  const hostTrack = state.track;
  if (!hostTrack || !hostTrack.id) return;

  const localTrackId =
    playback.current?.track.id ?? playback.state?.track?.id ?? null;

  if (hostTrack.id !== localTrackId && hostTrack.id !== lastSyncedTrackId) {
    lastSyncedTrackId = hostTrack.id;
    try {
      await playTrack({
        id: hostTrack.id,
        title: hostTrack.title || "Sela",
        channel: hostTrack.channel ?? null,
      });
    } catch {
      lastSyncedTrackId = null;
    }
    return;
  }

  if (playback.loading || playback.requesting) return;

  const localPaused = Boolean(playback.state?.paused);
  if (localPaused !== state.paused) {
    await invoke("set_paused", { paused: state.paused }).catch(() => {});
  }

  if (!state.paused && typeof playback.state?.position === "number") {
    const latencySecs = Math.max(0, Math.min(3, (Date.now() - state.updatedAtMs) / 1000));
    const expectedPos = state.position + latencySecs;
    const drift = Math.abs(playback.state.position - expectedPos);
    const now = Date.now();
    if (drift > 2.4 && now - lastSeekAt > 3500) {
      lastSeekAt = now;
      await invoke("seek", { position: Math.max(0, expectedPos) }).catch(() => {});
    }
  }
}

async function pollTick() {
  if (polling) return;
  polling = true;
  try {
    const next = await invoke<TogetherRoomState | null>("together_state");
    togetherStore.room = next;
    togetherStore.syncError = "";
    if (!next) {
      stopPolling();
      notifyTogetherChanged();
      return;
    }
    if (next.listeners.length !== lastListenerCount) {
      lastListenerCount = next.listeners.length;
      notifyTogetherChanged();
    }
    if (next.role === "guest") {
      await applyGuestSync(next);
    }
  } catch (err) {
    togetherStore.syncError = String(err ?? "");
  } finally {
    polling = false;
  }
}

export function ensureTogetherPolling() {
  if (pollTimer !== null) return;
  pollTimer = setInterval(() => {
    void pollTick();
  }, 1500);
}

function stopPolling() {
  if (pollTimer !== null) {
    clearInterval(pollTimer);
    pollTimer = null;
  }
  lastSyncedTrackId = null;
  lastListenerCount = 0;
}

export async function startTogetherHost(displayName: string): Promise<TogetherRoomState> {
  const room = await invoke<TogetherRoomState>("together_start_host", {
    displayName: displayName.trim() || null,
  });
  togetherStore.room = room;
  togetherStore.syncError = "";
  lastListenerCount = room.listeners.length;
  ensureTogetherPolling();
  notifyTogetherChanged();
  return room;
}

export async function joinTogetherRoom(
  address: string,
  roomCode: string,
  displayName: string,
): Promise<TogetherRoomState> {
  lastSyncedTrackId = null;
  const room = await invoke<TogetherRoomState>("together_join_room", {
    address: address.trim(),
    roomCode: roomCode.trim(),
    displayName: displayName.trim() || null,
  });
  togetherStore.room = room;
  togetherStore.syncError = "";
  lastListenerCount = room.listeners.length;
  ensureTogetherPolling();
  notifyTogetherChanged();
  await applyGuestSync(room);
  return room;
}

export async function sendTogetherChat(text: string): Promise<void> {
  await invoke("together_send_chat", { text });
  await pollTick();
}

export async function stopTogetherRoom(): Promise<void> {
  await invoke("together_stop");
  togetherStore.room = null;
  togetherStore.syncError = "";
  stopPolling();
  notifyTogetherChanged();
}

export async function refreshRemoteStatus(): Promise<RemoteHostInfo | null> {
  try {
    const info = await invoke<RemoteHostInfo | null>("remote_status");
    togetherStore.remote = info;
    return info;
  } catch {
    return togetherStore.remote;
  }
}

export async function startWifiRemote(): Promise<RemoteHostInfo> {
  const info = await invoke<RemoteHostInfo>("remote_start");
  togetherStore.remote = info;
  return info;
}

export async function stopWifiRemote(): Promise<void> {
  await invoke("remote_stop");
  togetherStore.remote = null;
}
