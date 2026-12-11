<script lang="ts">
  import { t } from "./i18n.svelte";
  import SelaIcon from "./SelaIcon.svelte";
  import { markWhatsNewSeen, WHATS_NEW_VERSION } from "./whatsNew";

  let { open, onClose }: { open: boolean; onClose: () => void } = $props();

  const HIGHLIGHTS: { title: string; desc: string }[] = [
    {
      title: "Engine Baru Svelte 5 + Login Akun YouTube Music (Desktop & Android)",
      desc: "Antarmuka jauh lebih ringan dan mulus dengan login akun YouTube Music asli, sinkronisasi otomatis Lagu Disukai & Playlist, sapaan waktu personal, dan algoritma rekomendasi penuh.",
    },
    {
      title: "Now Playing Borderless, Layar Penuh Lirik & Lirik Per-Kata",
      desc: "Lirik menyatu mulus ke latar belakang, mode Layar Penuh Lirik dengan efek highlight berjalan 60fps, sumber lirik Netease & LyricsPlus per-kata, serta tab khusus Pemutar / Lirik / Antrean di Android.",
    },
    {
      title: "MiniPlayer Dua Mode & Kustomisasi Discord Rich Presence",
      desc: "MiniPlayer Full dengan lirik live & mode Compact ringkas, plus pengaturan tampilan kartu Discord Rich Presence lengkap dengan pratinjau langsung.",
    },
    {
      title: "Pemutaran Latar Belakang Android Gapless & Auto-Update GitHub",
      desc: "Transisi antar lagu di Android saat layar terkunci kini gapless lewat ExoPlayer playlist queueing, ditambah perbaikan deteksi otomatis rilis GitHub.",
    },
    {
      title: "Fitur Windows Native, Preset Reverb & Blokir Lagu/Artis",
      desc: "Kontrol tombol Taskbar Windows, cegah tidur saat memutar, jeda otomatis saat aplikasi lain berbunyi, saran pencarian cepat, Reverb & preset Slowed+Reverb/Nightcore.",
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
