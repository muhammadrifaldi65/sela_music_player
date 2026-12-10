import {
  useEffect,
  useLayoutEffect,
  useRef,
  useState,
  type CSSProperties,
} from "react";
import { invoke } from "@tauri-apps/api/core";
import { getCurrentWindow } from "@tauri-apps/api/window";
import { changePlayback, playback, playTrack } from "./playback";
import { Icon } from "./Icon";
import { SelaIcon } from "./SelaIcon";
import {
  clearAbLoop,
  formatLoopTime,
  setLoopA,
  setLoopB,
  useAbLoop,
} from "./abLoop";
import { errorText, useTranslation } from "./i18n";
import type { AudioEffects } from "./EqualizerDialog";

function clock(seconds: number | null | undefined) {
  if (seconds == null || !Number.isFinite(seconds)) return "0:00";
  return `${Math.floor(seconds / 60)}:${Math.floor(seconds % 60)
    .toString()
    .padStart(2, "0")}`;
}

export function KaraokeView({
  open,
  onClose,
}: {
  open: boolean;
  onClose: () => void;
}) {
  const { t } = useTranslation();
  const abLoop = useAbLoop();
  const [, render] = useState(0);
  const [fullscreen, setFullscreen] = useState(false);
  const [switchingVideo, setSwitchingVideo] = useState(false);
  const [fx, setFx] = useState<AudioEffects | null>(null);
  const [error, setError] = useState("");
  const stageRef = useRef<HTMLDivElement>(null);
  const writesRef = useRef(Promise.resolve());

  const track =
    playback.selected ?? playback.current?.track ?? playback.state?.track ?? null;
  const st = playback.state;
  const position = st?.position ?? 0;
  const duration = st?.duration ?? 0;

  // Automatically switch to Video mode when opening the big Karaoke Video screen
  useEffect(() => {
    if (!open || !track) return;
    let alive = true;
    const ensureVideo = async () => {
      if (playback.mode === "video") return;
      // Wait briefly if playback is currently loading
      let tries = 0;
      while (playback.loading && tries < 25 && alive) {
        await new Promise((r) => setTimeout(r, 200));
        tries += 1;
      }
      if (!alive || (playback.mode as string) === "video") return;
      setSwitchingVideo(true);
      setError("");
      try {
        await changePlayback("set_video_mode", "video");
      } catch (e) {
        if (alive) setError(errorText(e));
      } finally {
        if (alive) setSwitchingVideo(false);
      }
    };
    void ensureVideo();
    return () => {
      alive = false;
    };
  }, [open, track?.id]);

  // Listen to playback updates, audio_fx state, and Esc/F11 hotkeys
  useEffect(() => {
    if (!open) return;
    const onState = () => render((v) => v + 1);
    window.addEventListener("playback-state", onState);
    window.addEventListener("playback-changed", onState);
    void invoke<AudioEffects>("get_audio_effects")
      .then(setFx)
      .catch(() => {});
    const onKey = (e: KeyboardEvent) => {
      if (e.key === "Escape") {
        e.preventDefault();
        void closeKaraoke();
      } else if (e.key === "F11") {
        e.preventDefault();
        void toggleFullscreen();
      }
    };
    window.addEventListener("keydown", onKey);
    return () => {
      window.removeEventListener("playback-state", onState);
      window.removeEventListener("playback-changed", onState);
      window.removeEventListener("keydown", onKey);
    };
  }, [open]);

  // Bind the native libmpv video HWND directly to the giant middle video stage
  useLayoutEffect(() => {
    if (!open || !track || !stageRef.current) return;
    let alive = true;
    let frame = 0;
    let busy = false;
    type Bounds = {
      x: number;
      y: number;
      width: number;
      height: number;
      visible: boolean;
    };
    let pending: Bounds | null = null;

    const flush = async () => {
      if (busy) return;
      busy = true;
      try {
        while (pending) {
          const next = pending;
          pending = null;
          writesRef.current = writesRef.current.then(async () => {
            if (!alive) return;
            try {
              await invoke("set_video_bounds", next);
            } catch (e) {
              if (alive) setError(errorText(e));
            }
          });
          await writesRef.current;
        }
      } finally {
        busy = false;
      }
    };

    const measure = () => {
      frame = 0;
      const rect = stageRef.current?.getBoundingClientRect();
      if (!rect) return;
      const obscured = !!document.querySelector(
        "dialog[open],.queue-container.open",
      );
      pending = {
        x: rect.x,
        y: rect.y,
        width: rect.width,
        height: rect.height,
        visible:
          playback.mode === "video" &&
          !document.hidden &&
          rect.width > 10 &&
          rect.height > 10 &&
          !obscured,
      };
      void flush();
    };

    const schedule = () => {
      if (!frame) frame = requestAnimationFrame(measure);
    };

    const ro = new ResizeObserver(schedule);
    ro.observe(stageRef.current);
    const mo = new MutationObserver(schedule);
    mo.observe(document.body, {
      subtree: true,
      attributes: true,
      attributeFilter: ["class", "open"],
      childList: true,
    });
    window.addEventListener("playback-changed", schedule);
    window.addEventListener("playback-state", schedule);
    window.addEventListener("resize", schedule);
    document.addEventListener("visibilitychange", schedule);
    schedule();

    return () => {
      alive = false;
      cancelAnimationFrame(frame);
      ro.disconnect();
      mo.disconnect();
      window.removeEventListener("playback-changed", schedule);
      window.removeEventListener("playback-state", schedule);
      window.removeEventListener("resize", schedule);
      document.removeEventListener("visibilitychange", schedule);
      pending = null;
      writesRef.current = writesRef.current.then(async () => {
        try {
          await invoke("set_video_bounds", {
            x: 0,
            y: 0,
            width: 0,
            height: 0,
            visible: false,
          });
        } catch {
          // ignore
        }
      });
    };
  }, [open, Boolean(track), fullscreen]);

  async function toggleFullscreen() {
    try {
      const win = getCurrentWindow();
      const cur = await win.isFullscreen();
      await win.setFullscreen(!cur);
      setFullscreen(!cur);
    } catch {
      // ignore if unsupported
    }
  }

  async function closeKaraoke() {
    try {
      const win = getCurrentWindow();
      if (await win.isFullscreen()) {
        await win.setFullscreen(false);
      }
    } catch {
      // ignore
    }
    setFullscreen(false);
    onClose();
  }

  async function updateAudioFx(patch: Partial<AudioEffects>) {
    try {
      setError("");
      const base = fx ?? (await invoke<AudioEffects>("get_audio_effects"));
      const next: AudioEffects = { ...base, ...patch };
      const saved = await invoke<AudioEffects>("set_audio_effects", {
        effects: next,
      });
      setFx(saved);
    } catch (e) {
      setError(errorText(e));
    }
  }

  if (!open || !track) return null;

  const isLocal =
    track.id.startsWith("local:") || track.id.startsWith("content:");
  const artwork = isLocal
    ? ""
    : `https://i.ytimg.com/vi/${track.id}/hqdefault.jpg`;
  const seekPercent =
    duration > 0 ? Math.min(100, Math.max(0, (position / duration) * 100)) : 0;
  const pitch = fx?.pitchSemitones ?? 0;

  return (
    <section
      className="karaoke-stage karaoke-video-theater"
      aria-label={t("Layar Video Karaoke")}
      role="region"
    >
      <header className="karaoke-top">
        <div className="karaoke-track-pill">
          {artwork ? (
            <img src={artwork} alt="" />
          ) : (
            <span className="karaoke-art-fallback">
              <SelaIcon size={24} />
            </span>
          )}
          <div>
            <strong>{track.title}</strong>
            <span>{track.channel ?? "Sela Video"}</span>
          </div>
        </div>

        <div className="karaoke-tools">
          <button
            type="button"
            className={`karaoke-chip ${fx?.vocalRemover ? "is-active" : ""}`}
            aria-pressed={Boolean(fx?.vocalRemover)}
            onClick={() =>
              void updateAudioFx({ vocalRemover: !fx?.vocalRemover })
            }
          >
            {t("Kurangi Vokal")}
          </button>

          <div
            className="karaoke-pitch-group"
            role="group"
            aria-label={t("Transpose nada")}
          >
            <button
              type="button"
              disabled={pitch <= -6}
              onClick={() =>
                void updateAudioFx({ pitchSemitones: Math.max(-6, pitch - 1) })
              }
              aria-label={t("Turunkan nada")}
            >
              −
            </button>
            <button
              type="button"
              className="karaoke-pitch-val"
              title={t("Reset nada ke 0")}
              onClick={() => void updateAudioFx({ pitchSemitones: 0 })}
            >
              {t("Nada")} {pitch > 0 ? `+${pitch}` : pitch}
            </button>
            <button
              type="button"
              disabled={pitch >= 6}
              onClick={() =>
                void updateAudioFx({ pitchSemitones: Math.min(6, pitch + 1) })
              }
              aria-label={t("Naikkan nada")}
            >
              +
            </button>
          </div>

          <div className="karaoke-ab-group" role="group" aria-label="A-B Loop">
            <button
              type="button"
              className={abLoop.pointA !== null ? "is-active" : undefined}
              onClick={setLoopA}
            >
              A {abLoop.pointA !== null ? formatLoopTime(abLoop.pointA) : ""}
            </button>
            <button
              type="button"
              className={abLoop.pointB !== null ? "is-active" : undefined}
              onClick={setLoopB}
            >
              B {abLoop.pointB !== null ? formatLoopTime(abLoop.pointB) : ""}
            </button>
            {(abLoop.pointA !== null || abLoop.pointB !== null) && (
              <button
                type="button"
                aria-label={t("Hapus A-B Loop")}
                onClick={clearAbLoop}
              >
                ✕
              </button>
            )}
          </div>

          <button
            type="button"
            className={`karaoke-chip ${fullscreen ? "is-active" : ""}`}
            onClick={() => void toggleFullscreen()}
          >
            {fullscreen ? t("Keluar Layar Penuh") : t("Layar Penuh (F11)")}
          </button>

          <button
            type="button"
            className="karaoke-close-btn"
            aria-label={t("Tutup Karaoke")}
            onClick={() => void closeKaraoke()}
          >
            ✕
          </button>
        </div>
      </header>

      {/* Full-width, full-height native libmpv Video Surface */}
      <div
        ref={stageRef}
        className="karaoke-video-canvas"
        aria-label={t("Video lagu")}
      >
        {(switchingVideo || playback.loading || playback.mode !== "video") && (
          <div className="karaoke-video-placeholder">
            {artwork && <img src={artwork} alt="" />}
            <p role="status">
              {error
                ? error
                : t("Menyiapkan video layar besar…")}
            </p>
          </div>
        )}
      </div>

      <footer className="karaoke-bottom">
        <div className="karaoke-scrubber">
          <span>{clock(position)}</span>
          <input
            aria-label={t("Posisi lagu")}
            type="range"
            min="0"
            max={duration}
            step="1"
            value={position}
            style={{ "--range-progress": `${seekPercent}%` } as CSSProperties}
            disabled={!duration || playback.loading}
            onChange={(e) =>
              void invoke("seek", { seconds: Number(e.target.value) }).catch(
                () => {},
              )
            }
          />
          <span>{clock(duration)}</span>
        </div>
        <div className="karaoke-transport">
          <button
            type="button"
            className="icon-button"
            aria-label={t("Lagu sebelumnya")}
            onClick={() =>
              void changePlayback("playback_previous").catch(() => {})
            }
          >
            <Icon name="previous" />
          </button>
          <button
            type="button"
            className="karaoke-play-btn"
            aria-label={st?.paused ? t("Putar") : t("Jeda")}
            onClick={async () => {
              if ((!st || st.ended) && playback.current) {
                await playTrack(
                  playback.current.track,
                  playback.current.entry_id,
                );
              } else {
                await invoke("set_paused", { paused: !st?.paused });
              }
            }}
          >
            <Icon name={st?.paused ? "play" : "pause"} />
          </button>
          <button
            type="button"
            className="icon-button"
            aria-label={t("Lagu berikutnya")}
            onClick={() => void changePlayback("playback_next").catch(() => {})}
          >
            <Icon name="next" />
          </button>
        </div>
      </footer>
    </section>
  );
}
