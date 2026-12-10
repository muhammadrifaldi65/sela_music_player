import { useEffect, useState } from "react";
import { invoke } from "@tauri-apps/api/core";
import { playback } from "./playback";
import { useTranslation } from "./i18n";
import { Icon } from "./Icon";
import { SelaIcon } from "./SelaIcon";
import { submitTrackFeedback, useTrackFeedbackMap } from "./GenreDiscovery";
import { showToast } from "./toast";

function clock(seconds: number | null | undefined) {
  if (seconds == null || !Number.isFinite(seconds)) return "0:00";
  return `${Math.floor(seconds / 60)}:${Math.floor(seconds % 60)
    .toString()
    .padStart(2, "0")}`;
}

export function DriveMode({
  open,
  onClose,
}: {
  open: boolean;
  onClose: () => void;
}) {
  const { t } = useTranslation();
  const feedbackMap = useTrackFeedbackMap();
  const [, refresh] = useState(0);

  useEffect(() => {
    if (!open) return;
    const tick = () => refresh((v) => v + 1);
    const onKey = (e: KeyboardEvent) => {
      if (e.key === "Escape") {
        e.preventDefault();
        onClose();
      }
    };
    window.addEventListener("playback-changed", tick);
    window.addEventListener("playback-state", tick);
    window.addEventListener("keydown", onKey);
    return () => {
      window.removeEventListener("playback-changed", tick);
      window.removeEventListener("playback-state", tick);
      window.removeEventListener("keydown", onKey);
    };
  }, [open, onClose]);

  if (!open) return null;

  const track =
    playback.selected ?? playback.current?.track ?? playback.state?.track ?? null;
  const paused = playback.state?.paused ?? true;
  const position = playback.state?.position ?? 0;
  const duration = playback.state?.duration ?? 0;
  const pct =
    duration > 0 ? Math.min(100, Math.max(0, (position / duration) * 100)) : 0;
  const isLocal = Boolean(
    track && (track.id.startsWith("local:") || track.id.startsWith("content:")),
  );
  const liked = Boolean(track && feedbackMap[track.id] === 1);

  return (
    <section
      className="drive-mode"
      role="dialog"
      aria-modal="true"
      aria-label={t("Mode Fokus / Berkendara")}
    >
      <header className="drive-header">
        <span className="drive-badge">
          <SelaIcon size={22} />
          {t("Mode Fokus / Berkendara")}
        </span>
        <button type="button" className="drive-exit-btn" onClick={onClose}>
          ✕ {t("Keluar")}
        </button>
      </header>

      <div className="drive-center">
        {track && !isLocal ? (
          <img
            className="drive-art"
            src={`https://i.ytimg.com/vi/${encodeURIComponent(track.id)}/hqdefault.jpg`}
            alt=""
          />
        ) : (
          <div className="drive-art drive-art-fallback" aria-hidden="true">
            <SelaIcon size={72} />
          </div>
        )}

        <div className="drive-meta">
          <h2>{track?.title ?? t("Belum ada lagu diputar")}</h2>
          <p>{track?.channel ?? "Sela"}</p>
        </div>

        <div className="drive-progress">
          <div className="drive-progress-track">
            <div className="drive-progress-fill" style={{ width: `${pct}%` }} />
          </div>
          <div className="drive-progress-times">
            <span>{clock(position)}</span>
            <span>{clock(duration)}</span>
          </div>
        </div>
      </div>

      <div className="drive-controls">
        <button
          type="button"
          className="drive-btn"
          aria-label={t("Lagu sebelumnya")}
          onClick={() => void invoke("playback_previous").catch(() => {})}
        >
          <Icon name="previous" />
        </button>

        <button
          type="button"
          className="drive-btn drive-btn-play"
          aria-label={paused ? t("Putar") : t("Jeda")}
          onClick={() => void invoke("set_paused", { paused: !paused }).catch(() => {})}
        >
          <Icon name={paused ? "play" : "pause"} />
        </button>

        <button
          type="button"
          className="drive-btn"
          aria-label={t("Lagu berikutnya")}
          onClick={() => void invoke("playback_next").catch(() => {})}
        >
          <Icon name="next" />
        </button>
      </div>

      {track && !isLocal && (
        <div className="drive-footer-actions">
          <button
            type="button"
            className={liked ? "drive-like-btn is-liked" : "drive-like-btn"}
            onClick={() => {
              const next = liked ? 0 : 1;
              void submitTrackFeedback(track, next).then(() =>
                showToast(
                  next === 1
                    ? t("Ditambahkan ke Lagu yang Disukai.")
                    : t("Dihapus dari Lagu yang Disukai."),
                ),
              );
            }}
          >
            ♥ {liked ? t("Disukai") : t("Suka lagu ini")}
          </button>
        </div>
      )}
    </section>
  );
}
