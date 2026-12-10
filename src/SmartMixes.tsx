import { useEffect, useState } from "react";
import { invoke } from "@tauri-apps/api/core";
import { errorText, useTranslation } from "./i18n";
import { playTrack, type Entry, type Track } from "./playback";
import { openChannel } from "./ChannelView";

type SmartMix = {
  id: string;
  title: string;
  subtitle: string;
  accent: string;
  coverVideoId?: string | null;
  tracks: Track[];
};

export function SmartMixes() {
  const { t } = useTranslation();
  const [mixes, setMixes] = useState<SmartMix[]>([]);
  const [selectedId, setSelectedId] = useState<string | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState("");

  async function load() {
    try {
      setError("");
      const rows = await invoke<SmartMix[]>("smart_mixes");
      setMixes(rows);
    } catch (e) {
      setError(errorText(e));
    } finally {
      setLoading(false);
    }
  }

  useEffect(() => {
    void load();
    const onRefresh = () => void load();
    window.addEventListener("history-changed", onRefresh);
    window.addEventListener("feedback-changed", onRefresh);
    return () => {
      window.removeEventListener("history-changed", onRefresh);
      window.removeEventListener("feedback-changed", onRefresh);
    };
  }, []);

  async function startMix(mix: SmartMix, shuffle: boolean) {
    try {
      const entries = await invoke<Entry[]>("play_tracks_now", {
        tracks: mix.tracks,
        shuffle,
      });
      window.dispatchEvent(new Event("queue-changed"));
      if (entries[0]) await playTrack(entries[0].track, entries[0].entry_id);
    } catch (e) {
      setError(errorText(e));
    }
  }

  const activeMix = mixes.find((m) => m.id === selectedId) ?? null;

  if (activeMix) {
    return (
      <section className="special-collection" aria-label={activeMix.title}>
        <button
          type="button"
          className="playlist-back-btn"
          onClick={() => setSelectedId(null)}
        >
          ‹ {t("Kembali ke Mix Pintar")}
        </button>
        <div className="special-hero">
          <div className="smart-mix-hero-cover">
            {activeMix.coverVideoId ? (
              <img
                src={`https://i.ytimg.com/vi/${activeMix.coverVideoId}/hqdefault.jpg`}
                alt=""
              />
            ) : (
              <span>♪</span>
            )}
          </div>
          <div className="special-hero-copy">
            <span className="special-hero-eyebrow">{t("Mix Pintar Otomatis")}</span>
            <h2>{t(activeMix.title)}</h2>
            <p>{activeMix.subtitle}</p>
            <div className="special-hero-actions">
              <button
                type="button"
                className="primary-button"
                onClick={() => void startMix(activeMix, false)}
              >
                {t("Putar semua")}
              </button>
              <button
                type="button"
                className="secondary-action-btn"
                disabled={activeMix.tracks.length < 2}
                onClick={() => void startMix(activeMix, true)}
              >
                {t("Acak & putar")}
              </button>
            </div>
          </div>
        </div>
        {error && <p role="alert">{error}</p>}
        <ul className="collection-track-list">
          {activeMix.tracks.map((track, idx) => (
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
                  <strong>{track.title}</strong>
                  <small>{track.channel ?? "YouTube"}</small>
                </span>
              </button>
              {track.channel && (
                <button
                  type="button"
                  className="channel-inline-link"
                  onClick={() => openChannel(track.channel, track.id)}
                >
                  {t("Channel")}
                </button>
              )}
              <span />
            </li>
          ))}
        </ul>
      </section>
    );
  }

  return (
    <section className="special-collection" aria-label={t("Mix Pintar")}>
      <div className="special-hero special-hero-mix">
        <div className="special-hero-badge" aria-hidden="true">
          <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.9" strokeLinecap="round" strokeLinejoin="round">
            <path d="M12 3l1.8 4.2L18 9l-4.2 1.8L12 15l-1.8-4.2L6 9l4.2-1.8L12 3Z" />
            <path d="M5 17l.9 2.1L8 20l-2.1.9L5 23l-.9-2.1L2 20l2.1-.9L5 17Z" />
            <path d="M19 14l.9 2.1L22 17l-2.1.9L19 20l-.9-2.1L16 17l2.1-.9L19 14Z" />
          </svg>
        </div>
        <div className="special-hero-copy">
          <span className="special-hero-eyebrow">{t("Diracik otomatis dari riwayatmu")}</span>
          <h2>{t("Mix Pintar")}</h2>
          <p>
            {t("Koleksi pintar yang diperbarui otomatis sesuai lagu yang paling sering kamu putar dan suasana hatimu.")}
          </p>
        </div>
      </div>

      {error && <p role="alert">{error}</p>}

      {loading ? (
        <p className="empty-state">{t("Meracik Mix Pintar…")}</p>
      ) : mixes.length === 0 ? (
        <div className="empty-state">
          <p>
            {t("Putar beberapa lagu dulu supaya Sela bisa meracik Top 25 dan Mix suasana hatimu secara otomatis.")}
          </p>
        </div>
      ) : (
        <div className="smart-mix-grid">
          {mixes.map((mix) => (
            <article key={mix.id} className="smart-mix-card">
              <button
                type="button"
                className="smart-mix-open"
                onClick={() => setSelectedId(mix.id)}
              >
                <span
                  className="smart-mix-art"
                  style={{ borderColor: mix.accent }}
                >
                  {mix.coverVideoId ? (
                    <img
                      src={`https://i.ytimg.com/vi/${mix.coverVideoId}/hqdefault.jpg`}
                      alt=""
                      loading="lazy"
                    />
                  ) : (
                    <span>♪</span>
                  )}
                </span>
                <span className="smart-mix-copy">
                  <strong>{t(mix.title)}</strong>
                  <small>{mix.subtitle}</small>
                </span>
              </button>
              <button
                type="button"
                className="primary-button smart-mix-play"
                onClick={() => void startMix(mix, false)}
              >
                {t("Putar")}
              </button>
            </article>
          ))}
        </div>
      )}
    </section>
  );
}
