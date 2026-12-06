import { useEffect, useState, type CSSProperties } from "react";
import { invoke } from "@tauri-apps/api/core";
import { changePlayback, playback, playTrack, type PlaybackState } from "./playback";
import { useLyrics } from "./lyricState";
import { Icon } from "./Icon";
import { SelaIcon } from "./SelaIcon";
import { submitTrackFeedback, useTrackFeedbackMap } from "./GenreDiscovery";
import { toggleMuteVolume } from "./shortcuts";
import { errorText, useTranslation } from "./i18n";

export function MiniPlayer({ onExit }: { onExit: () => void }) {
  const { t } = useTranslation();
  const lyrics = useLyrics();
  const feedbackMap = useTrackFeedbackMap();
  const [state, setState] = useState<PlaybackState>(
    playback.state ?? {
      position: null,
      duration: null,
      volume: 100,
      paused: true,
      ended: false,
    },
  );
  const [, render] = useState(0);
  const [error, setError] = useState("");
  const [skipping, setSkipping] = useState(false);

  useEffect(() => {
    const onState = () => {
      if (playback.state) setState(playback.state);
    };
    const onChanged = () => render((v) => v + 1);
    window.addEventListener("playback-state", onState);
    window.addEventListener("playback-changed", onChanged);
    const poll = setInterval(() => {
      void invoke<PlaybackState>("playback_state")
        .then((next) => {
          playback.state = next;
          setState(next);
          const changedEntry =
            (playback.current?.entry_id ?? null) !== (next.entryId ?? null);
          const changedLoading = playback.loading !== !!next.loading;
          if (!playback.requesting) {
            playback.current =
              next.track && next.entryId != null
                ? { entry_id: next.entryId, track: next.track }
                : null;
            playback.loading = !!next.loading;
            if (changedEntry || changedLoading) {
              window.dispatchEvent(new Event("playback-changed"));
            }
            if (changedEntry) {
              window.dispatchEvent(new Event("queue-changed"));
              window.dispatchEvent(new Event("history-changed"));
            }
          }
          window.dispatchEvent(new Event("playback-state"));
        })
        .catch(() => {});
    }, 500);
    return () => {
      clearInterval(poll);
      window.removeEventListener("playback-state", onState);
      window.removeEventListener("playback-changed", onChanged);
    };
  }, []);

  const current = playback.selected ?? playback.current?.track;
  const pos = state.position ?? 0;
  const dur = state.duration ?? 0;
  const seekPercent = dur > 0 ? Math.min(100, Math.max(0, (pos / dur) * 100)) : 0;

  let activeLyric = "";
  if (current && lyrics.trackId === current.id && lyrics.lines.length > 0) {
    let idx = -1;
    for (let i = 0; i < lyrics.lines.length; i++) {
      if (lyrics.lines[i].time <= pos) idx = i;
      else break;
    }
    if (idx >= 0) activeLyric = lyrics.lines[idx].text || "♪";
  }

  async function skip(direction: number) {
    setSkipping(true);
    setError("");
    try {
      await changePlayback(direction < 0 ? "playback_previous" : "playback_next");
    } catch (e) {
      setError(errorText(e));
    } finally {
      setSkipping(false);
    }
  }

  return (
    <main className="mini-player-shell" aria-label={t("Mini Player")} data-tauri-drag-region>
      <div className="mini-player-top" data-tauri-drag-region>
        <div className="mini-player-art">
          {current ? (
            <img
              src={`https://i.ytimg.com/vi/${current.id}/mqdefault.jpg`}
              alt=""
            />
          ) : (
            <div className="empty-art">
              <SelaIcon size={34} />
            </div>
          )}
        </div>

        <div className="mini-player-info" data-tauri-drag-region>
          <div className="mini-player-title-row" data-tauri-drag-region>
            <strong title={current?.title} data-tauri-drag-region>
              {current?.title ?? t("Temukan lagu berikutnya")}
            </strong>
            <button
              type="button"
              className="icon-button mini-expand-btn"
              onClick={onExit}
              aria-label={t("Kembali ke jendela penuh")}
              title={t("Kembali ke jendela penuh")}
            >
              <svg
                width="16"
                height="16"
                viewBox="0 0 24 24"
                fill="none"
                stroke="currentColor"
                strokeWidth="2"
                strokeLinecap="round"
                strokeLinejoin="round"
                aria-hidden="true"
              >
                <path d="M15 3h6v6M9 21H3v-6M21 3l-7 7M3 21l7-7" />
              </svg>
            </button>
          </div>
          <span className="mini-player-artist">
            {current?.channel ?? "Sela · By PGM Community"}
          </span>
          <p className="mini-player-lyric" title={activeLyric}>
            {activeLyric || (error ? error : "♪")}
          </p>
        </div>
      </div>

      <div className="mini-player-bottom">
        <div className="mini-player-controls">
          <button
            className="icon-button"
            aria-label={t("Lagu sebelumnya")}
            disabled={!current || skipping}
            onClick={() => void skip(-1)}
          >
            <Icon name="previous" />
          </button>
          <button
            className="play-button"
            aria-label={state.paused || state.position === null ? t("Putar") : t("Jeda")}
            disabled={playback.loading || (!current && state.position === null)}
            onClick={async () => {
              try {
                setError("");
                if (
                  (state.position === null || state.ended || state.error) &&
                  playback.current
                ) {
                  await playTrack(playback.current.track, playback.current.entry_id);
                } else {
                  await invoke("set_paused", { paused: !state.paused });
                }
              } catch (e) {
                setError(errorText(e));
              }
            }}
          >
            <Icon name={state.paused || state.position === null ? "play" : "pause"} />
          </button>
          <button
            className="icon-button"
            aria-label={t("Lagu berikutnya")}
            disabled={!current || skipping}
            onClick={() => void skip(1)}
          >
            <Icon name="next" />
          </button>
          <button
            type="button"
            className="icon-button mini-like-btn"
            aria-pressed={Boolean(current && feedbackMap[current.id] === 1)}
            aria-label={
              current && feedbackMap[current.id] === 1
                ? t("Hapus suka")
                : t("Sukai lagu ini")
            }
            title={
              current && feedbackMap[current.id] === 1
                ? t("Hapus suka")
                : t("Sukai lagu ini")
            }
            disabled={!current}
            onClick={() => {
              if (!current) return;
              const nextSignal = feedbackMap[current.id] === 1 ? 0 : 1;
              void submitTrackFeedback(current, nextSignal).catch((e) =>
                setError(errorText(e)),
              );
            }}
          >
            <svg
              width="15"
              height="15"
              viewBox="0 0 24 24"
              fill={current && feedbackMap[current.id] === 1 ? "currentColor" : "none"}
              stroke="currentColor"
              strokeWidth="2"
              aria-hidden="true"
            >
              <path d="M19 14c1.49-1.46 3-3.21 3-5.5A5.5 5.5 0 0 0 16.5 3c-1.76 0-3 .5-4.5 2-1.5-1.5-2.74-2-4.5-2A5.5 5.5 0 0 0 2 8.5c0 2.3 1.5 4.05 3 5.5l7 7Z" />
            </svg>
          </button>
          <button
            type="button"
            className="icon-button"
            aria-label={state.volume === 0 ? t("Aktifkan suara") : t("Bisukan suara")}
            title={state.volume === 0 ? t("Aktifkan suara") : t("Bisukan suara")}
            onClick={() => {
              void toggleMuteVolume().catch((e) => setError(errorText(e)));
            }}
          >
            {state.volume === 0 ? (
              <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
                <path d="M11 5 6 9H2v6h4l5 4V5Z" />
                <path d="m22 9-6 6M16 9l6 6" />
              </svg>
            ) : (
              <Icon name="volume" />
            )}
          </button>
        </div>

        <input
          className="mini-player-seek"
          aria-label={t("Posisi lagu")}
          type="range"
          min="0"
          max={dur}
          step="1"
          value={pos}
          style={{ "--range-progress": `${seekPercent}%` } as CSSProperties}
          disabled={!dur || playback.loading}
          onChange={(e) =>
            void invoke("seek", { seconds: Number(e.target.value) }).catch((e) =>
              setError(errorText(e)),
            )
          }
        />
      </div>
    </main>
  );
}
