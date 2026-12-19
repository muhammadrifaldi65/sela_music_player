<script lang="ts">
  import { onMount, untrack } from "svelte";
  import { invoke } from "@tauri-apps/api/core";
  import { t, errorText } from "./i18n.svelte";
  import { playback, platform } from "./playback.svelte";
  import { loadDiscordConfig } from "./discordConfig";

  let { controlsOnly = false }: { controlsOnly?: boolean } = $props();

  let enabled = $state(localStorage.getItem("discord-enabled") !== "false");
  let status = $state("Menunggu pemutaran");
  let desktop = $state(false);
  let lastCachedStatus = "";

  onMount(() => {
    localStorage.removeItem("discord-application-id");
    void platform
      .then((value) => {
        desktop = value === "windows";
      })
      .catch((e) => {
        status = errorText(e);
      });

    const onChanged = () => {
      const nextEnabled = localStorage.getItem("discord-enabled") !== "false";
      if (enabled !== nextEnabled) enabled = nextEnabled;
      if (controlsOnly) {
        const nextStatus =
          localStorage.getItem("discord-status-cache") ?? "Menunggu pemutaran";
        if (status !== nextStatus) status = nextStatus;
      }
    };
    window.addEventListener("discord-changed", onChanged);
    onChanged();
    return () => window.removeEventListener("discord-changed", onChanged);
  });

  $effect(() => {
    const currentStatus = status;
    if (!controlsOnly && currentStatus !== lastCachedStatus) {
      lastCachedStatus = currentStatus;
      try {
        localStorage.setItem("discord-status-cache", currentStatus);
      } catch {
        // ignore
      }
      window.dispatchEvent(new Event("discord-changed"));
    }
  });

  $effect(() => {
    const isDesktop = desktop;
    const isControlsOnly = controlsOnly;
    const isEnabled = enabled;
    if (!isDesktop || isControlsOnly) return;
    let alive = true;
    let busy = false;
    let connected = false;
    let nextAttempt = 0;
    let debounceTimer: ReturnType<typeof setTimeout> | null = null;

    status = isEnabled ? "Menunggu pemutaran" : "Nonaktif";
    if (!isEnabled) {
      void invoke("discord_clear").catch((e) => {
        if (alive) status = errorText(e);
      });
      return () => {
        alive = false;
      };
    }

    const update = async () => {
      const loading = untrack(() => playback.loading);
      const track = untrack(() => playback.current?.track ?? playback.state?.track ?? null);
      if (busy || loading) return;
      busy = true;
      try {
        const state = await invoke<{
          position: number | null;
          duration: number | null;
          paused: boolean;
          ended: boolean;
        }>("playback_state");
        if (!alive) return;
        const cfg = loadDiscordConfig();
        const isValidYt =
          track &&
          track.id.length === 11 &&
          /^[A-Za-z0-9_-]{11}$/.test(track.id);
        const hasTrack = Boolean(track && track.title?.trim());
        if (
          !hasTrack ||
          state.position === null ||
          !state.duration ||
          state.ended ||
          (state.paused && !cfg.showPaused)
        ) {
          if (connected) await invoke("discord_clear").catch(() => {});
          connected = false;
          nextAttempt = 0;
          status =
            hasTrack && state.paused && !cfg.showPaused
              ? "Dijeda · disembunyikan"
              : "Menunggu pemutaran";
          return;
        }
        if (!connected) {
          if (Date.now() < nextAttempt) return;
          nextAttempt = Date.now() + 30000;
          await invoke("discord_connect");
          connected = true;
        }
        if (!alive) {
          await invoke("discord_clear").catch(() => {});
          return;
        }
        await invoke("discord_update", {
          title: track!.title,
          artist: track!.channel ?? t("Artis tidak diketahui"),
          videoId: isValidYt ? track!.id : "",
          position: state.position,
          duration: state.duration,
          paused: state.paused,
          config: cfg,
        });
        if (alive) {
          status = state.paused ? "Terhubung · dijeda" : "Terhubung · Listening";
        } else {
          await invoke("discord_clear").catch(() => {});
        }
      } catch (e) {
        if (alive) status = errorText(e);
        connected = false;
        await invoke("discord_clear").catch(() => {});
      } finally {
        busy = false;
      }
    };

    const scheduleUpdate = () => {
      if (debounceTimer !== null) clearTimeout(debounceTimer);
      debounceTimer = setTimeout(() => {
        debounceTimer = null;
        if (alive) void update();
      }, 450);
    };

    scheduleUpdate();
    window.addEventListener("playback-changed", scheduleUpdate);
    window.addEventListener("discord-config-changed", scheduleUpdate);
    window.addEventListener("together-changed", scheduleUpdate);
    const timer = setInterval(() => void update(), 5000);
    return () => {
      alive = false;
      if (debounceTimer !== null) clearTimeout(debounceTimer);
      window.removeEventListener("playback-changed", scheduleUpdate);
      window.removeEventListener("discord-config-changed", scheduleUpdate);
      window.removeEventListener("together-changed", scheduleUpdate);
      clearInterval(timer);
      void invoke("discord_clear").catch(() => {});
    };
  });
</script>

{#if desktop}
  <div class="discord-control">
    <span class="discord-status" role="status">
      {t(status)}
    </span>
    <button
      class="discord-toggle"
      aria-label="Discord Rich Presence"
      aria-pressed={enabled}
      title={`${enabled ? t("Nonaktifkan") : t("Aktifkan")} Discord Rich Presence — ${t(status)}`}
      onclick={() => {
        const next = !enabled;
        enabled = next;
        localStorage.setItem("discord-enabled", String(next));
        window.dispatchEvent(new Event("discord-changed"));
      }}
    >
      <svg viewBox="0 0 24 24" aria-hidden="true">
        <path
          fill="currentColor"
          d="M19.7 5.1a18 18 0 0 0-4.4-1.4l-.6 1.2a16 16 0 0 0-5.4 0l-.6-1.2a18 18 0 0 0-4.4 1.4C1.5 9.3.8 13.4 1.2 17.5a18 18 0 0 0 5.4 2.8l1.1-1.8-1.7-.8.4-.3a13 13 0 0 0 11.2 0l.4.3-1.7.8 1.1 1.8a18 18 0 0 0 5.4-2.8c.5-4.8-.8-8.8-3.1-12.4ZM8.5 15.1c-1 0-1.8-.9-1.8-2s.8-2 1.8-2 1.8.9 1.8 2-.8 2-1.8 2Zm7 0c-1 0-1.8-.9-1.8-2s.8-2 1.8-2 1.8.9 1.8 2-.8 2-1.8 2Z"
        />
      </svg>
      <span>{t(enabled ? "Aktif" : "Nonaktif")}</span>
    </button>
  </div>
{/if}
