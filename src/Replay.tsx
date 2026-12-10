import { useEffect, useState } from "react";
import { invoke } from "@tauri-apps/api/core";
import { playTrack } from "./playback";
import { errorText, useTranslation } from "./i18n";
import { ReplayCardDialog } from "./ReplayCardDialog";

type TopTrack = {
  videoId: string;
  title: string;
  artist: string | null;
  plays: number;
};

type TopArtist = {
  artist: string;
  plays: number;
  coverVideoId: string;
};

type ReplayStats = {
  range: string;
  totalPlays: number;
  uniqueTracks: number;
  uniqueArtists: number;
  estimatedMinutes: number;
  peakHour: number | null;
  topTracks: TopTrack[];
  topArtists: TopArtist[];
};

const RANGES = [
  { id: "week", label: "Minggu ini" },
  { id: "month", label: "Bulan ini" },
  { id: "all", label: "Semua waktu" },
] as const;

function formatMinutes(minutes: number, tr: (k: string, v?: Record<string, string | number>) => string) {
  if (minutes < 60) return tr("{min} mnt", { min: minutes });
  const h = Math.floor(minutes / 60);
  const m = minutes % 60;
  return m > 0 ? tr("{hr} jam {min} mnt", { hr: h, min: m }) : tr("{hr} jam", { hr: h });
}

export function Replay() {
  const { t: tr } = useTranslation();
  const [range, setRange] = useState<"week" | "month" | "all">("month");
  const [stats, setStats] = useState<ReplayStats | null>(null);
  const [error, setError] = useState("");
  const [loading, setLoading] = useState(true);
  const [shareOpen, setShareOpen] = useState(false);

  useEffect(() => {
    let active = true;
    const load = () => {
      setLoading(true);
      void invoke<ReplayStats>("listening_stats", { range })
        .then((res) => {
          if (active) {
            setStats(res);
            setError("");
          }
        })
        .catch((e) => {
          if (active) setError(errorText(e));
        })
        .finally(() => {
          if (active) setLoading(false);
        });
    };
    load();
    window.addEventListener("history-changed", load);
    return () => {
      active = false;
      window.removeEventListener("history-changed", load);
    };
  }, [range]);

  const maxTrackPlays = stats?.topTracks[0]?.plays ?? 1;

  return (
    <section className="replay-view" aria-busy={loading}>
      <div className="replay-header">
        <div>
          <h3>Sela Replay</h3>
          <p>{tr("Ringkasan statistik mendengarkan pribadi yang disimpan di perangkat ini.")}</p>
        </div>
        <div className="replay-header-controls">
          <div className="home-chips" role="group" aria-label={tr("Rentang waktu")}>
            {RANGES.map((item) => (
              <button
                key={item.id}
                type="button"
                aria-pressed={range === item.id}
                onClick={() => setRange(item.id)}
              >
                {tr(item.label)}
              </button>
            ))}
          </div>
          {stats && stats.totalPlays > 0 && (
            <button
              type="button"
              className="secondary-action-btn"
              onClick={() => setShareOpen(true)}
            >
              ✦ {tr("Bagikan Kartu Replay")}
            </button>
          )}
        </div>
      </div>

      {error && <p role="alert">{error}</p>}

      {!loading && stats && stats.totalPlays === 0 && (
        <p>{tr("Belum ada statistik pada rentang ini. Putar beberapa lagu untuk melihat Replay-mu.")}</p>
      )}

      {stats && stats.totalPlays > 0 && (
        <>
          <div className="replay-kpi-grid">
            <article className="replay-kpi">
              <span>{tr("Total putar")}</span>
              <strong>{stats.totalPlays}</strong>
            </article>
            <article className="replay-kpi">
              <span>{tr("Estimasi waktu")}</span>
              <strong>{formatMinutes(stats.estimatedMinutes, tr)}</strong>
            </article>
            <article className="replay-kpi">
              <span>{tr("Lagu unik")}</span>
              <strong>{stats.uniqueTracks}</strong>
            </article>
            <article className="replay-kpi">
              <span>{tr("Artis unik")}</span>
              <strong>{stats.uniqueArtists}</strong>
            </article>
          </div>

          {stats.peakHour !== null && (
            <p className="replay-peak-pill">
              {tr("Jam paling aktif")}:{" "}
              <strong>{`${String(stats.peakHour).padStart(2, "0")}:00`}</strong>
            </p>
          )}

          {stats.topTracks.length > 0 && (
            <div className="replay-section">
              <h4>{tr("Top Lagu")}</h4>
              <ol className="replay-track-list">
                {stats.topTracks.map((track, idx) => (
                  <li key={track.videoId}>
                    <button
                      type="button"
                      className="replay-track-row"
                      onClick={() =>
                        void playTrack({
                          id: track.videoId,
                          title: track.title,
                          channel: track.artist,
                        }).catch((e) => setError(errorText(e)))
                      }
                    >
                      <span className="replay-rank">{idx + 1}</span>
                      <img
                        src={`https://i.ytimg.com/vi/${encodeURIComponent(track.videoId)}/mqdefault.jpg`}
                        alt=""
                        loading="lazy"
                      />
                      <span className="replay-track-meta">
                        <strong>{track.title}</strong>
                        <span>{track.artist ?? "YouTube Music"}</span>
                        <span className="replay-bar">
                          <span
                            style={{
                              width: `${Math.max(10, Math.round((track.plays / maxTrackPlays) * 100))}%`,
                            }}
                          />
                        </span>
                      </span>
                      <span className="replay-count">
                        {tr("{count}×", { count: track.plays })}
                      </span>
                    </button>
                  </li>
                ))}
              </ol>
            </div>
          )}

          {stats.topArtists.length > 0 && (
            <div className="replay-section">
              <h4>{tr("Top Artis")}</h4>
              <div className="replay-artist-grid">
                {stats.topArtists.map((artist, idx) => (
                  <article className="replay-artist-card" key={artist.artist}>
                    <img
                      src={`https://i.ytimg.com/vi/${encodeURIComponent(artist.coverVideoId)}/mqdefault.jpg`}
                      alt=""
                      loading="lazy"
                    />
                    <span className="replay-artist-rank">#{idx + 1}</span>
                    <strong>{artist.artist}</strong>
                    <span>{tr("{count} putaran", { count: artist.plays })}</span>
                  </article>
                ))}
              </div>
            </div>
          )}
        </>
      )}
      {stats && (
        <ReplayCardDialog
          open={shareOpen}
          onClose={() => setShareOpen(false)}
          stats={stats}
          rangeLabel={tr(RANGES.find((r) => r.id === range)?.label ?? "Bulan ini")}
        />
      )}
    </section>
  );
}
