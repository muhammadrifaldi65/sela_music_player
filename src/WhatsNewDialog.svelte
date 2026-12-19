<script lang="ts">
  import { t } from "./i18n.svelte";
  import SelaIcon from "./SelaIcon.svelte";
  import { markWhatsNewSeen, WHATS_NEW_VERSION } from "./whatsNew";

  let { open, onClose }: { open: boolean; onClose: () => void } = $props();

  const HIGHLIGHTS: { title: string; desc: string }[] = [
    {
      title: "Streaming Multi-Source Lossless (FLAC / ALAC / JioSaavn 320k) & WASAPI Exclusive",
      desc: "Upgrade otomatis dari algoritma YouTube Music ke Lossless FLAC Addon atau JioSaavn 320 kbps secara instan di balik layar, lengkap dengan Stream Switcher dan WASAPI Exclusive Bit-Perfect untuk DAC.",
    },
    {
      title: "Tema Apple Liquid Glass & Animated Album Canvas",
      desc: "Tema kaca cair bening berkilau dengan kilau specular ala Apple Music di Desktop & Android, ditambah sampul album bergerak (Animated Album Canvas) di layar Sedang Diputar.",
    },
    {
      title: "Dengar Bareng (Listen Together + Discord Party) & Remote HP Wi-Fi",
      desc: "Sinkronkan musik real-time antar Desktop & Android lengkap dengan status Discord Party, obrolan & reaksi ikon vektor, serta kontrol pemutar PC langsung dari browser HP via QR Code & PIN.",
    },
    {
      title: "AutoMix Transisi Pintar & Rombak Total Android Native (Jetpack Compose)",
      desc: "Kurva transisi equal-power S-curve seperti DJ, Now Playing Android Full-Bleed estetik dengan blur kabut halus, animasi lirik kinetik halus, serta bar navigasi kaca yang bisa digeser mulus.",
    },
  ];

  let dialogEl = $state<HTMLDialogElement | null>(null);

  $effect(() => {
    if (!dialogEl) return;
    if (open && !dialogEl.open) dialogEl.showModal();
    if (!open && dialogEl.open) dialogEl.close();
  });

  function dismiss() {
    markWhatsNewSeen();
    onClose();
  }
</script>

<dialog
  bind:this={dialogEl}
  class="whats-new-dialog"
  aria-labelledby="whats-new-title"
  onclose={dismiss}
  oncancel={(e) => {
    e.preventDefault();
    dismiss();
  }}
>
  <div class="whats-new-head">
    <div class="whats-new-brand">
      <SelaIcon size={34} />
      <div>
        <span class="special-hero-eyebrow">
          {t("Pembaruan Besar · v{version}", { version: WHATS_NEW_VERSION })}
        </span>
        <h2 id="whats-new-title">{t("Yang Baru di Sela")}</h2>
      </div>
    </div>
    <button
      type="button"
      class="icon-button"
      aria-label={t("Tutup")}
      onclick={dismiss}
    >
      ✕
    </button>
  </div>

  <ul class="whats-new-list">
    {#each HIGHLIGHTS as item (item.title)}
      <li class="whats-new-item">
        <strong>{t(item.title)}</strong>
        <p>{t(item.desc)}</p>
      </li>
    {/each}
  </ul>

  <div class="whats-new-foot">
    <button type="button" class="primary-button" onclick={dismiss}>
      {t("Mulai mendengarkan")}
    </button>
  </div>
</dialog>
