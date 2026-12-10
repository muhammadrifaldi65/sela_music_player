import { useTranslation, errorText } from "./i18n";
import { useEffect, useRef, useState, type CSSProperties } from "react";
import { invoke } from "@tauri-apps/api/core";
import { getCurrentWindow } from "@tauri-apps/api/window";
import {
  playback,
  platform,
  playTrack,
  changePlayback,
  type Entry,
  type PlaybackState,
} from "./playback";
import { Icon } from "./Icon";
import { SelaIcon } from "./SelaIcon";
import { Discord } from "./Discord";
import { submitTrackFeedback, useTrackFeedbackMap } from "./GenreDiscovery";
import { formatSleepCountdown, useSleepTimer } from "./sleepTimer";
import { getSavedSession, resumeSavedSession } from "./lastSession";
import { toggleMuteVolume } from "./shortcuts";
import { showToast } from "./toast";
import type { RepeatMode } from "./advance";
import { createVolumeWriter, type VolumeWriter } from "./volume";

function clock(seconds: number | null) {
  if (seconds === null) return "0:00";
  return `${Math.floor(seconds / 60)}:${Math.floor(seconds % 60)
    .toString()
    .padStart(2, "0")}`;
}

export function Transport({
  queueOpen = false,
  onOpenSettings,
  onOpenEqualizer,
  onOpenKaraoke,
  onOpenSleepTimer,
  onToggleMiniPlayer,
}: {
  queueOpen?: boolean;
  onOpenSettings?: () => void;
  onOpenEqualizer?: () => void;
  onOpenKaraoke?: () => void;
  onOpenSleepTimer?: () => void;
  onToggleMiniPlayer?: () => void;
}) {
  const { t: tr } = useTranslation();
  const sleepTimer = useSleepTimer();
  const [state, setState] = useState<PlaybackState>({
    position: null,
    duration: null,
    volume: 100,
    paused: true,
    ended: false,
  });
  const [entries, setEntries] = useState<Entry[]>([]),
    [error, setError] = useState(""),
    [, render] = useState(0);
  const [repeat, setRepeat] = useState<RepeatMode>("off"),
    [autoplay, setAutoplay] = useState(true),
    [nativeReady, setNativeReady] = useState(false);
  const [volume, setVolume] = useState(100),
    [skipping, setSkipping] = useState(false),
    [shuffledPulse, setShuffledPulse] = useState(false),
    [desktop, setDesktop] = useState(false),
    [maximized, setMaximized] = useState(false);
  const feedbackMap = useTrackFeedbackMap();

  useEffect(() => {
    let active = true;
    let unlistenResize: (() => void) | null = null;
    void platform
      .then(async (value) => {
        if (!active) return;
        const isDesk = value !== "android";
        setDesktop(isDesk);
        if (isDesk) {
          const win = getCurrentWindow();
          const syncMax = async () => {
            try {
              const isMax = await win.isMaximized();
              if (active) setMaximized(isMax);
            } catch {}
          };
          await syncMax();
          try {
            unlistenResize = await win.onResized(() => {
              void syncMax();
            });
          } catch {}
        }
      })
      .catch(() => {});
    return () => {
      active = false;
      unlistenResize?.();
    };
  }, []);
  const dragging = useRef(false);
  const optionRevision = useRef(0),
    optionPending = useRef(false);
  const [changingOptions, setChangingOptions] = useState(false);
  const volumeWriter = useRef<VolumeWriter | null>(null);

  if (!volumeWriter.current)
    volumeWriter.current = createVolumeWriter(
      (value) => invoke("set_volume", { volume: value }),
      (e) => setError(errorText(e)),
    );

  useEffect(() => {
    let active = true,
      pending = false;
    let queueRevision = 0,
      historyRevision: number | undefined,
      lastTrackId: string | null = null;
    let pollTimer: ReturnType<typeof setTimeout> | null = null;
    let nextDelay = 500;

    const schedulePoll = (delay: number) => {
      if (!active || document.hidden) return;
      if (pollTimer !== null) clearTimeout(pollTimer);
      pollTimer = setTimeout(() => {
        pollTimer = null;
        void poll();
      }, delay);
    };

    const changed = () => {
      const request = ++queueRevision;
      render((n) => n + 1);
      void invoke<Entry[]>("queue_entries")
        .then((rows) => {
          if (active && request === queueRevision) setEntries(rows);
        })
        .catch((e) => {
          if (active && request === queueRevision) setError(errorText(e));
        });
      schedulePoll(80);
    };
    changed();
    window.addEventListener("playback-changed", changed);
    window.addEventListener("queue-changed", changed);
    const poll = async () => {
      if (pending || !active || document.hidden) return;
      pending = true;
      const writer = volumeWriter.current!;
      const revision = writer.revision;
      const volumeBusy = writer.busy;
      const requesting = playback.requesting;
      const selectionRevision = playback.revision;
      const optionsVersion = optionRevision.current;
      const optionsBusy = optionPending.current;
      try {
        const next = await invoke<PlaybackState>("playback_state");
        nextDelay = !next.paused || next.loading ? 500 : 1500;
        if (
          !active ||
          requesting ||
          playback.requesting ||
          selectionRevision !== playback.revision
        )
          return;
        setState(next);
        playback.state = next;
        if (
          next.historyRevision !== undefined &&
          next.historyRevision !== historyRevision
        ) {
          historyRevision = next.historyRevision;
          window.dispatchEvent(new Event("history-changed"));
        }
        if (
          !dragging.current &&
          !volumeBusy &&
          !writer.busy &&
          writer.revision === revision
        )
          setVolume(next.volume);
        if (
          !optionsBusy &&
          !optionPending.current &&
          optionsVersion === optionRevision.current
        ) {
          if (next.repeat) setRepeat(next.repeat);
          if (next.autoplay !== undefined) setAutoplay(next.autoplay);
        }
        setNativeReady(true);
        if (
          !requesting &&
          !playback.requesting &&
          selectionRevision === playback.revision
        ) {
          const nextTrackId = next.track?.id ?? null;
          const changedEntry =
            (playback.current?.entry_id ?? null) !== (next.entryId ?? null);
          const changedTrack = lastTrackId !== nextTrackId;
          const changedLoading = playback.loading !== !!next.loading;
          const changedMode = !!next.mode && playback.mode !== next.mode;
          lastTrackId = nextTrackId;
          playback.current =
            next.track && next.entryId != null
              ? { entry_id: next.entryId, track: next.track }
              : null;
          playback.loading = !!next.loading;
          if (next.mode) playback.mode = next.mode;
          if (changedEntry || changedTrack || changedLoading || changedMode)
            window.dispatchEvent(new Event("playback-changed"));
          if (changedEntry) {
            if (next.historyRevision === undefined)
              window.dispatchEvent(new Event("history-changed"));
            window.dispatchEvent(new Event("queue-changed"));
          }
        }
        window.dispatchEvent(new Event("playback-state"));
      } catch (e) {
        if (active && selectionRevision === playback.revision)
          setError(errorText(e));
      } finally {
        pending = false;
        schedulePoll(nextDelay);
      }
    };
    const onVisibility = () => {
      if (document.hidden) {
        if (pollTimer !== null) {
          clearTimeout(pollTimer);
          pollTimer = null;
        }
      } else {
        void poll();
      }
    };
    document.addEventListener("visibilitychange", onVisibility);
    void poll();
    return () => {
      active = false;
      if (pollTimer !== null) clearTimeout(pollTimer);
      document.removeEventListener("visibilitychange", onVisibility);
      window.removeEventListener("playback-changed", changed);
      window.removeEventListener("queue-changed", changed);
    };
  }, []);

  async function options(nextRepeat: RepeatMode, nextAutoplay: boolean) {
    if (optionPending.current) return;
    optionPending.current = true;
    setChangingOptions(true);
    const request = ++optionRevision.current;
    try {
      await invoke("set_playback_options", {
        repeat: nextRepeat,
        autoplay: nextAutoplay,
      });
      if (request !== optionRevision.current) return;
      setRepeat(nextRepeat);
      setAutoplay(nextAutoplay);
    } catch (e) {
      if (request === optionRevision.current) setError(errorText(e));
    } finally {
      if (request === optionRevision.current) {
        optionPending.current = false;
        setChangingOptions(false);
      }
    }
  }

  async function skip(direction: number) {
    setSkipping(true);
    setError("");
    try {
      await changePlayback(
        direction < 0 ? "playback_previous" : "playback_next",
      );
    } catch (e) {
      setError(errorText(e));
    } finally {
      setSkipping(false);
    }
  }

  const index = entries.findIndex(
    (e) => e.entry_id === playback.current?.entry_id,
  );
  const savedSession = !playback.selected && !playback.current && !state.track ? getSavedSession() : null;
  const current = playback.selected ?? playback.current?.track ?? state.track ?? savedSession?.track;
  const isLocalTrack = Boolean(
    current && (current.id.startsWith("local:") || current.id.startsWith("content:")),
  );
  const isResumeCandidate = Boolean(savedSession && !state.track && !playback.current);
  const repeatLabels: Record<RepeatMode, string> = {
    off: tr("Ulang mati"),
    once: tr("Ulang sekali"),
    song: tr("Ulang lagu terus"),
    queue: tr("Ulang antrean"),
  };
  const failure = error || state.error;
  const seekPercent =
    state.duration && state.duration > 0
      ? Math.min(100, Math.max(0, ((state.position ?? 0) / state.duration) * 100))
      : 0;

  return (
    <footer
      className="player-bar"
      aria-label={tr("Kontrol pemutar")}
      aria-busy={playback.loading}
      data-tauri-drag-region
      onDoubleClick={(e) => {
        if (!desktop) return;
        const target = e.target as HTMLElement;
        if (target.closest("button, input, label, .lcd-capsule, .window-controls")) return;
        void getCurrentWindow()
          .toggleMaximize()
          .then(() => getCurrentWindow().isMaximized())
          .then(setMaximized)
          .catch(() => {});
      }}
    >
      {/* Left: Brand (shown in Now Playing) + Transport Controls */}
      <div className="transport-buttons" data-tauri-drag-region>
        <div className="player-bar-brand" data-tauri-drag-region>
          <SelaIcon size={26} />
          <div className="player-bar-brand-copy">
            <strong>Sela</strong>
            <span>By PGM Community</span>
          </div>
        </div>
        <button
          className="icon-button shuffle-button"
          aria-label={tr("Acak antrean")}
          title={tr("Acak antrean")}
          aria-pressed={shuffledPulse}
          disabled={entries.length < 2}
          onClick={async () => {
            try {
              setError("");
              await invoke("shuffle_queue");
              window.dispatchEvent(new Event("queue-changed"));
              setShuffledPulse(true);
              setTimeout(() => setShuffledPulse(false), 1200);
            } catch (e) {
              setError(errorText(e));
            }
          }}
        >
          <svg
            width="16"
            height="16"
            viewBox="0 0 24 24"
            fill="none"
            stroke="currentColor"
            strokeWidth="1.9"
            strokeLinecap="round"
            strokeLinejoin="round"
            aria-hidden="true"
          >
            <path d="M16 3h5v5M4 20 21 3M21 16v5h-5M15 15l6 6M4 4l5 5" />
          </svg>
        </button>

        <button
          className="repeat-button"
          aria-label={tr(repeatLabels[repeat])}
          title={tr("{label} — klik untuk ganti", {
            label: tr(repeatLabels[repeat]),
          })}
          aria-pressed={repeat !== "off"}
          disabled={!nativeReady || changingOptions}
          onClick={() => {
            const modes: RepeatMode[] = ["off", "once", "song", "queue"];
            void options(
              modes[(modes.indexOf(repeat) + 1) % modes.length],
              autoplay,
            );
          }}
        >
          <svg
            width="17"
            height="17"
            viewBox="0 0 24 24"
            fill="none"
            stroke="currentColor"
            strokeWidth="1.9"
            aria-hidden="true"
          >
            <path d="M4 10V8a3 3 0 0 1 3-3h13m-4-3 4 3-4 3M20 14v2a3 3 0 0 1-3 3H4m4-3-4 3 4 3" />
          </svg>
          {repeat !== "off" && (
            <span>
              {repeat === "once" ? "1" : repeat === "song" ? "∞" : "≡"}
            </span>
          )}
        </button>

        <button
          className="icon-button transport-prev"
          aria-label={tr("Lagu sebelumnya")}
          title={tr("Lagu sebelumnya")}
          disabled={!current || skipping}
          onClick={() => void skip(-1)}
        >
          <Icon name="previous" />
        </button>

        <button
          className="play-button"
          aria-label={
            state.paused || !state.track || state.position === null
              ? tr("Putar")
              : tr("Jeda")
          }
          title={tr("Putar / jeda")}
          disabled={playback.loading || (!current && !state.track)}
          onClick={async () => {
            try {
              setError("");
              if (isResumeCandidate && savedSession) {
                await resumeSavedSession(savedSession);
              } else if (
                (!state.track ||
                  state.position === null ||
                  state.ended ||
                  state.error) &&
                playback.current
              ) {
                await playTrack(
                  playback.current.track,
                  playback.current.entry_id,
                );
              } else {
                await invoke("set_paused", { paused: !state.paused });
              }
            } catch (e) {
              setError(errorText(e));
            }
          }}
        >
          <Icon
            name={
              state.paused || !state.track || state.position === null
                ? "play"
                : "pause"
            }
          />
        </button>

        <button
          className="icon-button transport-next"
          aria-label={tr("Lagu berikutnya")}
          title={tr("Lagu berikutnya")}
          disabled={
            !current ||
            skipping ||
            (!autoplay && repeat !== "queue" && index >= entries.length - 1)
          }
          onClick={() => void skip(1)}
        >
          <Icon name="next" />
        </button>

        <label className="autoplay-pill" title={tr("Putar otomatis")}>
          <input
            type="checkbox"
            checked={autoplay}
            disabled={!nativeReady || changingOptions}
            onChange={(e) => void options(repeat, e.target.checked)}
          />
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
            <path d="M18.178 8c5.096 0 5.096 8 0 8-5.095 0-7.133-8-12.739-8-4.585 0-4.585 8 0 8 5.606 0 7.644-8 12.74-8Z" />
          </svg>
        </label>
      </div>

      {/* Center: Iconic Apple Music LCD Now Playing Capsule */}
      <div className="lcd-capsule">
        <button
          className="now-playing"
          aria-label={tr("Buka artwork dan lirik")}
          disabled={!current}
          onClick={() => window.dispatchEvent(new Event("toggle-now-playing"))}
        >
          <div className="now-playing-art-wrap">
            {current && !isLocalTrack ? (
              <img
                src={`https://i.ytimg.com/vi/${current.id}/mqdefault.jpg`}
                alt=""
              />
            ) : (
              <div className="empty-art">
                <SelaIcon size={24} />
              </div>
            )}
          </div>
          <div className="now-playing-copy">
            <strong>{current?.title ?? tr("Temukan lagu berikutnya")}</strong>
            <span role={playback.loading ? "status" : undefined}>
              {playback.loading
                ? tr("Menyiapkan media…")
                : (current?.channel ?? "Sela · By PGM Community")}
            </span>
          </div>
        </button>

        <div className="timeline">
          <span className="timeline-elapsed">
            {clock(
              isResumeCandidate && savedSession && savedSession.position > 0
                ? savedSession.position
                : state.position,
            )}
          </span>
          <input
            aria-label={tr("Posisi lagu")}
            type="range"
            min="0"
            max={state.duration ?? 0}
            step="1"
            value={state.position ?? 0}
            style={{ "--range-progress": `${seekPercent}%` } as CSSProperties}
            disabled={!state.duration || playback.loading}
            onChange={(e) =>
              void invoke("seek", { seconds: Number(e.target.value) }).catch(
                (e) => setError(errorText(e)),
              )
            }
          />
          <span className="timeline-duration">{clock(state.duration)}</span>
        </div>
      </div>

      {/* Right: Volume, Lyrics, Up Next Queue, Discord, Settings & Window Controls */}
      <div className="player-extras" data-tauri-drag-region>
        <div className="volume-cluster">
          <button
            type="button"
            className="volume-mute-btn"
            aria-label={
              volume === 0 ? tr("Aktifkan suara") : tr("Bisukan suara")
            }
            title={volume === 0 ? tr("Aktifkan suara (M)") : tr("Bisukan (M)")}
            onClick={() => {
              void toggleMuteVolume()
                .then((next) => setVolume(next))
                .catch((e) => setError(errorText(e)));
            }}
          >
            {volume === 0 ? (
              <svg
                width="16"
                height="16"
                viewBox="0 0 24 24"
                fill="none"
                stroke="currentColor"
                strokeWidth="1.9"
                strokeLinecap="round"
                strokeLinejoin="round"
                aria-hidden="true"
              >
                <path d="M11 5 6 9H2v6h4l5 4V5Z" />
                <path d="m22 9-6 6M16 9l6 6" />
              </svg>
            ) : (
              <Icon name="volume" />
            )}
          </button>
          <input
            aria-label={tr("Volume")}
            aria-valuetext={`${volume}%`}
            type="range"
            min="0"
            max="100"
            value={volume}
            style={{ "--range-progress": `${volume}%` } as CSSProperties}
            onPointerDown={(e) => {
              dragging.current = true;
              e.currentTarget.setPointerCapture(e.pointerId);
            }}
            onPointerUp={() => {
              dragging.current = false;
            }}
            onPointerCancel={() => {
              dragging.current = false;
            }}
            onLostPointerCapture={() => {
              dragging.current = false;
            }}
            onBlur={() => {
              dragging.current = false;
            }}
            onChange={(e) => {
              const value = Number(e.target.value);
              setVolume(value);
              volumeWriter.current!.set(value);
            }}
          />
        </div>

        <button
          className="icon-button topbar-like-btn"
          aria-label={
            current && feedbackMap[current.id] === 1
              ? tr("Hapus suka")
              : tr("Sukai lagu ini")
          }
          title={
            current && feedbackMap[current.id] === 1
              ? tr("Hapus suka")
              : tr("Sukai lagu ini")
          }
          aria-pressed={Boolean(current && !isLocalTrack && feedbackMap[current.id] === 1)}
          disabled={!current || isLocalTrack}
          onClick={() => {
            if (!current) return;
            const nextSignal = feedbackMap[current.id] === 1 ? 0 : 1;
            void submitTrackFeedback(current, nextSignal)
              .then(() =>
                showToast(
                  nextSignal === 1
                    ? tr("Ditambahkan ke Lagu yang Disukai")
                    : tr("Dihapus dari Lagu yang Disukai"),
                ),
              )
              .catch((e) => setError(errorText(e)));
          }}
        >
          <svg
            width="17"
            height="17"
            viewBox="0 0 24 24"
            fill={current && feedbackMap[current.id] === 1 ? "currentColor" : "none"}
            stroke="currentColor"
            strokeWidth="1.9"
            strokeLinecap="round"
            strokeLinejoin="round"
            aria-hidden="true"
          >
            <path d="M19 14c1.49-1.46 3-3.21 3-5.5A5.5 5.5 0 0 0 16.5 3c-1.76 0-3 .5-4.5 2-1.5-1.5-2.74-2-4.5-2A5.5 5.5 0 0 0 2 8.5c0 2.3 1.5 4.05 3 5.5l7 7Z" />
          </svg>
        </button>

        <button
          className="icon-button lyrics-quick-btn"
          aria-label={tr("Lirik")}
          title={tr("Lirik")}
          disabled={!current}
          onClick={() => window.dispatchEvent(new Event("toggle-now-playing"))}
        >
          <svg
            width="18"
            height="18"
            viewBox="0 0 24 24"
            fill="none"
            stroke="currentColor"
            strokeWidth="1.8"
            strokeLinecap="round"
            strokeLinejoin="round"
            aria-hidden="true"
          >
            <path d="M5 4h14a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2h-7.5L7 21v-3H5a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2Z" />
            <path d="M9.4 9.5a1.1 1.1 0 1 0 0 2.2c.6 0 1.1-.4 1.1-1.1V13a1.5 1.5 0 0 1-1.4 1.5M14.4 9.5a1.1 1.1 0 1 0 0 2.2c.6 0 1.1-.4 1.1-1.1V13a1.5 1.5 0 0 1-1.4 1.5" />
          </svg>
        </button>

        <button
          className="icon-button queue-btn"
          aria-label={tr("Lihat antrean")}
          title={tr("Lihat antrean")}
          aria-pressed={queueOpen}
          onClick={() => window.dispatchEvent(new Event("toggle-queue"))}
        >
          <Icon name="queue" />
        </button>

        <div className="topbar-utilities">
          {onOpenKaraoke && (
            <button
              className="icon-button karaoke-icon-btn"
              aria-label={tr("Layar Video Karaoke")}
              title={tr("Layar Video Karaoke")}
              disabled={!current}
              onClick={onOpenKaraoke}
            >
              <svg
                width="17"
                height="17"
                viewBox="0 0 24 24"
                fill="none"
                stroke="currentColor"
                strokeWidth="1.85"
                strokeLinecap="round"
                strokeLinejoin="round"
                aria-hidden="true"
              >
                <rect x="2.5" y="4.5" width="19" height="13" rx="2.5" />
                <path d="M8 20.5h8M12 17.5v3" />
                <path d="m10.5 9.2 4 2.3-4 2.3V9.2Z" fill="currentColor" stroke="none" />
              </svg>
            </button>
          )}
          {onOpenSleepTimer && (
            <button
              className={`icon-button sleep-icon-btn ${sleepTimer.mode !== "off" ? "has-timer" : ""}`}
              aria-label={tr("Timer Tidur")}
              title={
                sleepTimer.mode === "countdown"
                  ? `${tr("Timer Tidur")}: ${formatSleepCountdown(sleepTimer.remainingSeconds)}`
                  : sleepTimer.mode === "end-of-track"
                    ? tr("Berhenti setelah lagu ini selesai")
                    : tr("Timer Tidur")
              }
              aria-pressed={sleepTimer.mode !== "off"}
              onClick={onOpenSleepTimer}
            >
              <svg
                width="17"
                height="17"
                viewBox="0 0 24 24"
                fill="none"
                stroke="currentColor"
                strokeWidth="1.85"
                strokeLinecap="round"
                strokeLinejoin="round"
                aria-hidden="true"
              >
                <path d="M21 12.79A9 9 0 1 1 11.21 3a7 7 0 0 0 9.79 9.79Z" />
              </svg>
              {sleepTimer.mode !== "off" && (
                <span className="sleep-badge">
                  {sleepTimer.mode === "end-of-track"
                    ? "1♪"
                    : formatSleepCountdown(sleepTimer.remainingSeconds)}
                </span>
              )}
            </button>
          )}
          {onOpenEqualizer && (
            <button
              className="icon-button eq-icon-btn"
              aria-label={tr("Equalizer & Audio")}
              title={tr("Equalizer & Audio")}
              onClick={onOpenEqualizer}
            >
              <svg
                width="17"
                height="17"
                viewBox="0 0 24 24"
                fill="none"
                stroke="currentColor"
                strokeWidth="1.85"
                strokeLinecap="round"
                strokeLinejoin="round"
                aria-hidden="true"
              >
                <path d="M4 21v-7M4 10V3M12 21v-9M12 8V3M20 21v-5M20 12V3M2 14h4M10 8h4M18 16h4" />
              </svg>
            </button>
          )}
          {onToggleMiniPlayer && (
            <button
              className="icon-button mini-icon-btn"
              aria-label={tr("Mini Player")}
              title={tr("Mini Player")}
              onClick={onToggleMiniPlayer}
            >
              <svg
                width="17"
                height="17"
                viewBox="0 0 24 24"
                fill="none"
                stroke="currentColor"
                strokeWidth="1.85"
                strokeLinecap="round"
                strokeLinejoin="round"
                aria-hidden="true"
              >
                <rect x="3" y="4" width="18" height="16" rx="2.5" />
                <rect x="12" y="12" width="7" height="5" rx="1" fill="currentColor" stroke="none" />
              </svg>
            </button>
          )}
          <Discord />
          {onOpenSettings && (
            <button
              className="icon-button settings-icon-btn"
              aria-label={tr("Pengaturan")}
              title={tr("Pengaturan")}
              onClick={onOpenSettings}
            >
              <svg
                width="18"
                height="18"
                viewBox="0 0 24 24"
                fill="none"
                stroke="currentColor"
                strokeWidth="1.8"
                strokeLinecap="round"
                strokeLinejoin="round"
                aria-hidden="true"
              >
                <circle cx="12" cy="12" r="3" />
                <path d="M19.4 15a1.65 1.65 0 0 0 .33 1.82l.06.06a2 2 0 1 1-2.83 2.83l-.06-.06a1.65 1.65 0 0 0-1.82-.33 1.65 1.65 0 0 0-1 1.51V21a2 2 0 1 1-4 0v-.09A1.65 1.65 0 0 0 9 19.4a1.65 1.65 0 0 0-1.82.33l-.06.06a2 2 0 1 1-2.83-2.83l.06-.06a1.65 1.65 0 0 0 .33-1.82 1.65 1.65 0 0 0-1.51-1H3a2 2 0 1 1 0-4h.09A1.65 1.65 0 0 0 4.6 9a1.65 1.65 0 0 0-.33-1.82l-.06-.06a2 2 0 1 1 2.83-2.83l.06.06a1.65 1.65 0 0 0 1.82.33H9a1.65 1.65 0 0 0 1-1.51V3a2 2 0 1 1 4 0v.09a1.65 1.65 0 0 0 1 1.51 1.65 1.65 0 0 0 1.82-.33l.06-.06a2 2 0 1 1 2.83 2.83l-.06.06a1.65 1.65 0 0 0-.33 1.82V9c.26.6.79 1 1.51 1H21a2 2 0 1 1 0 4h-.09a1.65 1.65 0 0 0-1.51 1Z" />
              </svg>
            </button>
          )}
        </div>
        {desktop && (
          <div className="window-controls" aria-label="Window controls">
            <button
              type="button"
              className="win-btn"
              aria-label="Minimize"
              title="Minimize"
              onClick={() => void getCurrentWindow().minimize().catch(() => {})}
            >
              <svg width="11" height="11" viewBox="0 0 12 12" aria-hidden="true">
                <path d="M1.5 6h9" stroke="currentColor" strokeWidth="1.2" />
              </svg>
            </button>
            <button
              type="button"
              className="win-btn"
              aria-label={maximized ? "Restore" : "Maximize"}
              title={maximized ? "Restore" : "Maximize"}
              onClick={() =>
                void getCurrentWindow()
                  .toggleMaximize()
                  .then(() => getCurrentWindow().isMaximized())
                  .then(setMaximized)
                  .catch(() => {})
              }
            >
              <svg width="11" height="11" viewBox="0 0 12 12" fill="none" aria-hidden="true">
                {maximized ? (
                  <>
                    <path d="M3.5 3.5V1.8h6.7v6.7H8.5" stroke="currentColor" strokeWidth="1.15" />
                    <rect x="1.8" y="3.5" width="6.7" height="6.7" stroke="currentColor" strokeWidth="1.15" />
                  </>
                ) : (
                  <rect x="1.8" y="1.8" width="8.4" height="8.4" rx="1" stroke="currentColor" strokeWidth="1.15" />
                )}
              </svg>
            </button>
            <button
              type="button"
              className="win-btn win-close"
              aria-label="Close"
              title="Close"
              onClick={() => void getCurrentWindow().close().catch(() => {})}
            >
              <svg width="11" height="11" viewBox="0 0 12 12" aria-hidden="true">
                <path d="M2 2l8 8M10 2l-8 8" stroke="currentColor" strokeWidth="1.25" strokeLinecap="round" />
              </svg>
            </button>
          </div>
        )}
      </div>

      {failure && (
        <p role="alert" className="player-error">
          {error || errorText(state.error)}
          {error && (
            <button aria-label={tr("Tutup pesan")} onClick={() => setError("")}>
              ×
            </button>
          )}
        </p>
      )}
    </footer>
  );
}
