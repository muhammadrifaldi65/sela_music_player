import { invoke } from "@tauri-apps/api/core";
import type { RepeatMode } from "./advance";
import { rememberTrackArtwork } from "./artwork";

export type Track = {
  id: string;
  title: string;
  channel?: string | null;
  thumbnail?: string | null;
};
export type Entry = { entry_id: number; track: Track };
export type AudioInfo = {
  codec: string;
  sampleRate?: number | null;
  bitrateKbps?: number | null;
  bitDepth?: number | null;
  sourceId?: string | null;
  sourceName?: string | null;
  sourceKind?: string | null;
  qualityLabel?: string | null;
  artworkUrl?: string | null;
  lossless: boolean;
};
export type MultiSourceTrack = {
  id: string;
  title: string;
  artist: string;
  album?: string | null;
  thumbnail?: string | null;
  durationSec?: number | null;
  sourceId: string;
  sourceName: string;
  sourceKind: "addon" | "jiosaavn" | "youtube";
  qualityBadge?: string | null;
  isLossless: boolean;
  directUrl?: string | null;
  codec?: string | null;
  kbps?: number | null;
  sampleRate?: number | null;
  bitDepth?: number | null;
};
export type MultiSourceShelf = {
  id: string;
  title: string;
  subtitle: string;
  sourceKind: string;
  items: MultiSourceTrack[];
};
export type StreamOption = {
  id: string;
  sourceId: string;
  sourceName: string;
  sourceKind: "addon" | "jiosaavn" | "youtube";
  codec: string;
  kbps?: number | null;
  sampleRate?: number | null;
  bitDepth?: number | null;
  isLossless: boolean;
  qualityLabel: string;
  available: boolean;
  note?: string | null;
  url?: string | null;
};
export type PlaybackState = {
  position: number | null;
  duration: number | null;
  volume: number;
  paused: boolean;
  ended: boolean;
  loading?: boolean;
  error?: string | null;
  track?: Track | null;
  entryId?: number | null;
  repeat?: RepeatMode;
  autoplay?: boolean;
  mode?: "audio" | "video";
  historyRevision?: number;
  audioInfo?: AudioInfo | null;
};

export const playback = $state<{
  current: Entry | null;
  selected: Track | null;
  loading: boolean;
  requesting: boolean;
  revision: number;
  mode: "audio" | "video";
  state: PlaybackState | null;
}>({
  current: null,
  selected: null,
  loading: false,
  requesting: false,
  revision: 0,
  mode: "audio",
  state: null,
});

export const platform = invoke<string>("platform");

async function startEntry(entry: Entry, request: number) {
  const mobile = (await platform) === "android";
  if (request !== playback.revision) return;
  await invoke(
    "play",
    mobile
      ? { videoId: entry.track.id, entryId: entry.entry_id }
      : {
          videoId: entry.track.id,
          entryId: entry.entry_id,
          track: entry.track,
        },
  );
  if (request !== playback.revision) return;
  if (mobile) {
    await invoke("set_paused", { paused: false });
    if (request !== playback.revision) return;
    await invoke("select_queue_entry", { id: entry.entry_id });
  }
  if (request === playback.revision) {
    playback.current = entry;
    if (mobile) window.dispatchEvent(new Event("history-changed"));
  }
}

export async function playPlaylist(playlistId: number) {
  const request = ++playback.revision;
  playback.requesting = true;
  playback.loading = true;
  playback.selected = null;
  window.dispatchEvent(new Event("playback-changed"));
  try {
    const entries = await invoke<Entry[]>("replace_queue_from_playlist", {
      playlistId,
    });
    window.dispatchEvent(new Event("queue-changed"));
    if (request !== playback.revision) return;
    if (!entries.length) throw new Error("Playlist tidak memiliki lagu.");
    playback.selected = entries[0].track;
    window.dispatchEvent(new Event("playback-changed"));
    await startEntry(entries[0], request);
  } catch (error) {
    if (request === playback.revision) throw error;
  } finally {
    if (request === playback.revision) {
      playback.requesting = false;
      playback.loading = false;
      playback.selected = null;
      window.dispatchEvent(new Event("playback-changed"));
    }
  }
}

