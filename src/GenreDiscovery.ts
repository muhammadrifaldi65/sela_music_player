import { errorText } from "./i18n";
import { useCallback, useEffect, useRef, useState } from "react";
import { invoke } from "@tauri-apps/api/core";
import { usePreferences } from "./Genres";
import type { Track } from "./playback";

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
};

let discoveryRotation = 0;
let sharedFeedback: Record<string, number> = {};

export function getTrackFeedback(videoId: string | undefined): number {
  if (!videoId) return 0;
  return sharedFeedback[videoId] ?? 0;
}

export async function submitTrackFeedback(
  track: Track,
  signal: -1 | 0 | 1,
): Promise<DiscoveryProfile> {
  const next = await invoke<DiscoveryProfile>("submit_track_feedback", {
    track,
    signal,
  });
  sharedFeedback = next.feedback;
  window.dispatchEvent(
    new CustomEvent("feedback-changed", {
      detail: { profile: next, trackId: track.id, signal },
    }),
  );
  return next;
}

export function useTrackFeedbackMap() {
  const [map, setMap] = useState<Record<string, number>>(sharedFeedback);
  useEffect(() => {
    let active = true;
    if (Object.keys(sharedFeedback).length === 0) {
      void invoke<DiscoveryProfile>("get_discovery_profile")
        .then((profile) => {
          sharedFeedback = profile.feedback;
          if (active) setMap({ ...profile.feedback });
        })
        .catch(() => {});
    }
    const onChanged = () => {
      if (active) setMap({ ...sharedFeedback });
    };
    window.addEventListener("feedback-changed", onChanged);
    return () => {
      active = false;
      window.removeEventListener("feedback-changed", onChanged);
    };
  }, []);
  return map;
}

export function useGenreDiscovery() {
  const { genres, selected, edit } = usePreferences();
  const [items, setItems] = useState<Track[]>([]);
  const [errors, setErrors] = useState<string[]>([]);
  const [loading, setLoading] = useState(true);
  const [profile, setProfile] = useState<DiscoveryProfile | null>(null);
  const [coreLabel, setCoreLabel] = useState("");
  const [exploreLabel, setExploreLabel] = useState("");
  const [attempt, setAttempt] = useState(0);
  const mountedRef = useRef(false);

  useEffect(() => {
    let active = true;
    setErrors([]);
    setLoading(true);
    const rot = mountedRef.current ? discoveryRotation : discoveryRotation++;
    mountedRef.current = true;

    void invoke<DiscoveryFeed>("discovery_feed", { rotation: rot })
      .then((feed) => {
        if (!active) return;
        sharedFeedback = feed.profile.feedback;
        setItems(feed.items);
        setProfile(feed.profile);
        setCoreLabel(feed.coreLabel);
        setExploreLabel(feed.exploreLabel);
      })
      .catch((error) => {
        if (!active) return;
        setErrors([errorText(error)]);
      })
      .finally(() => {
        if (active) setLoading(false);
      });

    return () => {
      active = false;
    };
  }, [selected, attempt]);

  useEffect(() => {
    const onFeedback = (event: Event) => {
      const detail = (
        event as CustomEvent<{
          profile: DiscoveryProfile;
          trackId: string;
          signal: -1 | 0 | 1;
        }>
      ).detail;
      if (!detail) return;
      setProfile(detail.profile);
      if (detail.signal === -1) {
        setItems((current) =>
          current.filter((item) => item.id !== detail.trackId),
        );
      }
    };
    window.addEventListener("feedback-changed", onFeedback);
    return () => window.removeEventListener("feedback-changed", onFeedback);
  }, []);

  const retry = useCallback(() => {
    discoveryRotation += 1;
    setAttempt((value) => value + 1);
  }, []);

  const changeRegion = useCallback(async (region: string) => {
    const next = await invoke<DiscoveryProfile>("set_discovery_region", {
      region,
    });
    sharedFeedback = next.feedback;
    setProfile(next);
    discoveryRotation += 1;
    setAttempt((value) => value + 1);
    return next;
  }, []);

  const sendFeedback = useCallback(
    async (track: Track, signal: -1 | 0 | 1) => {
      return submitTrackFeedback(track, signal);
    },
    [],
  );

  const resetHome = useCallback(async () => {
    const next = await invoke<DiscoveryProfile>("reset_home_activity");
    sharedFeedback = next.feedback;
    window.dispatchEvent(
      new CustomEvent("feedback-changed", {
        detail: { profile: next, trackId: "", signal: 0 },
      }),
    );
    setProfile(next);
    discoveryRotation = 0;
    setAttempt((value) => value + 1);
    return next;
  }, []);

  return {
    items,
    errors,
    loading,
    retry,
    edit,
    profile,
    coreLabel,
    exploreLabel,
    changeRegion,
    sendFeedback,
    resetHome,
    labels: genres
      .filter((genre) => selected.includes(genre.id))
      .map((genre) => genre.label)
      .join(", "),
  };
}
