<script lang="ts">
  import { onMount } from "svelte";
  import { t } from "./i18n.svelte";
  import { playback } from "./playback.svelte";
  import {
    DISCORD_DEFAULTS,
    loadDiscordConfig,
    saveDiscordConfig,
    type DiscordButtonKind,
    type DiscordConfig,
    type DiscordLine1,
    type DiscordLine2,
    type DiscordLine3,
    type DiscordStatusLine,
    type PreviewTrack,
  } from "./discordConfig";
  import DiscordCard from "./DiscordCard.svelte";

  let enabled = $state(localStorage.getItem("discord-enabled") !== "false");
  let status = $state(
    localStorage.getItem("discord-status-cache") ?? "Menunggu pemutaran",
  );
  let cfg = $state<DiscordConfig>(loadDiscordConfig());
  let saveTimer: ReturnType<typeof setTimeout> | null = null;

  onMount(() => {
    const syncExternal = () => {
      enabled = localStorage.getItem("discord-enabled") !== "false";
      status =
        localStorage.getItem("discord-status-cache") ?? "Menunggu pemutaran";
    };
    window.addEventListener("discord-changed", syncExternal);
    syncExternal();
    return () => {
      if (saveTimer) clearTimeout(saveTimer);
      window.removeEventListener("discord-changed", syncExternal);
    };
  });

  function setEnabled(next: boolean) {
    enabled = next;
    try {
      localStorage.setItem("discord-enabled", String(next));
    } catch {
      // ignore
    }
    window.dispatchEvent(new Event("discord-changed"));
  }

  function updateConfig(patch: Partial<DiscordConfig>, immediate = false) {
    cfg = { ...cfg, ...patch };
    if (saveTimer) clearTimeout(saveTimer);
    if (immediate) {
      saveDiscordConfig(cfg);
    } else {
      saveTimer = setTimeout(() => {
        saveTimer = null;
        saveDiscordConfig(cfg);
      }, 220);
    }
  }

  function resetDefaults() {
    updateConfig({ ...DISCORD_DEFAULTS }, true);
  }

  const isDefault = $derived(
    JSON.stringify(cfg) === JSON.stringify(DISCORD_DEFAULTS),
  );

  const SAMPLE_TRACK: PreviewTrack = {
    videoId: "dQw4w9WgXcQ",
    title: "Until I Found You",
    artist: "Stephen Sanchez",
    local: false,
  };

  const currentTrack = $derived(
    playback.current?.track ?? playback.state?.track ?? null,
  );
  const previewTrack = $derived<PreviewTrack>(
    currentTrack
      ? {
          videoId: currentTrack.id,
          title: currentTrack.title,
          artist: currentTrack.channel ?? t("Artis tidak diketahui"),
          local:
            currentTrack.id.startsWith("local:") ||
            currentTrack.id.startsWith("content:"),
        }
      : SAMPLE_TRACK,
  );
  const isLive = $derived(Boolean(currentTrack));
  const previewPosition = $derived(
    currentTrack ? (playback.state?.position ?? 0) : 72,
  );
  const previewDuration = $derived(
    currentTrack ? (playback.state?.duration ?? 0) : 178,
  );
  const previewPaused = $derived(
    Boolean(currentTrack && playback.state?.paused),
  );

  const line1Labels = $derived<Record<DiscordLine1, string>>({
    title: t("Judul lagu"),
    artist: t("Artis / Channel"),
  });

  const line2Labels = $derived<Record<DiscordLine2, string>>({
    paused_artist: t("Artis (dengan status jeda)"),
    artist: t("Artis / Channel"),
    title: t("Judul lagu"),
    off: t("Sembunyikan"),
  });

  const line3Labels = $derived<Record<DiscordLine3, string>>({
    title: t("Judul lagu"),
    artist: t("Artis / Channel"),
    app: t("Nama aplikasi"),
    off: t("Sembunyikan"),
  });

  const buttonLabels = $derived<Record<DiscordButtonKind, string>>({
    listen: t("Dengarkan di YouTube Music"),
    app: t("Unduh Sela"),
    off: t("Tidak ada"),
  });

  const statusOptions = $derived<{ id: DiscordStatusLine; label: string }[]>([
    { id: "app", label: t("Nama aplikasi") },
    { id: "line1", label: `${t("Baris 1")} · ${line1Labels[cfg.line1]}` },
    {
      id: "line2",
      label:
        cfg.line2 === "off"
          ? `${t("Baris 2")} · ${t("Sembunyikan")}`
          : `${t("Baris 2")} · ${line2Labels[cfg.line2]}`,
    },
  ]);

  const statusTone = $derived(
    !enabled
      ? "is-off"
      : status.includes("Terhubung")
        ? "is-connected"
        : "is-idle",
  );
</script>