export async function playTrack(track: Track, entryId?: number) {
  const request = ++playback.revision;
  playback.requesting = true;
  playback.loading = true;
  playback.selected = track;
  window.dispatchEvent(new Event("playback-changed"));
  try {
    const id =
      entryId ??
      (await invoke<number>("enqueue", {
        track: { ...track, channel: track.channel ?? null },
      }));
    window.dispatchEvent(new Event("queue-changed"));
    if (request === playback.revision) {
      await startEntry({ entry_id: id, track }, request);
    }
  } catch (error) {
    if (request === playback.revision) throw error;
  } finally {
    if (request === playback.revision) {
      playback.requesting = false;
      playback.loading = false;
      playback.selected = null;
      window.dispatchEvent(new Event("playback-changed"));
    }
  }
}

export async function playMultiSourceTrack(item: MultiSourceTrack) {
  rememberTrackArtwork(item.id, item.thumbnail);
  const track: Track = {
    id: item.id,
    title: item.title,
    channel: item.artist,
    thumbnail: item.thumbnail ?? null,
  };
  const mobile = (await platform) === "android";
  if (mobile || !item.directUrl) {
    return playTrack(track);
  }
  const request = ++playback.revision;
  playback.requesting = true;
  playback.loading = true;
  playback.selected = track;
  window.dispatchEvent(new Event("playback-changed"));
  try {
    const entryId = await invoke<number>("enqueue", {
      track: { id: track.id, title: track.title, channel: track.channel ?? null },
    });
    window.dispatchEvent(new Event("queue-changed"));
    if (request !== playback.revision) return;
    await invoke("play_direct_stream", {
      track: { id: track.id, title: track.title, channel: track.channel ?? null },
      entryId,
      streamUrl: item.directUrl,
      audioInfo: {
        codec: item.codec ?? (item.isLossless ? "FLAC" : "AAC"),
        bitrateKbps: item.kbps ?? null,
        sampleRate: item.sampleRate ?? 44100,
        bitDepth: item.bitDepth ?? 16,
        lossless: item.isLossless,
        sourceId: item.sourceId,
        sourceName: item.sourceName,
        sourceKind: item.sourceKind,
        qualityLabel: item.qualityBadge ?? item.sourceName,
      },
    });
    if (request === playback.revision) {
      playback.current = { entry_id: entryId, track };
    }
  } catch (error) {
    if (request === playback.revision) throw error;
  } finally {
    if (request === playback.revision) {
      playback.requesting = false;
      playback.loading = false;
      playback.selected = null;
      window.dispatchEvent(new Event("playback-changed"));
    }
  }
}

export async function switchActiveStream(opt: StreamOption) {
  await invoke("switch_active_stream", {
    sourceKind: opt.sourceKind,
    sourceId: opt.sourceId,
    sourceName: opt.sourceName,
    streamUrl: opt.url ?? null,
    audioInfo: {
      codec: opt.codec,
      bitrateKbps: opt.kbps ?? null,
      sampleRate: opt.sampleRate ?? null,
      bitDepth: opt.bitDepth ?? null,
      lossless: opt.isLossless,
      sourceId: opt.sourceId,
      sourceName: opt.sourceName,
      sourceKind: opt.sourceKind,
      qualityLabel: opt.qualityLabel,
    },
  });
  window.dispatchEvent(new Event("playback-changed"));
}

export async function changePlayback(
  command: "playback_previous" | "playback_next" | "set_video_mode",
  mode?: "audio" | "video",
) {
  const request = ++playback.revision;
  playback.requesting = true;
  playback.loading = true;
  playback.selected = null;
  window.dispatchEvent(new Event("playback-changed"));
  try {
    await invoke(command, mode ? { mode } : undefined);
  } catch (error) {
    if (request === playback.revision) throw error;
  } finally {
    if (request === playback.revision) {
      playback.requesting = false;
      playback.loading = false;
      window.dispatchEvent(new Event("playback-changed"));
    }
  }
}
