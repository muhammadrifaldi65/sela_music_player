<script lang="ts">
  import { untrack } from "svelte";
  import { invoke } from "@tauri-apps/api/core";
  import { getCurrentWindow } from "@tauri-apps/api/window";
  import { changePlayback, playback, playTrack } from "./playback.svelte";
  import Icon from "./Icon.svelte";
  import SelaIcon from "./SelaIcon.svelte";
  import {
    clearAbLoop,
    formatLoopTime,
    setLoopA,
    setLoopB,
    abLoop,
  } from "./abLoop.svelte";
  import { errorText, t } from "./i18n.svelte";
  import type { AudioEffects } from "./audioFxTypes";

  let {
    open,
    onClose,
  }: {
    open: boolean;
    onClose: () => void;
  } = $props();

  function clock(seconds: number | null | undefined) {
    if (seconds == null || !Number.isFinite(seconds)) return "0:00";
    return `${Math.floor(seconds / 60)}:${Math.floor(seconds % 60)
      .toString()
      .padStart(2, "0")}`;
  }

  let fullscreen = $state(false);
  let wasMaximizedBeforeFs = false;
  let switchingVideo = $state(false);
  let fx = $state<AudioEffects | null>(null);
  let error = $state("");
  let stageEl = $state<HTMLDivElement | null>(null);
  let writes = Promise.resolve();

  const track = $derived(
    playback.selected ?? playback.current?.track ?? playback.state?.track ?? null,
  );
  const st = $derived(playback.state);
  const position = $derived(st?.position ?? 0);
  const duration = $derived(st?.duration ?? 0);
  const isLocal = $derived(
    Boolean(
      track && (track.id.startsWith("local:") || track.id.startsWith("content:")),
    ),
  );
  const artwork = $derived(
    track && !isLocal
      ? `https://i.ytimg.com/vi/${track.id}/hqdefault.jpg`
      : "",
  );
  const seekPercent = $derived(
    duration > 0 ? Math.min(100, Math.max(0, (position / duration) * 100)) : 0,
  );
  const trackId = $derived(track?.id ?? null);
  const pitch = $derived(fx?.pitchSemitones ?? 0);

  $effect(() => {
    const id = trackId;
    if (!open || !id) return;
    let alive = true;
    const ensureVideo = async () => {
      if (untrack(() => playback.mode) === "video") return;
      let tries = 0;
      while (untrack(() => playback.loading) && tries < 25 && alive) {
        await new Promise((r) => setTimeout(r, 200));
        tries += 1;
      }
      if (!alive || untrack(() => playback.mode) === "video") return;
      switchingVideo = true;
      error = "";
      try {
        await changePlayback("set_video_mode", "video");
      } catch (e) {
        if (alive) error = errorText(e);
      } finally {
        if (alive) switchingVideo = false;
      }
    };
    void ensureVideo();
    return () => {
      alive = false;
    };
  });

  $effect(() => {
    if (!open) return;
    void invoke<AudioEffects>("get_audio_effects")
      .then((val) => (fx = val))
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
    return () => window.removeEventListener("keydown", onKey);
  });

  $effect(() => {
    const _fs = fullscreen;
    if (!open || !trackId || !stageEl) return;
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

    const flush = async () => {
      if (busy) return;
      busy = true;
      try {
        while (pending) {
          const next = pending;
          pending = null;
          if (sameBounds(lastSent, next)) continue;
          lastSent = next;
          writes = writes.then(async () => {
            if (!alive) return;
            try {
              await invoke("set_video_bounds", next);
            } catch (e) {
              if (alive) error = errorText(e);
            }
          });
          await writes;
        }
      } finally {
        busy = false;
      }
    };

    const measure = () => {
      frame = 0;
      const rect = stageEl?.getBoundingClientRect();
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
    ro.observe(stageEl);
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
      writes = writes.then(async () => {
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
  });

  async function toggleFullscreen() {
    try {
      const win = getCurrentWindow();
      const cur = await win.isFullscreen();
      if (!cur) {
        wasMaximizedBeforeFs = await win.isMaximized().catch(() => false);
        if (wasMaximizedBeforeFs) await win.unmaximize().catch(() => {});
        await win.setFullscreen(true);
      } else {
        await win.setFullscreen(false);
        if (wasMaximizedBeforeFs) {
          wasMaximizedBeforeFs = false;
          await win.maximize().catch(() => {});
        }
      }
      fullscreen = !cur;
    } catch {
      // ignore
    }
  }

  async function closeKaraoke() {
    try {
      const win = getCurrentWindow();
      if (await win.isFullscreen()) {
        await win.setFullscreen(false);
        if (wasMaximizedBeforeFs) {
          wasMaximizedBeforeFs = false;
          await win.maximize().catch(() => {});
        }
      }
    } catch {
      // ignore
    }
    fullscreen = false;
    onClose();
  }

  async function updateAudioFx(patch: Partial<AudioEffects>) {
    try {
      error = "";
      const base = fx ?? (await invoke<AudioEffects>("get_audio_effects"));
      const next: AudioEffects = { ...base, ...patch };
      fx = await invoke<AudioEffects>("set_audio_effects", { effects: next });
    } catch (e) {
      error = errorText(e);
    }
  }
</script>

{#if open && track}
  <section
    class="karaoke-stage karaoke-video-theater"
    aria-label={t("Layar Video Karaoke")}
  >
    <header class="karaoke-top">
      <div class="karaoke-track-pill">
        {#if artwork}
          <img src={artwork} alt="" />
        {:else}
          <span class="karaoke-art-fallback">
            <SelaIcon size={24} />
          </span>
        {/if}
        <div>
          <strong>{track.title}</strong>
          <span>{track.channel ?? "Sela Video"}</span>
        </div>
      </div>

      <div class="karaoke-tools">
        <button
          type="button"
          class={`karaoke-chip ${fx?.vocalRemover ? "is-active" : ""}`}
          aria-pressed={Boolean(fx?.vocalRemover)}
          onclick={() =>
            void updateAudioFx({ vocalRemover: !fx?.vocalRemover })}
        >
          {t("Kurangi Vokal")}
        </button>

        <div
          class="karaoke-pitch-group"
          role="group"
          aria-label={t("Transpose nada")}
        >
          <button
            type="button"
            disabled={pitch <= -6}
            onclick={() =>
              void updateAudioFx({ pitchSemitones: Math.max(-6, pitch - 1) })}
            aria-label={t("Turunkan nada")}
          >
            −
          </button>
          <button
            type="button"
            class="karaoke-pitch-val"
            title={t("Reset nada ke 0")}
            onclick={() => void updateAudioFx({ pitchSemitones: 0 })}
          >
            {t("Nada")} {pitch > 0 ? `+${pitch}` : pitch}
          </button>
          <button
            type="button"
            disabled={pitch >= 6}
            onclick={() =>
              void updateAudioFx({ pitchSemitones: Math.min(6, pitch + 1) })}
            aria-label={t("Naikkan nada")}
          >
            +
          </button>
        </div>

        <div class="karaoke-ab-group" role="group" aria-label="A-B Loop">
          <button
            type="button"
            class={abLoop.pointA !== null ? "is-active" : undefined}
            onclick={setLoopA}
          >
            A {abLoop.pointA !== null ? formatLoopTime(abLoop.pointA) : ""}
          </button>
          <button
            type="button"
            class={abLoop.pointB !== null ? "is-active" : undefined}
            onclick={setLoopB}
          >
            B {abLoop.pointB !== null ? formatLoopTime(abLoop.pointB) : ""}
          </button>
          {#if abLoop.pointA !== null || abLoop.pointB !== null}
            <button
              type="button"
              aria-label={t("Hapus A-B Loop")}
              onclick={clearAbLoop}
            >
              ✕
            </button>
          {/if}
        </div>

        <button
          type="button"
          class={`karaoke-chip ${fullscreen ? "is-active" : ""}`}
          onclick={() => void toggleFullscreen()}
        >
          {fullscreen ? t("Keluar Layar Penuh") : t("Layar Penuh (F11)")}
        </button>

        <button
          type="button"
          class="karaoke-close-btn"
          aria-label={t("Tutup Karaoke")}
          onclick={() => void closeKaraoke()}
        >
          ✕
        </button>
      </div>
    </header>

    <div
      bind:this={stageEl}
      class="karaoke-video-canvas"
      aria-label={t("Video lagu")}
    >
      {#if switchingVideo || playback.loading || playback.mode !== "video"}
        <div class="karaoke-video-placeholder">
          {#if artwork}
            <img src={artwork} alt="" />
          {/if}
          <p role="status">
            {error ? error : t("Menyiapkan video layar besar…")}
          </p>
        </div>
      {/if}
    </div>

    <footer class="karaoke-bottom">
      <div class="karaoke-scrubber">
        <span>{clock(position)}</span>
        <input
          aria-label={t("Posisi lagu")}
          type="range"
          min="0"
          max={duration}
          step="1"
          value={position}
          style={`--range-progress: ${seekPercent}%`}
          disabled={!duration || playback.loading}
          oninput={(e) =>
            void invoke("seek", { seconds: Number(e.currentTarget.value) }).catch(
              () => {},
            )}
        />
        <span>{clock(duration)}</span>
      </div>
      <div class="karaoke-transport">
        <button
          type="button"
          class="icon-button"
          aria-label={t("Lagu sebelumnya")}
          onclick={() => void changePlayback("playback_previous").catch(() => {})}
        >
          <Icon name="previous" />
        </button>
        <button
          type="button"
          class="karaoke-play-btn"
          aria-label={st?.paused ? t("Putar") : t("Jeda")}
          onclick={async () => {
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
          class="icon-button"
          aria-label={t("Lagu berikutnya")}
          onclick={() => void changePlayback("playback_next").catch(() => {})}
        >
          <Icon name="next" />
        </button>
      </div>
    </footer>
  </section>
{/if}
