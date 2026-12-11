import { invoke } from "@tauri-apps/api/core";
import { playback } from "./playback.svelte";

export type LyricWord = {
  text: string;
  start: number;
  end: number;
  bg?: boolean;
};

type RawWordLine = {
  time: number;
  end?: number;
  text: string;
  words: LyricWord[];
};

type LyricResult = {
  syncedLyrics?: string | null;
  plainLyrics?: string | null;
  wordLines?: RawWordLine[] | null;
  instrumental?: boolean;
};

type NativeState = {
  trackId: string;
  status: "idle" | "loading" | "ready" | "unavailable" | "error";
  result: LyricResult | null;
  error: string | null;
  resolvedProvider?: string | null;
  selectedProvider?: string;
  providers?: {
    id: string;
    name: string;
    status: string;
    error?: string | null;
    synced: boolean;
  }[];
};

export type LyricLine = { time: number; end?: number; text: string; words?: LyricWord[] };
export type LyricSnapshot = NativeState & { lines: LyricLine[]; wordSynced: boolean };

export const lyricStore = $state<LyricSnapshot>({
  trackId: "",
  status: "idle",
  result: null,
  error: null,
  lines: [],
  wordSynced: false,
});

let initialized = false,
  key = "",
  generation = 0,
  busy = false,
  timer: number | undefined,
  lastDuration: number | null = null;

function parseEnhancedWords(raw: string, lineTime: number): { text: string; words?: LyricWord[] } {
  const matches = [...raw.matchAll(/<(\d+):(\d+(?:\.\d+)?)>([^<]*)/g)];
  if (!matches.length) return { text: raw.trim() };
  const words: LyricWord[] = [];
  for (let i = 0; i < matches.length; i += 1) {
    const start = Number(matches[i][1]) * 60 + Number(matches[i][2]);
    const text = matches[i][3];
    const nextStart =
      i + 1 < matches.length
        ? Number(matches[i + 1][1]) * 60 + Number(matches[i + 1][2])
        : start + 0.45;
    if (text) {
      words.push({ text, start, end: Math.max(start + 0.08, nextStart) });
    }
  }
  const joined = words.map((w) => w.text).join("").trim();
  return words.length > 0
    ? { text: joined || raw.replace(/<\d+:\d+(?:\.\d+)?>/g, "").trim(), words }
    : { text: raw.replace(/<\d+:\d+(?:\.\d+)?>/g, "").trim() };
}

export function parseLyrics(text: string): LyricLine[] {
  const lines: LyricLine[] = [];
  for (const line of text.split("\n")) {
    const stamps = [...line.matchAll(/\[(\d+):(\d+(?:\.\d+)?)\]/g)];
    const rawBody = line.replace(/\[\d+:\d+(?:\.\d+)?\]/g, "");
    for (const stamp of stamps) {
      const seconds = Number(stamp[2]);
      if (seconds < 60) {
        const lineTime = Number(stamp[1]) * 60 + seconds;
        const parsed = parseEnhancedWords(rawBody, lineTime);
        lines.push({ time: lineTime, text: parsed.text, words: parsed.words });
      }
    }
  }
  return lines.sort((a, b) => a.time - b.time);
}

function buildLines(result: LyricResult | null): { lines: LyricLine[]; wordSynced: boolean } {
  if (result?.wordLines && result.wordLines.length > 0) {
    const lines = result.wordLines
      .map((wl) => ({
        time: wl.time,
        end: wl.end,
        text: wl.text,
        words: wl.words,
      }))
      .sort((a, b) => a.time - b.time);
    return { lines, wordSynced: true };
  }
  const lines = parseLyrics(result?.syncedLyrics ?? "");
  const wordSynced = lines.some((l) => l.words && l.words.length > 0);
  return { lines, wordSynced };
}

