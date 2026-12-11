import { invoke } from "@tauri-apps/api/core";
import { errorText } from "./i18n.svelte";
import { preferencesStore } from "./preferences.svelte";
import type { Track } from "./playback.svelte";

export type RegionInfo = {
  code: string;
  label: string;
  label_en: string;
  language: string;
};

export type VibeShare = {
  id: string;
  label: string;
  share: number;
};

export type DiscoveryProfile = {
  region: string;
  regionLabel: string;
  regions: RegionInfo[];
  activityResetAt: number;
  activityCount: number;
  likedCount: number;
  personalized: boolean;
  topVibes: VibeShare[];
  feedback: Record<string, number>;
};

type DiscoveryFeed = {
  items: Track[];
  profile: DiscoveryProfile;
  coreLabel: string;
  exploreLabel: string;
  ytmAccount?: string | null;
};

let discoveryRotation = 0;
let feedbackLoaded = false;

export const feedbackStore = $state<{ map: Record<string, number> }>({
  map: {},
});

export function ensureFeedbackLoaded() {
  if (feedbackLoaded) return;
  feedbackLoaded = true;
  void invoke<DiscoveryProfile>("get_discovery_profile")
    .then((profile) => {
      feedbackStore.map = { ...profile.feedback };
    })
    .catch(() => {
      feedbackLoaded = false;
    });
}

export function getTrackFeedback(videoId: string | undefined): number {
  if (!videoId) return 0;
  return feedbackStore.map[videoId] ?? 0;
}

export async function submitTrackFeedback(
  track: Track,
  signal: -1 | 0 | 1,
): Promise<DiscoveryProfile> {
  const next = await invoke<DiscoveryProfile>("submit_track_feedback", {
    track,
    signal,
  });
  feedbackStore.map = { ...next.feedback };
  feedbackLoaded = true;
  window.dispatchEvent(
    new CustomEvent("feedback-changed", {
      detail: { profile: next, trackId: track.id, signal },
    }),
  );
  return next;
}

export const discoveryStore = $state<{
  items: Track[];
  errors: string[];
  loading: boolean;
  profile: DiscoveryProfile | null;
  coreLabel: string;
  exploreLabel: string;
  ytmAccount: string | null;
  loadedOnce: boolean;
}>({
  items: [],
  errors: [],
  loading: true,
  profile: null,
  coreLabel: "",
  exploreLabel: "",
  ytmAccount: null,
  loadedOnce: false,
});

let feedSeq = 0;

export async function loadDiscoveryFeed(advanceRotation = false) {
  const seq = ++feedSeq;
  discoveryStore.errors = [];
  discoveryStore.loading = true;
  const rot = advanceRotation ? ++discoveryRotation : discoveryRotation;
  try {
    const feed = await invoke<DiscoveryFeed>("discovery_feed", { rotation: rot });
    if (seq !== feedSeq) return;
    feedbackStore.map = { ...feed.profile.feedback };
    feedbackLoaded = true;
    discoveryStore.items = feed.items;
    discoveryStore.profile = feed.profile;
    discoveryStore.coreLabel = feed.coreLabel;
    discoveryStore.exploreLabel = feed.exploreLabel;
    discoveryStore.ytmAccount = feed.ytmAccount ?? null;
    discoveryStore.loadedOnce = true;
  } catch (error) {
    if (seq !== feedSeq) return;
    discoveryStore.errors = [errorText(error)];
  } finally {
    if (seq === feedSeq) {
      discoveryStore.loading = false;
    }
  }
}

export function retryDiscovery() {
  void loadDiscoveryFeed(true);
}

export async function changeDiscoveryRegion(region: string) {
  const next = await invoke<DiscoveryProfile>("set_discovery_region", { region });
  feedbackStore.map = { ...next.feedback };
  discoveryStore.profile = next;
  await loadDiscoveryFeed(true);
  return next;
}

export async function resetDiscoveryHome() {
  const next = await invoke<DiscoveryProfile>("reset_home_activity");
  feedbackStore.map = { ...next.feedback };
  window.dispatchEvent(
    new CustomEvent("feedback-changed", {
      detail: { profile: next, trackId: "", signal: 0 },
    }),
  );
  discoveryStore.profile = next;
  discoveryRotation = 0;
  await loadDiscoveryFeed(false);
  return next;
}

export function getSelectedGenreLabels(): string[] {
  const sel = preferencesStore.selected ?? [];
  return preferencesStore.genres
    .filter((genre) => sel.includes(genre.id))
    .map((genre) => genre.label);
}

let listenerBound = false;
export function initializeDiscoveryEvents() {
  if (listenerBound) return;
  listenerBound = true;
  window.addEventListener("feedback-changed", (event) => {
    const detail = (
      event as CustomEvent<{
        profile: DiscoveryProfile;
        trackId: string;
        signal: -1 | 0 | 1;
      }>
    ).detail;
    if (!detail) return;
    discoveryStore.profile = detail.profile;
    if (detail.signal === -1) {
      discoveryStore.items = discoveryStore.items.filter(
        (item) => item.id !== detail.trackId,
      );
    }
  });
}
