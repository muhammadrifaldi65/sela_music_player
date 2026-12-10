import { useTranslation, errorText } from "./i18n";
import { useEffect, useLayoutEffect, useRef, useState, type CSSProperties } from "react";
import { invoke } from "@tauri-apps/api/core";
import { playback, platform, changePlayback, playTrack } from "./playback";
import { Lyrics } from "./Lyrics";
import { Queue } from "./Queue";
import { Icon } from "./Icon";
import { SelaIcon } from "./SelaIcon";
import { submitTrackFeedback, useTrackFeedbackMap } from "./GenreDiscovery";
import { formatSleepCountdown, useSleepTimer } from "./sleepTimer";
import {
  clearAbLoop,
  formatLoopTime,
  setLoopA,
  setLoopB,
  useAbLoop,
} from "./abLoop";
import { openChannel } from "./ChannelView";
import { showToast } from "./toast";
import type { RepeatMode } from "./advance";
import "./PlayerLyrics.css";

function clock(seconds: number | null | undefined) {
  if (seconds == null || !Number.isFinite(seconds)) return "0:00";
  return `${Math.floor(seconds / 60)}:${Math.floor(seconds % 60)
    .toString()
    .padStart(2, "0")}`;
}
export function NowPlaying() {
  const { t: tr } = useTranslation();
  const [tab, setTab] = useState<"queue" | "lyrics">("lyrics");
  const feedbackMap = useTrackFeedbackMap();
  const sleepTimer = useSleepTimer();
  const abLoop = useAbLoop();
  const [phase, setPhase] = useState<"closed" | "entering" | "open" | "closing">("closed"),
    [, refresh] = useState(0),
    [desktop, setDesktop] = useState(false),
    [switching, setSwitching] = useState(false),
    [error, setError] = useState("");
  const back = useRef<HTMLButtonElement>(null),
    surface = useRef<HTMLDivElement>(null),
    panel = useRef<HTMLElement>(null);
  const surfaceWrites = useRef(Promise.resolve());
  const open = phase !== "closed";
  const track = playback.selected ?? playback.current?.track ?? playback.state?.track ?? null;
  const isLocalTrack = Boolean(
    track && (track.id.startsWith("local:") || track.id.startsWith("content:")),
  );
  useLayoutEffect(() => {
    if (phase !== "entering" && phase !== "closing") return;
    let active = true;
    // Follow the CSS duration, including reduced motion; ignore interrupted runs.
    const animations = panel.current?.getAnimations() ?? [];
    void Promise.allSettled(animations.map((animation) => animation.finished)).then(() => {
      if (active) setPhase(phase === "closing" ? "closed" : "open");
    });
    return () => { active = false; };
  }, [phase]);
  useEffect(() => {
    document.body.classList.toggle("now-playing-open", open);
    return () => {
      document.body.classList.remove("now-playing-open");
    };
  }, [open]);
  useEffect(() => {
    if (!open) return;
    const previous = document.activeElement as HTMLElement | null;
    back.current?.focus();
    const shell = document.querySelector<HTMLElement>(".shell");
    if (shell) shell.inert = true;
    const overflow = document.body.style.overflow;
    document.body.style.overflow = "hidden";
    const key = (event: KeyboardEvent) => {
      if (event.key === "Escape" && !document.querySelector("dialog[open]")) {
        event.preventDefault();
        setPhase((value) => value === "closed" ? value : "closing");
      }
    };
    window.addEventListener("keydown", key);
    return () => {
      window.removeEventListener("keydown", key);
      if (shell) shell.inert = false;
      document.body.style.overflow = overflow;
      previous?.focus();
    };
  }, [open]);
  useEffect(() => {
    void platform
      .then((value) => setDesktop(value !== "android"))
      .catch((e) => setError(errorText(e)));
    const show = () => {
      if (playback.current || playback.selected || playback.state?.track) {
        setPhase((value) => value === "closed" || value === "closing" ? "entering" : "closing");
      }
    };
    const changed = () => refresh((v) => v + 1);
    window.addEventListener("toggle-now-playing", show);
    window.addEventListener("playback-changed", changed);
    window.addEventListener("playback-state", changed);
    return () => {
      window.removeEventListener("toggle-now-playing", show);
      window.removeEventListener("playback-changed", changed);
      window.removeEventListener("playback-state", changed);
    };
  }, []);
  useLayoutEffect(() => {
    if (!desktop || phase !== "open" || !surface.current) return;
    let frame = 0,
      alive = true,
      busy = false;
    type Bounds = {
      x: number;
      y: number;
      width: number;
      height: number;
      visible: boolean;
    };
    let pending: Bounds | null = null;
    let lastSent: Bounds | null = null;
    const sameBounds = (a: Bounds | null, b: Bounds) => {
      if (!a) return false;
      if (!a.visible && !b.visible) return true;
      return (
        a.visible === b.visible &&
        Math.round(a.x) === Math.round(b.x) &&
        Math.round(a.y) === Math.round(b.y) &&
        Math.round(a.width) === Math.round(b.width) &&
        Math.round(a.height) === Math.round(b.height)
      );
    };
    const send = async () => {
      if (busy) return;
      busy = true;
      try {
        while (pending) {
          const bounds = pending;
          pending = null;
          if (sameBounds(lastSent, bounds)) continue;
          lastSent = bounds;
          surfaceWrites.current = surfaceWrites.current.then(async () => {
            if (!alive) return;
            try {
              await invoke("set_video_bounds", bounds);
            } catch (e) {
              if (alive) setError(errorText(e));
            }
          });
          await surfaceWrites.current;
        }
      } finally {
        busy = false;
      }
    };
    const measure = () => {
      frame = 0;
      const rect = surface.current?.getBoundingClientRect(),
        clip = panel.current?.getBoundingClientRect();
      if (!rect || !clip) return;
      const fullyVisible =
        rect.top >= clip.top &&
        rect.bottom <= clip.bottom &&
        rect.left >= 0 &&
        rect.right <= window.innerWidth;
      const obscured = !!document.querySelector(
        "dialog[open],.queue-container.open,.karaoke-stage,.drive-mode",
      );
      pending = {
        x: rect.x,
        y: rect.y,
        width: rect.width,
        height: rect.height,
        visible:
          playback.mode === "video" &&
          !document.hidden &&
          fullyVisible &&
          !obscured,
      };
      void send();
    };
    const schedule = () => {
      if (!frame) frame = requestAnimationFrame(measure);
    };
    const observer = new ResizeObserver(schedule);
    observer.observe(surface.current);
    if (panel.current) observer.observe(panel.current);
    const overlays = new MutationObserver(schedule);
    overlays.observe(document.body, {
      subtree: true,
      attributes: true,
      attributeFilter: ["class", "open"],
      childList: true,
    });
    window.addEventListener("playback-changed", schedule);
    window.addEventListener("resize", schedule);
    window.addEventListener("scroll", schedule, true);
    document.addEventListener("visibilitychange", schedule);
    window.visualViewport?.addEventListener("resize", schedule);
    window.visualViewport?.addEventListener("scroll", schedule);
    schedule();
    return () => {
      alive = false;
      cancelAnimationFrame(frame);
      observer.disconnect();
      overlays.disconnect();
      window.removeEventListener("playback-changed", schedule);
      window.removeEventListener("resize", schedule);
      window.removeEventListener("scroll", schedule, true);
      document.removeEventListener("visibilitychange", schedule);
      window.visualViewport?.removeEventListener("resize", schedule);
      window.visualViewport?.removeEventListener("scroll", schedule);
      pending = null;
      surfaceWrites.current = surfaceWrites.current.then(async () => {
        try {
          await invoke("set_video_bounds", {
            x: 0,
            y: 0,
            width: 0,
            height: 0,
            visible: false,
          });
        } catch (e) {
          setError(errorText(e));
        }
      });
    };
  }, [desktop, phase, !!track]);
  if (!open || !track) return null;
  const artwork = isLocalTrack
    ? ""
    : `https://i.ytimg.com/vi/${track.id}/hqdefault.jpg`;
  return (
    <section
      ref={panel}
      className={`expanded-player is-${phase}`}
      style={artwork ? ({ "--artwork": `url("${artwork}")` } as CSSProperties) : undefined}
      aria-label={tr("Sedang diputar")}
      role="region"
    >
      <div className="mobile-sheet-grabber" aria-hidden="true" />
      <div className="expanded-header">
        <button ref={back} className="back-player" onClick={() => setPhase("closing")}>
          <svg viewBox="0 0 24 24" aria-hidden="true"><path d="m6 9 6 6 6-6" /></svg>{tr("Kembali")}
        </button>
        <span>{tr("Sedang diputar")}</span>
        <div className="expanded-header-right">
          <button
            type="button"
            className="np-drive-btn"
            title={tr("Mode Fokus / Berkendara")}
            onClick={() => {
              setPhase("closed");
              setTimeout(
                () => window.dispatchEvent(new Event("open-drive-mode")),
                40,
              );
            }}
          >
            <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
              <circle cx="12" cy="12" r="9" />
              <circle cx="12" cy="12" r="2.5" />
              <path d="M12 14.5V21M3.5 10h17" />
            </svg>
            <span>{tr("Fokus")}</span>
          </button>
          <span className="expanded-brand">
            <SelaIcon size={22} />
            Sela
          </span>
        </div>
      </div>
      <div className="expanded-columns">
        <div className="expanded-art">
          {desktop && (
            <div className="media-mode-row">
              <div
                className="media-mode"
                role="group"
                aria-label={tr("Mode pemutaran")}
              >
                {(["audio", "video"] as const).map((mode) => (
                  <button
                    key={mode}
                    aria-pressed={playback.mode === mode}
                    disabled={switching || playback.loading}
                    onClick={async () => {
                      setSwitching(true);
                      setError("");
                      try {
                        await changePlayback("set_video_mode", mode);
                      } catch (e) {
                        setError(errorText(e));
                      } finally {
                        setSwitching(false);
                      }
                    }}
                  >
                    {mode === "audio" ? tr("Audio") : tr("Video")}
                  </button>
                ))}
              </div>
              <button
                type="button"
                className="expand-video-btn"
                title={tr("Layar Video Karaoke")}
                disabled={switching || playback.loading || isLocalTrack}
                onClick={() => {
                  setPhase("closed");
                  setTimeout(
                    () => window.dispatchEvent(new Event("open-karaoke")),
                    40,
                  );
                }}
              >
                <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
                  <path d="M15 3h6v6M9 21H3v-6M21 3l-7 7M3 21l7-7" />
                </svg>
                {tr("Layar Besar")}
              </button>
            </div>
          )}
          <div
            ref={surface}
            className={`media-surface ${playback.mode === "video" ? "video-mode" : ""}`}
            aria-label={
              playback.mode === "video" ? tr("Video lagu") : tr("Artwork lagu")
            }
          >
            {artwork ? (
              <img
                src={artwork}
                alt={tr("Artwork {title}", { title: track.title })}
              />
            ) : (
              <div className="empty-art" style={{ width: "100%", height: "100%", display: "grid", placeItems: "center" }}>
                <SelaIcon size={96} />
              </div>
            )}
          </div>
          {(switching || playback.loading) && (
            <p role="status" className="media-status">
              {tr("Menyiapkan media…")}
            </p>
          )}
          {error && <p role="alert">{error}</p>}
          <div className="now-playing-meta-row">
            <div>
              <h2>{track.title}</h2>
              {track.channel && !isLocalTrack ? (
                <button
                  type="button"
                  className="np-channel-link"
                  title={tr("Lihat channel uploader")}
                  onClick={() => openChannel(track.channel, track.id)}
                >
                  {track.channel} ›
                </button>
              ) : (
                <p>{track.channel}</p>
              )}
              <div className="np-badges-row">
                {playback.state?.audioInfo && (
                  <span
                    className={
                      playback.state.audioInfo.lossless
                        ? "audio-quality-pill is-lossless"
                        : "audio-quality-pill"
                    }
                  >
                    {playback.state.audioInfo.lossless ? "LOSSLESS · " : ""}
                    {playback.state.audioInfo.codec}
                    {playback.state.audioInfo.sampleRate
                      ? ` · ${(playback.state.audioInfo.sampleRate / 1000).toFixed(1)} kHz`
                      : ""}
                    {!playback.state.audioInfo.lossless &&
                    playback.state.audioInfo.bitrateKbps
                      ? ` · ${playback.state.audioInfo.bitrateKbps} kbps`
                      : ""}
                  </span>
                )}
                <span className="ab-loop-mini" role="group" aria-label="A-B Loop">
                  <button
                    type="button"
                    className={abLoop.pointA !== null ? "is-active" : undefined}
                    title={tr("Tandai awal loop (A)")}
                    onClick={setLoopA}
                  >
                    A{abLoop.pointA !== null ? ` ${formatLoopTime(abLoop.pointA)}` : ""}
                  </button>
                  <button
                    type="button"
                    className={abLoop.pointB !== null ? "is-active" : undefined}
                    title={tr("Tandai akhir loop (B)")}
                    onClick={setLoopB}
                  >
                    B{abLoop.pointB !== null ? ` ${formatLoopTime(abLoop.pointB)}` : ""}
                  </button>
                  {(abLoop.pointA !== null || abLoop.pointB !== null) && (
                    <button
                      type="button"
                      title={tr("Hapus A-B Loop")}
                      onClick={clearAbLoop}
                    >
                      ✕
                    </button>
                  )}
                </span>
              </div>
            </div>
            <div className="now-playing-feedback" role="group" aria-label={tr("Umpan balik lagu")}>
              <button
                type="button"
                className="np-fb-btn"
                aria-pressed={!isLocalTrack && feedbackMap[track.id] === 1}
                disabled={isLocalTrack}
                aria-label={
                  feedbackMap[track.id] === 1
                    ? tr("Hapus suka")
                    : tr("Sukai lagu ini")
                }
                title={
                  feedbackMap[track.id] === 1
                    ? tr("Hapus suka")
                    : tr("Sukai lagu ini")
                }
                onClick={() => {
                  const nextSignal = feedbackMap[track.id] === 1 ? 0 : 1;
                  void submitTrackFeedback(track, nextSignal).catch((e) =>
                    setError(errorText(e)),
                  );
                }}
              >
                <svg
                  width="18"
                  height="18"
                  viewBox="0 0 24 24"
                  fill={feedbackMap[track.id] === 1 ? "currentColor" : "none"}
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
                type="button"
                className="np-fb-btn"
                aria-pressed={!isLocalTrack && feedbackMap[track.id] === -1}
                disabled={isLocalTrack}
                aria-label={tr("Kurangi lagu seperti ini")}
                title={tr("Kurangi lagu seperti ini")}
                onClick={() => {
                  const nextSignal = feedbackMap[track.id] === -1 ? 0 : -1;
                  void submitTrackFeedback(track, nextSignal).catch((e) =>
                    setError(errorText(e)),
                  );
                }}
              >
                <svg
                  width="17"
                  height="17"
                  viewBox="0 0 24 24"
                  fill={feedbackMap[track.id] === -1 ? "currentColor" : "none"}
                  stroke="currentColor"
                  strokeWidth="1.9"
                  strokeLinecap="round"
                  strokeLinejoin="round"
                  aria-hidden="true"
                >
                  <path d="M17 14V2M9 18.12 10 14H4.17a2 2 0 0 1-1.92-2.56l2.33-8A2 2 0 0 1 6.5 2H20a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2h-2.76a2 2 0 0 0-1.79 1.11L12 22a3.13 3.13 0 0 1-3-3.88Z" />
                </svg>
              </button>
              <button
                type="button"
                className={`np-fb-btn ${sleepTimer.mode !== "off" ? "is-timer-active" : ""}`}
                aria-pressed={sleepTimer.mode !== "off"}
                aria-label={tr("Timer Tidur")}
                title={
                  sleepTimer.mode === "countdown"
                    ? `${tr("Timer Tidur")}: ${formatSleepCountdown(sleepTimer.remainingSeconds)}`
                    : tr("Timer Tidur")
                }
                onClick={() => window.dispatchEvent(new Event("open-sleep-timer"))}
              >
                <svg
                  width="17"
                  height="17"
                  viewBox="0 0 24 24"
                  fill={sleepTimer.mode !== "off" ? "currentColor" : "none"}
                  stroke="currentColor"
                  strokeWidth="1.9"
                  strokeLinecap="round"
                  strokeLinejoin="round"
                  aria-hidden="true"
                >
                  <path d="M21 12.79A9 9 0 1 1 11.21 3a7 7 0 0 0 9.79 9.79Z" />
                </svg>
              </button>
            </div>
          </div>
          <div className="mobile-sheet-controls">
            <div className="mobile-sheet-scrubber">
              <input
                aria-label={tr("Posisi lagu")}
                type="range"
                min="0"
                max={playback.state?.duration ?? 0}
                step="1"
                value={playback.state?.position ?? 0}
                style={{
                  "--range-progress": `${
                    playback.state?.duration
                      ? Math.min(
                          100,
                          Math.max(
                            0,
                            ((playback.state.position ?? 0) /
                              playback.state.duration) *
                              100,
                          ),
                        )
                      : 0
                  }%`,
                } as CSSProperties}
                disabled={!playback.state?.duration || playback.loading}
                onChange={(e) =>
                  void invoke("seek", { seconds: Number(e.target.value) }).catch(
                    (err) => setError(errorText(err)),
                  )
                }
              />
              <div className="mobile-sheet-times">
                <span>{clock(playback.state?.position)}</span>
                <span>{clock(playback.state?.duration)}</span>
              </div>
            </div>
            <div className="mobile-sheet-transport">
              <button
                type="button"
                className="icon-button mobile-sheet-aux"
                aria-label={tr("Acak antrean")}
                title={tr("Acak antrean")}
                disabled={playback.loading}
                onClick={async () => {
                  try {
                    await invoke("shuffle_queue");
                    window.dispatchEvent(new Event("queue-changed"));
                    showToast(tr("Antrean diacak."));
                  } catch (err) {
                    setError(errorText(err));
                  }
                }}
              >
                <svg width="17" height="17" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.9" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
                  <path d="M16 3h5v5M4 20 21 3M21 16v5h-5M15 15l6 6M4 4l5 5" />
                </svg>
              </button>
              <button
                type="button"
                className="icon-button"
                aria-label={tr("Lagu sebelumnya")}
                disabled={playback.loading}
                onClick={() =>
                  void changePlayback("playback_previous").catch((err) =>
                    setError(errorText(err)),
                  )
                }
              >
                <Icon name="previous" />
              </button>
              <button
                type="button"
                className="mobile-sheet-play"
                aria-label={
                  playback.state?.paused || playback.state?.position == null
                    ? tr("Putar")
                    : tr("Jeda")
                }
                disabled={playback.loading}
                onClick={async () => {
                  try {
                    setError("");
                    const s = playback.state;
                    if (
                      (!s || s.position === null || s.ended || s.error) &&
                      playback.current
                    ) {
                      await playTrack(
                        playback.current.track,
                        playback.current.entry_id,
                      );
                    } else {
                      await invoke("set_paused", { paused: !s?.paused });
                    }
                  } catch (err) {
                    setError(errorText(err));
                  }
                }}
              >
                <Icon
                  name={
                    playback.state?.paused || playback.state?.position == null
                      ? "play"
                      : "pause"
                  }
                />
              </button>
              <button
                type="button"
                className="icon-button"
                aria-label={tr("Lagu berikutnya")}
                disabled={playback.loading}
                onClick={() =>
                  void changePlayback("playback_next").catch((err) =>
                    setError(errorText(err)),
                  )
                }
              >
                <Icon name="next" />
              </button>
              <button
                type="button"
                className={`icon-button mobile-sheet-aux ${
                  playback.state?.repeat && playback.state.repeat !== "off"
                    ? "is-repeat-on"
                    : ""
                }`}
                aria-label={tr("Ulang")}
                title={tr("Ulang")}
                disabled={playback.loading}
                onClick={async () => {
                  const modes: RepeatMode[] = ["off", "once", "song", "queue"];
                  const cur = playback.state?.repeat ?? "off";
                  const nextMode = modes[(modes.indexOf(cur) + 1) % modes.length];
                  try {
                    await invoke("set_playback_options", {
                      repeat: nextMode,
                      autoplay: playback.state?.autoplay ?? true,
                    });
                  } catch (err) {
                    setError(errorText(err));
                  }
                }}
              >
                <svg width="17" height="17" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.9" aria-hidden="true">
                  <path d="M4 10V8a3 3 0 0 1 3-3h13m-4-3 4 3-4 3M20 14v2a3 3 0 0 1-3 3H4m4-3-4 3 4 3" />
                </svg>
              </button>
            </div>
          </div>
        </div>
        <aside className="player-sidebar">
          <div className="player-tabs" role="group" aria-label={tr("Tampilan pemutar")}>
            <button aria-pressed={tab === "queue"} onClick={() => setTab("queue")}><Icon name="queue" />{tr("Antrean")}</button>
            <button aria-pressed={tab === "lyrics"} onClick={() => setTab("lyrics")}><svg viewBox="0 0 24 24" aria-hidden="true"><path d="M12 15a3 3 0 0 0 3-3V5a3 3 0 0 0-6 0v7a3 3 0 0 0 3 3Zm-6-4v1a6 6 0 0 0 12 0v-1M12 18v4m-4 0h8" /></svg>{tr("Lirik")}</button>
          </div>
          {tab === "lyrics" ? <Lyrics key={track.id} /> : <Queue />}
        </aside>
      </div>
    </section>
  );
}