<div class="dc-settings-shell">
  <div class="dc-settings-controls">
    <div class="dc-status-banner">
      <div class="dc-status-left">
        <span class={`dc-status-dot ${statusTone}`} aria-hidden="true"></span>
        <div>
          <strong>Discord Rich Presence</strong>
          <small>{t(status)}</small>
        </div>
      </div>
      <span class={`dc-status-chip ${statusTone}`}>
        {enabled ? t("Aktif") : t("Nonaktif")}
      </span>
    </div>

    <div class="dc-group">
      <h4 class="dc-group-title">{t("Umum & Privasi")}</h4>
      <div class="dc-group-card">
        <label class="settings-row">
          <span>
            <strong>{t("Aktifkan Discord Rich Presence")}</strong>
            <small>
              {t("Tampilkan lagu yang sedang kamu dengarkan di profil Discord desktop.")}
            </small>
          </span>
          <input
            type="checkbox"
            checked={enabled}
            onchange={(e) => setEnabled(e.currentTarget.checked)}
          />
        </label>

        <label class="settings-row">
          <span>
            <strong>{t("Tetap tampil saat dijeda")}</strong>
            <small>
              {t("Pertahankan kartu aktivitas saat lagu dijeda (progress bar otomatis disembunyikan).")}
            </small>
          </span>
          <input
            type="checkbox"
            checked={cfg.showPaused}
            onchange={(e) =>
              updateConfig({ showPaused: e.currentTarget.checked }, true)}
          />
        </label>

        <label class="settings-row">
          <span>
            <strong>{t("Sembunyikan detail lagu")}</strong>
            <small>
              {t("Mode privasi: hanya menampilkan \"Listening to Sela\" tanpa judul, artis, sampul, atau tombol.")}
            </small>
          </span>
          <input
            type="checkbox"
            checked={cfg.hideDetails}
            onchange={(e) =>
              updateConfig({ hideDetails: e.currentTarget.checked }, true)}
          />
        </label>
      </div>
    </div>

    {#if !cfg.hideDetails}
      <div class={`dc-custom-blocks ${enabled ? "" : "is-dimmed"}`}>
        <div class="dc-group">
          <h4 class="dc-group-title">{t("Status & Identitas")}</h4>
          <div class="dc-group-card">
            <label class="settings-row">
              <span>
                <strong>{t("Teks status daftar anggota")}</strong>
                <small>
                  {t("Teks yang tampil di sebelah namamu pada daftar anggota server Discord.")}
                </small>
              </span>
              <select
                value={cfg.statusLine}
                onchange={(e) =>
                  updateConfig(
                    { statusLine: e.currentTarget.value as DiscordStatusLine },
                    true,
                  )}
              >
                {#each statusOptions as opt (opt.id)}
                  <option value={opt.id}>{opt.label}</option>
                {/each}
              </select>
            </label>

            <label class="settings-row">
              <span>
                <strong>{t("Nama aplikasi kustom")}</strong>
                <small>
                  {t("Mengganti teks setelah \"Listening to\". Kosongkan untuk tetap memakai \"Sela\".")}
                </small>
              </span>
              <input
                type="text"
                maxlength={40}
                spellcheck={false}
                placeholder="Sela"
                value={cfg.appName}
                oninput={(e) =>
                  updateConfig({ appName: e.currentTarget.value }, false)}
              />
            </label>
          </div>
        </div>

        <div class="dc-group">
          <h4 class="dc-group-title">{t("Tampilan Kartu")}</h4>
          <div class="dc-group-card">
            <label class="settings-row">
              <span>
                <strong>{t("Baris 1 (utama)")}</strong>
                <small>{t("Teks tebal paling atas di kartu aktivitas Discord.")}</small>
              </span>
              <select
                value={cfg.line1}
                onchange={(e) =>
                  updateConfig(
                    { line1: e.currentTarget.value as DiscordLine1 },
                    true,
                  )}
              >
                <option value="title">{line1Labels.title}</option>
                <option value="artist">{line1Labels.artist}</option>
              </select>
            </label>

            <label class="settings-row">
              <span>
                <strong>{t("Baris 2")}</strong>
                <small>{t("Teks sekunder tepat di bawah baris utama.")}</small>
              </span>
              <select
                value={cfg.line2}
                onchange={(e) =>
                  updateConfig(
                    { line2: e.currentTarget.value as DiscordLine2 },
                    true,
                  )}
              >
                <option value="paused_artist">{line2Labels.paused_artist}</option>
                <option value="artist">{line2Labels.artist}</option>
                <option value="title">{line2Labels.title}</option>
                <option value="off">{line2Labels.off}</option>
              </select>
            </label>

            <label class="settings-row">
              <span>
                <strong>{t("Tampilkan sampul lagu")}</strong>
                <small>{t("Menampilkan artwork album/video YouTube di samping teks.")}</small>
              </span>
              <input
                type="checkbox"
                checked={cfg.cover}
                onchange={(e) =>
                  updateConfig({ cover: e.currentTarget.checked }, true)}
              />
            </label>

            {#if cfg.cover}
              <label class="settings-row">
                <span>
                  <strong>{t("Badge ikon Sela")}</strong>
                  <small>{t("Menampilkan ikon kecil Sela di pojok kanan bawah sampul.")}</small>
                </span>
                <input
                  type="checkbox"
                  checked={cfg.badge}
                  onchange={(e) =>
                    updateConfig({ badge: e.currentTarget.checked }, true)}
                />
              </label>

              <label class="settings-row">
                <span>
                  <strong>{t("Baris 3 (teks sampul)")}</strong>
                  <small>{t("Tampil di baris ketiga kartu sekaligus tooltip saat kursor diarahkan ke sampul.")}</small>
                </span>
                <select
                  value={cfg.line3}
                  onchange={(e) =>
                    updateConfig(
                      { line3: e.currentTarget.value as DiscordLine3 },
                      true,
                    )}
                >
                  <option value="title">{line3Labels.title}</option>
                  <option value="artist">{line3Labels.artist}</option>
                  <option value="app">{line3Labels.app}</option>
                  <option value="off">{line3Labels.off}</option>
                </select>
              </label>
            {/if}

            <label class="settings-row">
              <span>
                <strong>{t("Tampilkan progress bar waktu")}</strong>
                <small>{t("Menampilkan durasi berjalan secara real-time saat lagu diputar.")}</small>
              </span>
              <input
                type="checkbox"
                checked={cfg.timestamps}
                onchange={(e) =>
                  updateConfig({ timestamps: e.currentTarget.checked }, true)}
              />
            </label>
          </div>
        </div>

        <div class="dc-group">
          <h4 class="dc-group-title">{t("Tautan Klik")}</h4>
          <p class="dc-group-desc">
            {t("Izinkan teman mengklik teks atau sampul lagu untuk langsung membuka lagu di YouTube Music.")}
          </p>
          <div class="dc-group-card">
            <label class="settings-row">
              <span><strong>{t("Tautkan baris 1")}</strong></span>
              <input
                type="checkbox"
                checked={cfg.linkLine1}
                onchange={(e) =>
                  updateConfig({ linkLine1: e.currentTarget.checked }, true)}
              />
            </label>

            <label class="settings-row">
              <span><strong>{t("Tautkan baris 2")}</strong></span>
              <input
                type="checkbox"
                checked={cfg.linkLine2}
                onchange={(e) =>
                  updateConfig({ linkLine2: e.currentTarget.checked }, true)}
              />
            </label>

            {#if cfg.cover}
              <label class="settings-row">
                <span><strong>{t("Tautkan sampul lagu")}</strong></span>
                <input
                  type="checkbox"
                  checked={cfg.linkCover}
                  onchange={(e) =>
                    updateConfig({ linkCover: e.currentTarget.checked }, true)}
                />
              </label>
            {/if}
          </div>
        </div>

        <div class="dc-group">
          <h4 class="dc-group-title">{t("Tombol Aksi")}</h4>
          <p class="dc-group-desc">
            {t("Discord menampilkan maksimal 2 tombol aksi pada profilmu untuk dilihat orang lain.")}
          </p>
          <div class="dc-group-card">
            <label class="settings-row">
              <span><strong>{t("Tombol 1")}</strong></span>
              <select
                value={cfg.button1}
                onchange={(e) =>
                  updateConfig(
                    { button1: e.currentTarget.value as DiscordButtonKind },
                    true,
                  )}
              >
                <option value="listen">{buttonLabels.listen}</option>
                <option value="app">{buttonLabels.app}</option>
                <option value="off">{buttonLabels.off}</option>
              </select>
            </label>

            <label class="settings-row">
              <span><strong>{t("Tombol 2")}</strong></span>
              <select
                value={cfg.button2}
                onchange={(e) =>
                  updateConfig(
                    { button2: e.currentTarget.value as DiscordButtonKind },
                    true,
                  )}
              >
                <option value="app">{buttonLabels.app}</option>
                <option value="listen">{buttonLabels.listen}</option>
                <option value="off">{buttonLabels.off}</option>
              </select>
            </label>
          </div>
        </div>
      </div>
    {/if}
  </div>

  <aside class="dc-settings-preview" aria-label={t("Pratinjau langsung")}>
    <div class="dc-preview-head">
      <span>{t("PRATINJAU")}</span>
      <span class={`dc-preview-pill ${isLive ? "is-live" : ""}`}>
        {isLive ? t("Langsung") : t("Contoh")}
      </span>
    </div>

    <DiscordCard
      {cfg}
      track={previewTrack}
      {enabled}
      paused={previewPaused}
      position={previewPosition}
      duration={previewDuration}
    />

    <button
      type="button"
      class="secondary-action-btn dc-reset-btn"
      disabled={isDefault}
      onclick={resetDefaults}
    >
      <svg
        width="13"
        height="13"
        viewBox="0 0 24 24"
        fill="none"
        stroke="currentColor"
        stroke-width="2"
        stroke-linecap="round"
        stroke-linejoin="round"
        aria-hidden="true"
      >
        <path d="M3 7v6h6" />
        <path d="M21 17a9 9 0 0 0-9-9 9 9 0 0 0-6 2.3L3 13" />
      </svg>
      {t("Reset ke default")}
    </button>
  </aside>
</div>