function publish(state: NativeState) {
  const sameSource =
    state.result?.syncedLyrics === lyricStore.result?.syncedLyrics &&
    (state.result?.wordLines?.length ?? 0) === (lyricStore.result?.wordLines?.length ?? 0);
  const built = sameSource
    ? { lines: lyricStore.lines, wordSynced: lyricStore.wordSynced }
    : buildLines(state.result);
  lyricStore.trackId = state.trackId;
  lyricStore.status = state.status;
  lyricStore.result = state.result;
  lyricStore.error = state.error;
  lyricStore.resolvedProvider = state.resolvedProvider;
  lyricStore.selectedProvider = state.selectedProvider;
  lyricStore.providers = state.providers;
  lyricStore.lines = built.lines;
  lyricStore.wordSynced = built.wordSynced;
}

async function refresh() {
  if (busy || !lyricStore.trackId) return;
  busy = true;
  const request = generation,
    trackId = lyricStore.trackId;
  try {
    const duration =
      playback.state?.track?.id === trackId &&
      !playback.loading &&
      !playback.state.loading
        ? playback.state.duration
        : null;
    const state = await invoke<NativeState>("lyric_state", {
      trackId,
      duration,
    });
    if (request === generation && state.trackId === trackId) publish(state);
  } catch {
    if (request === generation) {
      publish({ trackId, status: "error", error: "provider", result: null });
    }
  } finally {
    busy = false;
    if (request !== generation) {
      void refresh();
      return;
    }
    if (
      lyricStore.status === "loading" ||
      lyricStore.status === "idle" ||
      lyricStore.providers?.some((provider) => provider.status === "loading")
    ) {
      timer = window.setTimeout(() => void refresh(), 1000);
    } else if (lyricStore.status === "error" || lyricStore.status === "unavailable") {
      timer = window.setTimeout(
        () => {
          if (request !== generation) return;
          const track = playback.selected ?? playback.current?.track;
          if (!track || track.id !== trackId) return;
          void invoke("prepare_lyrics", {
            trackId,
            title: track.title,
            artist: track.channel ?? "",
          })
            .then(() => {
              if (request === generation) void refresh();
            })
            .catch(() => {
              if (request === generation) void refresh();
            });
        },
        lyricStore.status === "unavailable" ? 301000 : 61000,
      );
    }
  }
}

function update() {
  const track = playback.selected ?? playback.current?.track;
  const next = track
    ? JSON.stringify([track.id, track.title, track.channel ?? ""])
    : "";
  if (next !== key) {
    key = next;
    generation++;
    lastDuration = null;
    clearTimeout(timer);
    publish({
      trackId: track?.id ?? "",
      status: track ? "loading" : "idle",
      result: null,
      error: null,
    });
    if (!track) return;
    const request = generation;
    void invoke("prepare_lyrics", {
      trackId: track.id,
      title: track.title,
      artist: track.channel ?? "",
    })
      .then(() => {
        if (request === generation) void refresh();
      })
      .catch(() => {
        if (request === generation) {
          publish({
            trackId: track.id,
            status: "error",
            error: "provider",
            result: null,
          });
        }
      });
  } else if (
    track &&
    playback.state?.track?.id === track.id &&
    !playback.loading &&
    !playback.state.loading
  ) {
    const duration = playback.state.duration;
    if (duration && duration !== lastDuration) {
      lastDuration = duration;
      clearTimeout(timer);
      void refresh();
    }
  }
}

export async function selectLyricProvider(provider: string, retry = false) {
  const trackId = lyricStore.trackId,
    request = generation;
  if (!trackId) return;
  await invoke("select_lyric_provider", { trackId, provider, retry });
  if (request !== generation || lyricStore.trackId !== trackId) return;
  generation++;
  clearTimeout(timer);
  await refresh();
}

export async function searchLyricsOverride(title: string, artist: string) {
  const trackId = lyricStore.trackId,
    request = generation;
  if (!trackId) return;
  await invoke("search_lyrics_override", { trackId, title, artist });
  if (request !== generation || lyricStore.trackId !== trackId) return;
  generation++;
  clearTimeout(timer);
  await refresh();
}

export function initializeLyrics() {
  if (initialized) return;
  initialized = true;
  window.addEventListener("playback-changed", update);
  window.addEventListener("playback-state", update);
  update();
}
