<script lang="ts">
  import { invoke } from "@tauri-apps/api/core";
  import { playback } from "./playback.svelte";
  import { t } from "./i18n.svelte";
  import Icon from "./Icon.svelte";
  import SelaIcon from "./SelaIcon.svelte";
  import {
    ensureFeedbackLoaded,
    feedbackStore,
    submitTrackFeedback,
  } from "./genreDiscovery.svelte";
  import { showToast } from "./toast.svelte";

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

  $effect(() => {
    if (!open) return;
    ensureFeedbackLoaded();
    const onKey = (e: KeyboardEvent) => {
      if (e.key === "Escape") {
        e.preventDefault();
        onClose();
      }
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  });

  const track = $derived(
    playback.selected ?? playback.current?.track ?? playback.state?.track ?? null,
  );
  const paused = $derived(playback.state?.paused ?? true);
  const position = $derived(playback.state?.position ?? 0);
  const duration = $derived(playback.state?.duration ?? 0);
  const pct = $derived(
    duration > 0 ? Math.min(100, Math.max(0, (position / duration) * 100)) : 0,
  );
  const isLocal = $derived(
    Boolean(
      track && (track.id.startsWith("local:") || track.id.startsWith("content:")),
    ),
  );
  const liked = $derived(Boolean(track && feedbackStore.map[track.id] === 1));
</script>

{#if open}
  <div
    class="drive-mode"
    role="dialog"
    aria-modal="true"
    aria-label={t("Mode Fokus / Berkendara")}
  >
    <header class="drive-header">
      <span class="drive-badge">
        <SelaIcon size={22} />
        {t("Mode Fokus / Berkendara")}
      </span>
      <button type="button" class="drive-exit-btn" onclick={onClose}>
        ✕ {t("Keluar")}
      </button>
    </header>

    <div class="drive-center">
      {#if track && !isLocal}
        <img
          class="drive-art"
          src={`https://i.ytimg.com/vi/${encodeURIComponent(track.id)}/hqdefault.jpg`}
          alt=""
        />
      {:else}
        <div class="drive-art drive-art-fallback" aria-hidden="true">
          <SelaIcon size={72} />
        </div>
      {/if}

      <div class="drive-meta">
        <h2>{track?.title ?? t("Belum ada lagu diputar")}</h2>
        <p>{track?.channel ?? "Sela"}</p>
      </div>

      <div class="drive-progress">
        <div class="drive-progress-track">
          <div class="drive-progress-fill" style={`width: ${pct}%`}></div>
        </div>
        <div class="drive-progress-times">
          <span>{clock(position)}</span>
          <span>{clock(duration)}</span>
        </div>
      </div>
    </div>

    <div class="drive-controls">
      <button
        type="button"
        class="drive-btn"
        aria-label={t("Lagu sebelumnya")}
        onclick={() => void invoke("playback_previous").catch(() => {})}
      >
        <Icon name="previous" />
      </button>

      <button
        type="button"
        class="drive-btn drive-btn-play"
        aria-label={paused ? t("Putar") : t("Jeda")}
        onclick={() => void invoke("set_paused", { paused: !paused }).catch(() => {})}
      >
        <Icon name={paused ? "play" : "pause"} />
      </button>

      <button
        type="button"
        class="drive-btn"
        aria-label={t("Lagu berikutnya")}
        onclick={() => void invoke("playback_next").catch(() => {})}
      >
        <Icon name="next" />
      </button>
    </div>

    {#if track && !isLocal}
      <div class="drive-footer-actions">
        <button
          type="button"
          class={liked ? "drive-like-btn is-liked" : "drive-like-btn"}
          onclick={() => {
            if (!track) return;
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
    {/if}
  </div>
{/if}
