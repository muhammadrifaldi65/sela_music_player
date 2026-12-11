export type DiscordStatusLine = "app" | "line1" | "line2";
export type DiscordLine1 = "title" | "artist";
export type DiscordLine2 = "paused_artist" | "artist" | "title" | "off";
export type DiscordLine3 = "title" | "artist" | "app" | "off";
export type DiscordButtonKind = "listen" | "app" | "off";

export interface DiscordConfig {
  statusLine: DiscordStatusLine;
  appName: string;
  line1: DiscordLine1;
  line2: DiscordLine2;
  cover: boolean;
  badge: boolean;
  line3: DiscordLine3;
  linkLine1: boolean;
  linkLine2: boolean;
  linkCover: boolean;
  timestamps: boolean;
  showPaused: boolean;
  hideDetails: boolean;
  button1: DiscordButtonKind;
  button2: DiscordButtonKind;
}

export const DISCORD_CONFIG_STORAGE_KEY = "sela-discord-rpc-config";

export const DISCORD_DEFAULTS: DiscordConfig = {
  statusLine: "line1",
  appName: "",
  line1: "title",
  line2: "paused_artist",
  cover: true,
  badge: true,
  line3: "title",
  linkLine1: true,
  linkLine2: false,
  linkCover: true,
  timestamps: true,
  showPaused: true,
  hideDetails: false,
  button1: "listen",
  button2: "app",
};

export function parseDiscordConfig(raw: string | null | undefined): DiscordConfig {
  if (!raw) return { ...DISCORD_DEFAULTS };
  try {
    const parsed = JSON.parse(raw) as Partial<DiscordConfig>;
    return {
      ...DISCORD_DEFAULTS,
      ...parsed,
    };
  } catch {
    return { ...DISCORD_DEFAULTS };
  }
}

export function loadDiscordConfig(): DiscordConfig {
  try {
    return parseDiscordConfig(localStorage.getItem(DISCORD_CONFIG_STORAGE_KEY));
  } catch {
    return { ...DISCORD_DEFAULTS };
  }
}

export function saveDiscordConfig(cfg: DiscordConfig): void {
  try {
    localStorage.setItem(DISCORD_CONFIG_STORAGE_KEY, JSON.stringify(cfg));
  } catch {
    // ignore storage quota errors
  }
  window.dispatchEvent(new Event("discord-config-changed"));
}

export interface PreviewTrack {
  videoId: string;
  title: string;
  artist: string;
  thumbnail?: string;
  local?: boolean;
}

export function previewSlotText(
  slot: string,
  track: PreviewTrack,
  appName: string,
  paused: boolean,
  indonesian: boolean,
): string | null {
  const artist = track.artist?.trim() ? track.artist.trim() : null;
  const title = track.title?.trim() ? track.title.trim() : null;
  switch (slot) {
    case "title":
      return title;
    case "artist":
      return artist;
    case "paused_artist":
      if (paused) {
        const prefix = indonesian ? "Dijeda" : "Paused";
        return artist ? `${prefix} · ${artist}` : prefix;
      }
      return artist;
    case "app":
      return appName;
    default:
      return null;
  }
}

export function previewButtonLabel(
  kind: DiscordButtonKind,
  indonesian: boolean,
): string | null {
  switch (kind) {
    case "listen":
      return "Listen on YouTube Music";
    case "app":
      return indonesian ? "Unduh Sela" : "Download Sela";
    default:
      return null;
  }
}
