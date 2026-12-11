<script lang="ts">
  import { t } from "./i18n.svelte";
  import {
    cancelSleepTimer,
    formatSleepCountdown,
    sleepTimer,
    startSleepTimerEndOfTrack,
    startSleepTimerMinutes,
  } from "./sleepTimer.svelte";

  let { open, onClose }: { open: boolean; onClose: () => void } = $props();

  const PRESETS = [15, 30, 45, 60];
  let dialogEl = $state<HTMLDialogElement | null>(null);
  let customMins = $state("25");

  $effect(() => {
    if (!dialogEl) return;
    if (open && !dialogEl.open) dialogEl.showModal();
    if (!open && dialogEl.open) dialogEl.close();
  });
</script>

<dialog
  bind:this={dialogEl}
  class="sleep-timer-dialog"
  aria-labelledby="sleep-timer-title"
  onclose={onClose}
  oncancel={(e) => {
    e.preventDefault();
    onClose();
  }}
>
  <div class="sleep-timer-head">
    <div>
      <h2 id="sleep-timer-title">{t("Timer Tidur")}</h2>
      <p class="sleep-timer-sub">
        {t("Musik akan mengecil perlahan lalu berhenti otomatis.")}
      </p>
    </div>
    <button
      type="button"
      class="icon-button"
      aria-label={t("Tutup")}
      onclick={onClose}
    >
      ✕
    </button>
  </div>

  {#if sleepTimer.mode !== "off"}
    <div class="sleep-timer-active" role="status">
      <div class="sleep-timer-active-copy">
        <strong>
          {sleepTimer.mode === "end-of-track"
            ? t("Berhenti setelah lagu ini selesai")
            : sleepTimer.fading
              ? t("Mengecilkan volume…")
              : t("Berhenti dalam {time}", {
                  time: formatSleepCountdown(sleepTimer.remainingSeconds),
                })}
        </strong>
        <span>
          {sleepTimer.mode === "countdown"
            ? t("Volume otomatis dipulihkan saat diputar lagi")
            : t("Pemutaran akan dijeda di akhir lagu saat ini")}
        </span>
      </div>
      <button
        type="button"
        class="sleep-cancel-btn"
        onclick={() => cancelSleepTimer()}
      >
        {t("Batalkan timer")}
      </button>
    </div>
  {/if}

  <div class="sleep-preset-grid">
    {#each PRESETS as mins (mins)}
      <button
        type="button"
        class="sleep-preset-btn"
        onclick={() => {
          startSleepTimerMinutes(mins);
          onClose();
        }}
      >
        <strong>{mins}</strong>
        <span>{t("menit")}</span>
      </button>
    {/each}
  </div>

  <button
    type="button"
    class={`sleep-eot-btn ${sleepTimer.mode === "end-of-track" ? "is-active" : ""}`}
    onclick={() => {
      startSleepTimerEndOfTrack();
      onClose();
    }}
  >
    <svg viewBox="0 0 24 24" aria-hidden="true">
      <path d="M5 18V6l10 6-10 6Z" />
      <path d="M19 6v12" />
    </svg>
    <span>{t("Berhenti setelah lagu ini selesai")}</span>
  </button>

  <form
    class="sleep-custom-row"
    onsubmit={(e) => {
      e.preventDefault();
      const n = Number(customMins);
      if (Number.isFinite(n) && n >= 1 && n <= 180) {
        startSleepTimerMinutes(n);
        onClose();
      }
    }}
  >
    <label for="sleep-custom-input">{t("Durasi khusus (menit)")}</label>
    <div class="sleep-custom-controls">
      <input
        id="sleep-custom-input"
        type="number"
        min={1}
        max={180}
        bind:value={customMins}
      />
      <button type="submit" class="primary-button">
        {t("Mulai timer")}
      </button>
    </div>
  </form>
</dialog>
