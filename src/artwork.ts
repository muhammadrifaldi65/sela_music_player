const artworkCache = new Map<string, string>();

const YT_ID_RE = /^[A-Za-z0-9_-]{11}$/;

export function rememberTrackArtwork(id: string, url?: string | null) {
  const clean = url?.trim();
  if (id && clean && (clean.startsWith("https://") || clean.startsWith("http://"))) {
    artworkCache.set(id, clean);
  }
}

export function trackArtworkUrl(
  trackOrId: { id: string; thumbnail?: string | null } | string | null | undefined,
  ytQuality: "mqdefault" | "hqdefault" | "maxresdefault" = "hqdefault",
): string {
  if (!trackOrId) return "";
  const id = typeof trackOrId === "string" ? trackOrId : trackOrId.id;
  if (!id || id.startsWith("local:") || id.startsWith("content:")) return "";
  if (typeof trackOrId !== "string" && trackOrId.thumbnail) {
    rememberTrackArtwork(id, trackOrId.thumbnail);
    return trackOrId.thumbnail;
  }
  const cached = artworkCache.get(id);
  if (cached) return cached;
  if (YT_ID_RE.test(id)) {
    return `https://i.ytimg.com/vi/${encodeURIComponent(id)}/${ytQuality}.jpg`;
  }
  return "";
}
