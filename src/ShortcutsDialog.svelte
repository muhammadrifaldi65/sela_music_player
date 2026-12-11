<script lang="ts">
  import { t } from "./i18n.svelte";

  let { open, onClose }: { open: boolean; onClose: () => void } = $props();

  const SHORTCUTS: { keys: string[]; label: string }[] = [
    { keys: ["Space"], label: "Putar / jeda" },
    { keys: ["←", "→"], label: "Mundur / maju 5 detik" },
    { keys: ["Shift", "← / →"], label: "Lagu sebelumnya / berikutnya" },
    { keys: ["↑", "↓"], label: "Naikkan / turunkan volume" },
    { keys: ["M"], label: "Bisukan / aktifkan suara" },
    { keys: ["L"], label: "Sukai / hapus suka lagu aktif" },
    { keys: ["Q"], label: "Buka / tutup antrean" },
    { keys: ["F"], label: "Buka / tutup Sedang Diputar & Lirik" },
    { keys: ["Ctrl", "K"], label: "Cari musik" },
    { keys: ["?"], label: "Tampilkan panduan pintasan" },
  ];

  let dialogEl = $state<HTMLDialogElement | null>(null);

  $effect(() => {
    if (!dialogEl) return;
    if (open && !dialogEl.open) dialogEl.showModal();
    if (!open && dialogEl.open) dialogEl.close();
  });
</script>

<dialog
  bind:this={dialogEl}
  class="shortcuts-dialog"
  aria-labelledby="shortcuts-title"
  onclose={onClose}
  oncancel={(e) => {
    e.preventDefault();
    onClose();
  }}
>
  <div class="sleep-timer-head">
    <div>
      <h2 id="shortcuts-title">{t("Pintasan Keyboard")}</h2>
      <p class="sleep-timer-sub">
        {t("Kontrol cepat tanpa meninggalkan halaman yang sedang dibuka.")}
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

  <ul class="shortcuts-list">
    {#each SHORTCUTS as item (item.label)}
      <li class="shortcut-row">
        <span>{t(item.label)}</span>
        <span class="shortcut-keys">
          {#each item.keys as k (k)}
            <kbd>{k}</kbd>
          {/each}
        </span>
      </li>
    {/each}
  </ul>
</dialog>
