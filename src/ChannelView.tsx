import { useEffect, useState } from "react";
import { invoke } from "@tauri-apps/api/core";
import { errorText, useTranslation } from "./i18n";
import { playTrack, type Entry, type Track } from "./playback";
import { PlaylistPicker } from "./PlaylistPicker";
import { useOfflineIds } from "./offlineStore";
import { showToast } from "./toast";

export type ChannelTarget = {
  name: string;
  videoId?: string | null;
};

type ChannelProfile = {
  name: string;
  channelId?: string | null;
  channelUrl: string;
  avatarUrl?: string | null;
  subscriberText?: string | null;
  tracks: Track[];
};

export function openChannel(name: string | null | undefined, videoId?: string | null) {
  const clean = name?.trim();
  if (!clean || clean === "Audio Lokal" || clean === "Sela · By PGM Community") return;
  window.dispatchEvent(
    new CustomEvent<ChannelTarget>("open-channel", {
      detail: { name: clean, videoId: videoId ?? null },
    }),
  );
}

export function ChannelView({
  target,
  onBack,
}: {
  target: ChannelTarget;
  onBack: () => void;
}) {
  const { t } = useTranslation();
  const offlineIds = useOfflineIds();
  const [profile, setProfile] = useState<ChannelProfile | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState("");
  const [picker, setPicker] = useState<Track | null>(null);
  const [savingId, setSavingId] = useState<string | null>(null);

  useEffect(() => {
    let alive = true;
    setLoading(true);
    setError("");
    setProfile(null);
    void invoke<ChannelProfile>("inspect_channel", {
      channelName: target.name,
      videoId: target.videoId ?? null,
    })
      .then((res) => {
        if (alive) setProfile(res);
      })
      .catch((e) => {
        if (alive) setError(errorText(e));
      })
      .finally(() => {
        if (alive) setLoading(false);
      });
    return () => {
      alive = false;
    };
  }, [target.name, target.videoId]);

  async function playAll(shuffle: boolean) {
    if (!profile?.tracks.length) return;
    try {
      const entries = await invoke<Entry[]>("play_tracks_now", {
        tracks: profile.tracks,
        shuffle,
      });
      window.dispatchEvent(new Event("queue-changed"));
      if (entries[0]) await playTrack(entries[0].track, entries[0].entry_id);
    } catch (e) {
      setError(errorText(e));
    }
  }

  async function saveOffline(track: Track) {
    if (savingId) return;
    setSavingId(track.id);
    try {
      showToast(t("Menyimpan {title} ke offline…", { title: track.title }));
      await invoke("save_offline_track", {
        track: { ...track, channel: track.channel ?? null },
      });
      window.dispatchEvent(new Event("offline-changed"));
      showToast(t("Tersimpan offline: {title}", { title: track.title }));
    } catch (e) {
      setError(errorText(e));
    } finally {
      setSavingId(null);
    }
  }

  return (
    <section className="special-collection channel-view" aria-label={target.name}>
      <button type="button" className="playlist-back-btn" onClick={onBack}>
        ‹ {t("Kembali")}
      </button>

      <div className="special-hero channel-hero">
        <div className="channel-avatar-wrap">
          {profile?.avatarUrl ? (
            <img src={profile.avatarUrl} alt={profile.name} />
          ) : (
            <span className="channel-avatar-fallback">
              {target.name.slice(0, 1).toUpperCase()}
            </span>
          )}
        </div>
        <div className="special-hero-copy">
          <span className="special-hero-eyebrow">{t("Channel Uploader")}</span>
          <h2>{profile?.name ?? target.name}</h2>
          <p>
            {loading
              ? t("Memuat lagu dari channel…")
              : [
                  profile?.subscriberText,
                  t("{count} lagu ditemukan", {
                    count: profile?.tracks.length ?? 0,
                  }),
                ]
                  .filter(Boolean)
                  .join(" · ")}
          </p>
          <div className="special-hero-actions">
            <button
              type="button"
              className="primary-button"
              disabled={loading || !profile?.tracks.length}
              onClick={() => void playAll(false)}
            >
              {t("Putar semua")}
            </button>
            <button
              type="button"
              className="secondary-action-btn"
              disabled={loading || (profile?.tracks.length ?? 0) < 2}
              onClick={() => void playAll(true)}
            >
              {t("Acak & putar")}
            </button>
            {profile?.channelUrl && (
              <button
                type="button"
                className="secondary-action-btn"
                onClick={() =>
                  void invoke("open_external_url", {
                    url: profile.channelUrl,
                  }).catch((e) => setError(errorText(e)))
                }
              >
                {t("Buka di YouTube")}
              </button>
            )}
          </div>
        </div>
      </div>

      {error && <p role="alert">{error}</p>}

      {loading ? (
        <p className="empty-state">{t("Memuat lagu dari channel…")}</p>
      ) : !profile?.tracks.length ? (
        <p className="empty-state">
          {t("Belum ada lagu yang dapat dimuat dari channel ini.")}
        </p>
      ) : (
        <ul className="collection-track-list">
          {profile.tracks.map((track, idx) => (
            <li key={track.id} className="collection-track-row">
              <span className="collection-track-index">{idx + 1}</span>
              <button
                type="button"
                className="collection-track-play"
                onClick={() =>
                  void playTrack(track).catch((e) => setError(errorText(e)))
                }
              >
                <img
                  src={`https://i.ytimg.com/vi/${track.id}/mqdefault.jpg`}
                  alt=""
                  loading="lazy"
                />
                <span className="collection-track-meta">
                  <strong>
                    {track.title}
                    {offlineIds.has(track.id) && (
                      <span className="offline-dot-badge" title={t("Tersedia offline")}>
                        ↓
                      </span>
                    )}
                  </strong>
                  <small>{track.channel ?? profile.name}</small>
                </span>
              </button>
              <span />
              <details
                className="track-menu"
                onKeyDown={(event) => {
                  if (event.key === "Escape") event.currentTarget.open = false;
                }}
                onBlur={(event) => {
                  if (!event.currentTarget.contains(event.relatedTarget))
                    event.currentTarget.open = false;
                }}
              >
                <summary aria-label={t("Tindakan untuk {title}", { title: track.title })}>
                  <svg width="16" height="16" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true">
                    <circle cx="6" cy="12" r="1.7" />
                    <circle cx="12" cy="12" r="1.7" />
                    <circle cx="18" cy="12" r="1.7" />
                  </svg>
                </summary>
                <div className="track-menu-actions">
                  <button
                    onClick={(event) => {
                      const menu = event.currentTarget.closest("details");
                      if (menu) menu.open = false;
                      void saveOffline(track);
                    }}
                  >
                    {savingId === track.id ? t("Menyimpan offline…") : t("Simpan offline")}
                  </button>
                  <button
                    onClick={async (event) => {
                      const menu = event.currentTarget.closest("details");
                      if (menu) menu.open = false;
                      await invoke("enqueue_next", {
                        track: { ...track, channel: track.channel ?? null },
                      });
                      window.dispatchEvent(new Event("queue-changed"));
                      showToast(t("Akan diputar berikutnya: {title}", { title: track.title }));
                    }}
                  >
                    {t("Putar berikutnya")}
                  </button>
                  <button
                    onClick={(event) => {
                      const menu = event.currentTarget.closest("details");
                      if (menu) menu.open = false;
                      setPicker(track);
                    }}
                  >
                    {t("Tambah ke playlist")}
                  </button>
                </div>
              </details>
            </li>
          ))}
        </ul>
      )}

      {picker && (
        <PlaylistPicker
          track={picker}
          onClose={() => setPicker(null)}
          onAdded={() =>
            showToast(t("{title} ditambahkan ke playlist.", { title: picker.title }))
          }
        />
      )}
    </section>
  );
}
