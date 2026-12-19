<script lang="ts">
  import { onMount } from "svelte";
  import { invoke } from "@tauri-apps/api/core";
  import { listen } from "@tauri-apps/api/event";
  import { getVersion } from "@tauri-apps/api/app";
  import {
    initializeSettings,
    saveSettings,
    settingsStore,
    type AppSettings,
  } from "./settings.svelte";
  import { t, errorText } from "./i18n.svelte";
  import { askConfirm } from "./confirmStore.svelte";
  import DiscordSettings from "./DiscordSettings.svelte";
  import SelaIcon from "./SelaIcon.svelte";
  import { platform, type PlaybackState } from "./playback.svelte";
  import { crossfadeStore, setCrossfadeSecs } from "./crossfade.svelte";
  import type { UpdateCheckResult } from "./updateUtils";
  import type { RepeatMode } from "./advance";
  import type { AudioEffects } from "./audioFxTypes";
  import {
    CARD_STYLE_OPTIONS,
    COVER_STYLE_OPTIONS,
    FONT_PRESET_OPTIONS,
    LAYOUT_OPTIONS,
    SCRUBBER_STYLE_OPTIONS,
    THEME_TEMPLATES,
    type ThemeTemplate,
  } from "./appearanceTemplates";

  type Lastfm = {
    configured: boolean;
    connected: boolean;
    username: string | null;
    pending: number;
    error: string | null;
    authorizing: boolean;
  };

  type AutoBackupInfo = {
    filename: string;
    createdAt: number;
    sizeBytes: number;
    playlists: number;
    likedTracks: number;
  };

  type BlockedItem = {
    kind: "track" | "artist";
    key: string;
    label: string;
    createdAt: number;
  };

  type AudioSourceConfig = {
    id: string;
    kind: string;
    label: string;
    baseUrl: string;
    enabled: boolean;
    pickedQuality: string | null;
    priority: number;
  };

  type SourceHealthResult = {
    ok: boolean;
    name: string;
    message: string;
    qualities: string[];
  };

  type YtmAccountStatus = {
    connected: boolean;
    name: string | null;
    handle: string | null;
    avatar: string | null;
    syncedAt: number | null;
  };

  let { onClose }: { onClose: () => void } = $props();

  const categories = [
    "Umum",
    "Tampilan",
    "Pemutaran",
    "Pintasan global",
    "Discord",
    "YouTube Music",
    "Scrobbling",
    "Data & penyimpanan",
    "Tentang",
  ];
  const androidCategories = ["Umum", "Tampilan", "Pemutaran", "YouTube Music", "Tentang"];

  let dialogEl = $state<HTMLDialogElement | null>(null);
  let desktop = $state(document.documentElement.dataset.platform !== "android");
  let category = $state(categories[0]);
  let busy = $state(false);
  let error = $state("");
  let notice = $state("");
  let version = $state("");
  let hotkeys = $state<AppSettings["hotkeys"] | null>(null);
  let options = $state<{ repeat: RepeatMode; autoplay: boolean } | null>(null);
  let service = $state<Lastfm | null>(null);
  let metrics = $state<{ bytes: number; files: number } | null>(null);
  let backups = $state<AutoBackupInfo[]>([]);
  let blockedItems = $state<BlockedItem[]>([]);
  let audioSources = $state<AudioSourceConfig[]>([]);
  let addonKind = $state<"addon" | "subsonic" | "jellyfin">("addon");
  let addonLabel = $state("");
  let addonUrl = $state("");
  let addonUser = $state("");
  let addonSecret = $state("");
  let addonTestStatus = $state("");
  let ytm = $state<YtmAccountStatus>({
    connected: false,
    name: null,
    handle: null,
    avatar: null,
    syncedAt: null,
  });
  let apiKey = $state("");
  let apiSecret = $state("");
  let audioQuality = $state<"saver" | "standard" | "highest" | "lossless">(
    (localStorage.getItem("sela.audioQuality") as
      | "saver"
      | "standard"
      | "highest"
      | "lossless"
      | null) ?? "lossless",
  );
  let notchSize = $state<"compact" | "expanded">(
    localStorage.getItem("sela.notchPinned") === "1" ? "expanded" : "compact",
  );
  let androidIslandOffsetY = $state(
    (() => {
      try {
        const v = Number(localStorage.getItem("sela.androidIslandOffsetY"));
        return Number.isFinite(v) ? Math.max(-8, Math.min(20, v)) : 0;
      } catch {
        return 0;
      }
    })(),
  );
  function applyThemeTemplate(tpl: ThemeTemplate) {
    if (!settings) return;
    void change({
      appearance: {
        ...settings.appearance,
        themePreset: tpl.id,
        accent: tpl.accent,
        background: tpl.background,
        blur: tpl.blur,
        opacity: tpl.opacity,
        radius: tpl.radius,
        glow: tpl.glow,
        ambientGlow: tpl.ambientGlow,
      },
    });
  }

  let actionPending = false;
  const visibleCategories = $derived(desktop ? categories : androidCategories);
  const settings = $derived(settingsStore.value);

  onMount(() => {
    initializeSettings();
    const element = dialogEl;
    const previous = document.activeElement;
    element?.showModal();
    let alive = true;
    void platform
      .then((value) => {
        if (!alive) return;
        const isDesk = value !== "android";
        desktop = isDesk;
        if (isDesk) {
          void invoke<string | null>("get_settings_status")
            .then((status) => {
              if (alive && status) error = errorText(status);
            })
            .catch((e) => {
              if (alive) error = errorText(e);
            });
        }
      })
      .catch(() => {});
    void getVersion()
      .then((v) => {
        if (alive) version = v;
      })
      .catch((e) => {
        if (alive) error = errorText(e);
      });
    let unlistenYtm: (() => void) | null = null;
    void listen("ytm-auth-changed", () => {
      if (!alive) return;
      void invoke<YtmAccountStatus>("ytm_status")
        .then((st) => {
          if (alive) {
            ytm = st;
            notice = st.connected
              ? t("Berhasil masuk ke YouTube Music!")
              : t("Keluar dari akun YouTube Music.");
          }
        })
        .catch(() => {});
    }).then((fn) => {
      if (alive) unlistenYtm = fn;
      else fn();
    });
    return () => {
      alive = false;
      unlistenYtm?.();
      element?.close();
      if (previous instanceof HTMLElement) previous.focus();
    };
  });

  $effect(() => {
    if (settings) {
      hotkeys = { ...settings.hotkeys };
    }
  });

  $effect(() => {
    const cat = category;
    const isDesk = desktop;
    let alive = true;
    const load = async () => {
      try {
        if (cat === "Pemutaran") {
          const state = await invoke<PlaybackState>("playback_state");
          if (alive) {
            options = {
              repeat: state.repeat ?? "off",
              autoplay: state.autoplay ?? true,
            };
          }
          if (isDesk) {
            try {
              const fx = await invoke<AudioEffects>("get_audio_effects");
              if (alive && fx.audioQuality) audioQuality = fx.audioQuality;
            } catch {
              // ignore
            }
          }
          const blocked = await invoke<BlockedItem[]>("list_blocked_items").catch(
            () => [],
          );
          if (alive) blockedItems = blocked;
          const srcs = await invoke<AudioSourceConfig[]>("list_audio_sources").catch(
            () => [],
          );
          if (alive) audioSources = srcs;
        }
        if (cat === "YouTube Music") {
          const st = await invoke<YtmAccountStatus>("ytm_status").catch(
            () => ({
              connected: false,
              name: null,
              handle: null,
              avatar: null,
              syncedAt: null,
            }),
          );
          if (alive) ytm = st;
        }
        if (isDesk && cat === "Scrobbling") {
          const state = await invoke<Lastfm>("lastfm_state");
          if (alive) service = state;
        }
        if (isDesk && cat === "Data & penyimpanan") {
          const state = await invoke<{ bytes: number; files: number }>(
            "cache_metrics",
          );
          if (alive) metrics = state;
          const list = await invoke<AutoBackupInfo[]>("list_auto_backups").catch(
            () => [],
          );
          if (alive) backups = list;
        }
        if (!isDesk && cat === "Umum") {
          const list = await invoke<AutoBackupInfo[]>("list_auto_backups").catch(
            () => [],
          );
          if (alive) backups = list;
        }
      } catch (e) {
        if (alive) error = errorText(e);
      }
    };
    void load();
    const timer =
      isDesk && cat === "Scrobbling"
        ? setInterval(() => void load(), 5000)
        : undefined;
    return () => {
      alive = false;
      clearInterval(timer);
    };
  });

  async function run(action: () => Promise<void>) {
    if (actionPending) return;
    actionPending = true;
    busy = true;
    error = "";
    notice = "";
    try {
      await action();
    } catch (e) {
      error = errorText(e);
    } finally {
      actionPending = false;
      busy = false;
    }
  }

  async function change(patch: Partial<AppSettings>) {
    if (!settings) return;
    await run(async () => {
      await saveSettings({ ...settings, ...patch });
      notice = t("Tersimpan");
    });
  }

  const appearanceRanges = [
    { key: "blur", label: "Blur kaca", min: 0, max: 40, step: 1 },
    { key: "glow", label: "Intensitas glow", min: 0, max: 100, step: 1 },
    { key: "textSize", label: "Ukuran teks", min: 14, max: 20, step: 1 },
    { key: "opacity", label: "Opasitas panel", min: 0.2, max: 1, step: 0.05 },
    { key: "radius", label: "Sudut panel", min: 0, max: 32, step: 1 },
  ] as const;

  const hotkeyRows = [
    { key: "playPause", label: "Putar / jeda" },
    { key: "next", label: "Lagu berikutnya" },
    { key: "previous", label: "Lagu sebelumnya" },
    { key: "volumeUp", label: "Volume naik" },
    { key: "volumeDown", label: "Volume turun" },
  ] as const;
</script>

{#snippet backupBlock()}
  <h4>{t("Cadangan Otomatis")}</h4>
  <p class="backup-help">
    {t(
      "Sela mencadangkan playlist & lagu disukai otomatis setiap 24 jam (maks. 3 cadangan).",
    )}
  </p>
  <div class="settings-actions">
    <button
      type="button"
      onclick={() =>
        void run(async () => {
          await invoke("create_backup_now");
          backups = await invoke<AutoBackupInfo[]>("list_auto_backups");
          notice = t("Cadangan baru berhasil dibuat.");
        })}
    >
      {t("Buat cadangan sekarang")}
    </button>
  </div>
  {#if backups.length > 0}
    <ul class="backup-list">
      {#each backups as b (b.filename)}
        <li class="backup-row">
          <span>
            <strong>{new Date(b.createdAt * 1000).toLocaleString()}</strong>
            <small>
              {t("{playlists} playlist · {liked} disukai", {
                playlists: b.playlists,
                liked: b.likedTracks,
              })}
            </small>
          </span>
          <button
            type="button"
            class="secondary-action-btn"
            onclick={() =>
              void run(async () => {
                const res = await invoke<{
                  playlistsAdded: number;
                  tracksAdded: number;
                  feedbackMerged: number;
                }>("restore_auto_backup", { filename: b.filename });
                window.dispatchEvent(new Event("library-changed"));
                notice = t("Dipulihkan: +{playlists} playlist, +{tracks} lagu.", {
                  playlists: res.playlistsAdded,
                  tracks: res.tracksAdded,
                });
              })}
          >
            {t("Pulihkan")}
          </button>
        </li>
      {/each}
    </ul>
  {/if}
{/snippet}

<dialog
  bind:this={dialogEl}
  class={`settings-dialog ${category === "Discord" ? "is-discord-tab" : ""}`}
  aria-labelledby="settings-title"
  oncancel={(event) => {
    event.preventDefault();
    if (!busy) onClose();
  }}
>
  <header>
    <div>
      <p>Sela</p>
      <h2 id="settings-title">{t("Pengaturan")}</h2>
    </div>
    <button
      class="dialog-close"
      disabled={busy}
      aria-label={t("Tutup pengaturan")}
      onclick={onClose}
    >
      ×
    </button>
  </header>

  <div class="settings-layout">
    <nav aria-label={t("Pengaturan")}>
      {#each visibleCategories as label (label)}
        <button
          aria-current={label === category ? "page" : undefined}
          onclick={() => {
            category = label;
            error = "";
            notice = "";
          }}
        >
          {t(label)}
        </button>
      {/each}
    </nav>

    <section class="settings-content" aria-busy={busy}>
      <h3>{t(category)}</h3>
      {#if error || settingsStore.error}
        <p role="alert">{error || errorText(settingsStore.error)}</p>
      {/if}
      <p class="settings-notice" role="status">{notice}</p>

      {#if !settings}
        <p role="status">{t("Memuat…")}</p>
      {:else}
        <fieldset disabled={busy}>
          {#if category === "Umum"}
            <label class="settings-row">
              <span><strong>{t("Bahasa antarmuka")}</strong></span>
              <select
                value={settings.language}
                onchange={(e) =>
                  void change({
                    language: e.currentTarget.value as AppSettings["language"],
                  })}
              >
                <option value="system">{t("Ikuti sistem")}</option>
                <option value="id">Bahasa Indonesia</option>
                <option value="en">English</option>
              </select>
            </label>

            <label class="settings-row">
              <span>
                <strong>{t("Rekam riwayat")}</strong>
                <small>{t("Tidak menghapus riwayat yang sudah ada.")}</small>
              </span>
              <input
                type="checkbox"
                checked={settings.recordHistory}
                onchange={(e) =>
                  void change({ recordHistory: e.currentTarget.checked })}
              />
            </label>

            <label class="settings-row">
              <span>
                <strong>{t("Dynamic Island")}</strong>
                <small>
                  {desktop
                    ? t("Tampilkan notch pemutar melayang di atas layar saat Sela di-minimize.")
                    : t("Tampilkan pil pemutar interaktif menyatu dengan kamera punch-hole di atas layar.")}
                </small>
              </span>
              <input
                type="checkbox"
                checked={settings.dynamicIsland !== false}
                onchange={(e) =>
                  void change({ dynamicIsland: e.currentTarget.checked })}
              />
            </label>

            {#if !desktop && settings.dynamicIsland !== false}
              <label class="settings-row">
                <span>
                  <strong>{t("Posisi vertikal kamera (Dynamic Island)")}</strong>
                  <small>
                    {t("Geser halus bila posisi lubang kamera ponselmu sedikit lebih tinggi atau rendah.")}
                  </small>
                </span>
                <span class="settings-range">
                  <input
                    aria-label={t("Posisi vertikal kamera (Dynamic Island)")}
                    type="range"
                    min={-8}
                    max={20}
                    step={1}
                    value={androidIslandOffsetY}
                    style={`--range-progress: ${((androidIslandOffsetY + 8) / 28) * 100}%`}
                    oninput={(e) => {
                      const next = Number(e.currentTarget.value);
                      androidIslandOffsetY = next;
                      try {
                        localStorage.setItem("sela.androidIslandOffsetY", String(next));
                      } catch {
                        // ignore
                      }
                      window.dispatchEvent(
                        new CustomEvent("sela-island-offset-changed", { detail: next }),
                      );
                    }}
                  />
                  <output>{androidIslandOffsetY > 0 ? `+${androidIslandOffsetY}px` : `${androidIslandOffsetY}px`}</output>
                </span>
              </label>
            {/if}

            {#if desktop}
              <label class="settings-row">
                <span>
                  <strong>{t("Animated Album Canvas")}</strong>
                  <small>
                    {t(
                      "Tampilkan sampul album bergerak (motion artwork Apple Music) secara halus di layar Sedang Diputar.",
                    )}
                  </small>
                </span>
                <input
                  type="checkbox"
                  checked={settings.animatedCanvas !== false}
                  onchange={(e) =>
                    void change({ animatedCanvas: e.currentTarget.checked })}
                />
              </label>

              <label class="settings-row">
                <span>
                  <strong>{t("Tutup ke tray")}</strong>
                  <small>
                    {t(
                      "Sela tetap berjalan saat jendela ditutup. Gunakan Keluar untuk berhenti.",
                    )}
                  </small>
                </span>
                <input
                  type="checkbox"
                  checked={settings.closeToTray}
                  onchange={(e) =>
                    void change({ closeToTray: e.currentTarget.checked })}
                />
              </label>
              {#if settings.dynamicIsland !== false}
                <label class="settings-row">
                  <span>
                    <strong>{t("Ukuran Dynamic Island")}</strong>
                    <small>
                      {t(
                        "Pilih tampilan default notch di atas layar saat Sela di-minimize.",
                      )}
                    </small>
                  </span>
                  <select
                    value={notchSize}
                    onchange={(e) => {
                      const next =
                        e.currentTarget.value === "expanded"
                          ? "expanded"
                          : "compact";
                      notchSize = next;
                      const pinned = next === "expanded";
                      try {
                        localStorage.setItem("sela.notchPinned", pinned ? "1" : "0");
                      } catch {
                        // ignore
                      }
                      void invoke("set_island_pinned", { pinned }).catch(() => {});
                    }}
                  >
                    <option value="compact">{t("Kecil (Hover)")}</option>
                    <option value="expanded">{t("Selalu Besar")}</option>
                  </select>
                </label>
              {/if}
              <label class="settings-row">
                <span><strong>{t("Notifikasi lagu")}</strong></span>
                <input
                  type="checkbox"
                  checked={settings.notifications}
                  onchange={(e) =>
                    void change({ notifications: e.currentTarget.checked })}
                />
              </label>
              <label class="settings-row">
                <span><strong>{t("Jalankan saat masuk")}</strong></span>
                <input
                  type="checkbox"
                  checked={settings.startup}
                  onchange={(e) =>
                    void change({ startup: e.currentTarget.checked })}
                />
              </label>
            {/if}

            <div class="settings-row">
              <span>
                <strong>{t("Sinkronisasi Desktop ↔ Android")}</strong>
                <small>
                  {t(
                    "Pindahkan playlist, lagu disukai, dan selera musik lewat Wi-Fi lokal atau QR tanpa akun cloud.",
                  )}
                </small>
              </span>
              <button
                type="button"
                class="primary-button"
                onclick={() => {
                  onClose();
                  setTimeout(
                    () => window.dispatchEvent(new Event("open-sync-dialog")),
                    60,
                  );
                }}
              >
                {t("Buka Sinkronisasi Wi-Fi")}
              </button>
            </div>

            {#if !desktop}
              <div class="backup-box">
                {@render backupBlock()}
              </div>
            {/if}

            <button
              class="danger"
              onclick={() =>
                void run(async () => {
                  await invoke("quit_app");
                })}
            >
              {t("Keluar dari Sela")}
            </button>
          {/if}

          {#if category === "Tampilan"}
            <div class="appearance-section">
              <div class="appearance-section-head">
                <h4>{t("Template Tema")}</h4>
                <small>{t("Pilih suasana visual siap pakai untuk seluruh aplikasi.")}</small>
              </div>
              <div class="theme-template-grid">
                {#each THEME_TEMPLATES as tpl (tpl.id)}
                  {@const active = (settings.appearance.themePreset ?? "obsidian") === tpl.id}
                  <button
                    type="button"
                    class={`theme-template-card ${active ? "is-active" : ""}`}
                    aria-pressed={active}
                    onclick={() => applyThemeTemplate(tpl)}
                  >
                    <span
                      class="theme-preview-stage"
                      style={`--pv-bg: ${tpl.background}; --pv-surface: ${tpl.surface}; --pv-accent: ${tpl.accent};`}
                      aria-hidden="true"
                    >
                      <span class="theme-preview-bar"></span>
                      <span class="theme-preview-cards">
                        <i></i>
                        <i></i>
                        <i></i>
                      </span>
                      <span class="theme-preview-dot"></span>
                    </span>
                    <span class="theme-template-meta">
                      <strong>{tpl.name}</strong>
                      <small>{t(tpl.tagline)}</small>
                    </span>
                    {#if active}
                      <span class="theme-active-check" aria-hidden="true">✓</span>
                    {/if}
                  </button>
                {/each}
              </div>
            </div>

            <div class="appearance-section">
              <div class="appearance-section-head">
                <h4>{t("Pilihan Tata Letak (Layout)")}</h4>
                <small>{t("Ubah kepadatan grid & gaya kartu agar tampilan tidak membosankan.")}</small>
              </div>
              <div class="layout-preset-grid">
                {#each LAYOUT_OPTIONS as opt (opt.id)}
                  {@const active = (settings.appearance.layoutStyle ?? "classic") === opt.id}
                  <button
                    type="button"
                    class={`layout-preset-card ${active ? "is-active" : ""}`}
                    aria-pressed={active}
                    onclick={() =>
                      void change({
                        appearance: {
                          ...settings.appearance,
                          layoutStyle: opt.id,
                        },
                      })}
                  >
                    <span class={`layout-wireframe is-${opt.id}`} aria-hidden="true">
                      <i></i><i></i><i></i><i></i>
                    </span>
                    <strong>{t(opt.name)}</strong>
                    <small>{t(opt.desc)}</small>
                  </button>
                {/each}
              </div>

              <div class="card-style-pills" role="group" aria-label={t("Gaya kartu")}>
                {#each CARD_STYLE_OPTIONS as opt (opt.id)}
                  {@const active = (settings.appearance.cardStyle ?? "soft") === opt.id}
                  <button
                    type="button"
                    class={`card-style-pill ${active ? "is-active" : ""}`}
                    aria-pressed={active}
                    onclick={() =>
                      void change({
                        appearance: {
                          ...settings.appearance,
                          cardStyle: opt.id,
                          radius: opt.id === "sharp" ? 4 : opt.id === "glass" ? 16 : 12,
                        },
                      })}
                  >
                    <strong>{t(opt.name)}</strong>
                    <small>{t(opt.desc)}</small>
                  </button>
                {/each}
              </div>
            </div>

            <div class="appearance-section">
              <div class="appearance-section-head">
                <h4>{t("Gaya Progress Bar")}</h4>
                <small>{t("Ubah tampilan bar durasi di pemutar & layar lirik (ringan, murni CSS).")}</small>
              </div>
              <div class="card-style-pills" role="group" aria-label={t("Gaya Progress Bar")}>
                {#each SCRUBBER_STYLE_OPTIONS as opt (opt.id)}
                  {@const active = (settings.appearance.scrubberStyle ?? "minimal") === opt.id}
                  <button
                    type="button"
                    class={`card-style-pill ${active ? "is-active" : ""}`}
                    aria-pressed={active}
                    onclick={() =>
                      void change({
                        appearance: {
                          ...settings.appearance,
                          scrubberStyle: opt.id,
                        },
                      })}
                  >
                    <strong>{t(opt.name)}</strong>
                    <small>{t(opt.desc)}</small>
                  </button>
                {/each}
              </div>
            </div>

            <div class="appearance-section">
              <div class="appearance-section-head">
                <h4>{t("Tipografi Studio")}</h4>
                <small>{t("Pilih karakter huruf judul lagu, artis, dan halaman utama.")}</small>
              </div>
              <div class="card-style-pills" role="group" aria-label={t("Tipografi Studio")}>
                {#each FONT_PRESET_OPTIONS as opt (opt.id)}
                  {@const active = (settings.appearance.fontPreset ?? "modern") === opt.id}
                  <button
                    type="button"
                    class={`card-style-pill font-pill-${opt.id} ${active ? "is-active" : ""}`}
                    aria-pressed={active}
                    onclick={() =>
                      void change({
                        appearance: {
                          ...settings.appearance,
                          fontPreset: opt.id,
                        },
                      })}
                  >
                    <strong class="font-pill-title">{t(opt.name)}</strong>
                    <small>{t(opt.desc)}</small>
                  </button>
                {/each}
              </div>
            </div>

            <div class="appearance-section">
              <div class="appearance-section-head">
                <h4>{t("Gaya Cover Artwork")}</h4>
                <small>{t("Tampilkan sampul standar, sleeve piringan hitam, atau disc berputar saat memutar.")}</small>
              </div>
              <div class="card-style-pills" role="group" aria-label={t("Gaya Cover Artwork")}>
                {#each COVER_STYLE_OPTIONS as opt (opt.id)}
                  {@const active = (settings.appearance.coverStyle ?? "rounded") === opt.id}
                  <button
                    type="button"
                    class={`card-style-pill ${active ? "is-active" : ""}`}
                    aria-pressed={active}
                    onclick={() =>
                      void change({
                        appearance: {
                          ...settings.appearance,
                          coverStyle: opt.id,
                        },
                      })}
                  >
                    <strong>{t(opt.name)}</strong>
                    <small>{t(opt.desc)}</small>
                  </button>
                {/each}
              </div>
            </div>

            <label class="settings-row">
              <span>
                <strong>{t("Adaptive Artwork Accent")}</strong>
                <small>
                  {t(
                    "Warna aksen tombol & highlight otomatis mengikuti warna dominan sampul lagu (1x hitung per lagu, 0% beban CPU).",
                  )}
                </small>
              </span>
              <input
                type="checkbox"
                checked={Boolean(settings.appearance.adaptiveAccent)}
                onchange={(e) =>
                  void change({
                    appearance: {
                      ...settings.appearance,
                      adaptiveAccent: e.currentTarget.checked,
                    },
                  })}
              />
            </label>

            <label class="settings-row">
              <span>
                <strong>{t("Mode Hemat GPU (Lite Glass)")}</strong>
                <small>
                  {t(
                    "Ganti efek blur kaca berat dengan panel solid rapi untuk FPS maksimal & hemat baterai.",
                  )}
                </small>
              </span>
              <input
                type="checkbox"
                checked={Boolean(settings.appearance.liteGlass)}
                onchange={(e) =>
                  void change({
                    appearance: {
                      ...settings.appearance,
                      liteGlass: e.currentTarget.checked,
                    },
                  })}
              />
            </label>

            <label class="settings-row">
              <span>
                <strong>{t("Cover Ambient Glow")}</strong>
                <small>
                  {t(
                    "Pancarkan cahaya lembut warna sampul lagu yang sedang diputar di latar belakang.",
                  )}
                </small>
              </span>
              <input
                type="checkbox"
                checked={Boolean(settings.appearance.ambientGlow)}
                onchange={(e) =>
                  void change({
                    appearance: {
                      ...settings.appearance,
                      ambientGlow: e.currentTarget.checked,
                    },
                  })}
              />
            </label>

            <label class="settings-row">
              <span>
                <strong>{t("Tekstur Studio Grain")}</strong>
                <small>
                  {t(
                    "Tambahkan bintik analog halus di latar agar tampilan terasa hangat & mencegah warna patah (0% CPU).",
                  )}
                </small>
              </span>
              <input
                type="checkbox"
                checked={Boolean(settings.appearance.studioGrain)}
                onchange={(e) =>
                  void change({
                    appearance: {
                      ...settings.appearance,
                      studioGrain: e.currentTarget.checked,
                    },
                  })}
              />
            </label>

            <label class="settings-row">
              <span>
                <strong>{t("Animasi")}</strong>
                <small>
                  {t("Aktifkan animasi mulus di Sela (tetap jalan meski animasi Windows / AtlasOS dimatikan).")}
                </small>
              </span>
              <input
                type="checkbox"
                checked={settings.appearance.animations}
                onchange={(e) =>
                  void change({
                    appearance: {
                      ...settings.appearance,
                      animations: e.currentTarget.checked,
                    },
                  })}
              />
            </label>

            <details class="advanced-appearance">
              <summary>{t("Kustomisasi lanjutan (warna & slider)")}</summary>
              <div class="advanced-appearance-body">
                {#each appearanceRanges as r (r.key)}
                  {@const val = settings.appearance[r.key]}
                  {@const pct = ((val - r.min) / (r.max - r.min)) * 100}
                  <label class="settings-row">
                    <span><strong>{t(r.label)}</strong></span>
                    <span class="settings-range">
                      <input
                        aria-label={t(r.label)}
                        type="range"
                        min={r.min}
                        max={r.max}
                        step={r.step}
                        value={val}
                        style={`--range-progress: ${pct}%`}
                        onchange={(e) =>
                          void change({
                            appearance: {
                              ...settings.appearance,
                              [r.key]: Number(e.currentTarget.value),
                            },
                          })}
                      />
                      <output>{val}</output>
                    </span>
                  </label>
                {/each}

                {#each ["accent", "background"] as const as key (key)}
                  <label class="settings-row">
                    <span>
                      <strong>
                        {t(key === "accent" ? "Warna aksen" : "Warna latar")}
                      </strong>
                    </span>
                    <input
                      type="color"
                      value={settings.appearance[key]}
                      onchange={(e) =>
                        void change({
                          appearance: {
                            ...settings.appearance,
                            themePreset: "custom",
                            [key]: e.currentTarget.value,
                          },
                        })}
                    />
                  </label>
                {/each}
              </div>
            </details>

            <div class="settings-row">
              <span>
                <strong>{t("Reset tema")}</strong>
                <small>
                  {t("Kembalikan warna, layout, dan gaya tampilan ke bawaan Sela.")}
                </small>
              </span>
              <button
                type="button"
                class="primary-button"
                onclick={() =>
                  void run(async () => {
                    await saveSettings({
                      ...settings,
                      appearance: {
                        accent: "#a8c9f5",
                        background: "#121316",
                        blur: 24,
                        opacity: 0.9,
                        radius: 12,
                        glow: 12,
                        textSize: 16,
                        animations: true,
                        ambientGlow: false,
                        adaptiveAccent: false,
                        liteGlass: false,
                        themePreset: "obsidian",
                        layoutStyle: "classic",
                        cardStyle: "soft",
                        scrubberStyle: "minimal",
                        fontPreset: "modern",
                        coverStyle: "rounded",
                        studioGrain: false,
                      },
                    });
                    notice = t("Tema dikembalikan ke bawaan.");
                  })}
              >
                {t("Reset tema")}
              </button>
            </div>
          {/if}

          {#if category === "Pemutaran"}
            {#if options}
              <label class="settings-row">
                <span><strong>{t("Putar otomatis")}</strong></span>
                <input
                  type="checkbox"
                  checked={options.autoplay}
                  onchange={(e) => {
                    const next = {
                      ...options!,
                      autoplay: e.currentTarget.checked,
                    };
                    void run(async () => {
                      await invoke("set_playback_options", next);
                      options = next;
                    });
                  }}
                />
              </label>

              <label class="settings-row">
                <span><strong>{t("Ulang")}</strong></span>
                <select
                  value={options.repeat}
                  onchange={(e) => {
                    const next = {
                      ...options!,
                      repeat: e.currentTarget.value as RepeatMode,
                    };
                    void run(async () => {
                      await invoke("set_playback_options", next);
                      options = next;
                    });
                  }}
                >
                  <option value="off">{t("Ulang mati")}</option>
                  <option value="once">{t("Ulang sekali")}</option>
                  <option value="song">{t("Ulang lagu terus")}</option>
                  <option value="queue">{t("Ulang antrean")}</option>
                </select>
              </label>

              <label class="settings-row">
                <span>
                  <strong>{t("Kualitas audio")}</strong>
                  <small>
                    {t(
                      "Streaming YouTube memakai bitrate & codec terbaik (Opus). Putar file lokal FLAC/WAV untuk audio Lossless asli.",
                    )}
                  </small>
                </span>
                <select
                  aria-label={t("Kualitas audio")}
                  value={audioQuality}
                  onchange={(e) => {
                    const next = e.currentTarget.value as
                      | "saver"
                      | "standard"
                      | "highest"
                      | "lossless";
                    audioQuality = next;
                    localStorage.setItem("sela.audioQuality", next);
                    void run(async () => {
                      if (desktop) {
                        const fx = await invoke<AudioEffects>(
                          "get_audio_effects",
                        );
                        await invoke("set_audio_effects", {
                          effects: { ...fx, audioQuality: next },
                        });
                      } else {
                        await invoke("set_mobile_audio_quality", {
                          quality: next,
                        });
                      }
                      notice = t("Kualitas audio diperbarui untuk lagu berikutnya.");
                    });
                  }}
                >
                  <option value="lossless">{t("Lossless (FLAC / ALAC / Hi-Res)")}</option>
                  <option value="highest">{t("Tertinggi (Opus / Hi-Res)")}</option>
                  <option value="standard">{t("Standar (≤160 kbps)")}</option>
                  <option value="saver">{t("Hemat Data (≤96 kbps)")}</option>
                </select>
              </label>

              <label class="settings-row">
                <span>
                  <strong>{t("Crossfade antar lagu")}</strong>
                  <small>
                    {t(
                      "Transisi volume mulus (fade-out dan fade-in) saat berpindah ke lagu berikutnya.",
                    )}
                  </small>
                </span>
                <span class="settings-range">
                  <input
                    aria-label={t("Crossfade antar lagu")}
                    type="range"
                    min={0}
                    max={12}
                    step={1}
                    value={crossfadeStore.secs}
                    style={`--range-progress: ${(crossfadeStore.secs / 12) * 100}%`}
                    oninput={(e) => {
                      const next = Number(e.currentTarget.value);
                      setCrossfadeSecs(next);
                      if (desktop) {
                        void invoke<AudioEffects>("get_audio_effects")
                          .then((fx) =>
                            invoke("set_audio_effects", {
                              effects: { ...fx, crossfadeSecs: next },
                            }),
                          )
                          .catch(() => {});
                      }
                    }}
                  />
                  <output>
                    {crossfadeStore.secs === 0
                      ? t("Mati")
                      : `${crossfadeStore.secs}s`}
                  </output>
                </span>
              </label>

              <div class="settings-subsection">
                <div class="settings-subhead">
                  <strong>{t("Sumber Audio & Lossless (Auto-Upgrade)")}</strong>
                  <small>
                    {t(
                      "Saat mode Lossless / Tertinggi aktif, setiap lagu otomatis dicek paralel ke Server Pribadi (Navidrome/Jellyfin) & Addon FLAC → Internet Archive FLAC → JioSaavn 320k → Audius 320k, lalu fallback instan ke YouTube Opus.",
                    )}
                  </small>
                </div>

                {#each audioSources as src (src.id)}
                  <div class="settings-row">
                    <span>
                      <strong>{src.label}</strong>
                      <small>
                        {src.kind === "youtube"
                          ? t("Aktif sebagai fallback utama")
                          : src.kind === "archive"
                            ? t("True Lossless FLAC 16/24-bit · Bawaan gratis")
                            : src.kind === "jiosaavn"
                              ? t("320 kbps AAC Hi-Fi · Bawaan gratis")
                              : src.kind === "audius"
                                ? t("320 kbps Hi-Fi (EDM/Indie/Remix) · Bawaan gratis")
                                : `${src.kind === "subsonic" ? "Navidrome/Subsonic" : src.kind === "jellyfin" ? "Jellyfin" : "Addon"} · ${src.baseUrl}`}
                      </small>
                    </span>
                    <div style="display:flex;align-items:center;gap:8px;">
                      {#if src.kind === "addon" || src.kind === "subsonic" || src.kind === "jellyfin"}
                        <button
                          type="button"
                          class="ghost-button"
                          onclick={() => {
                            void run(async () => {
                              audioSources = await invoke<AudioSourceConfig[]>(
                                "remove_audio_source",
                                { id: src.id },
                              );
                              window.dispatchEvent(new Event("audio-sources-changed"));
                              notice = t("Sumber dihapus.");
                            });
                          }}
                        >
                          {t("Hapus")}
                        </button>
                      {/if}
                      <input
                        type="checkbox"
                        checked={src.enabled}
                        disabled={src.kind === "youtube"}
                        onchange={(e) => {
                          const enabled = e.currentTarget.checked;
                          void run(async () => {
                            audioSources = await invoke<AudioSourceConfig[]>(
                              "toggle_audio_source",
                              { id: src.id, enabled },
                            );
                            window.dispatchEvent(new Event("audio-sources-changed"));
                          });
                        }}
                      />
                    </div>
                  </div>
                {/each}

                <div style="display:flex;flex-direction:column;gap:8px;margin-top:8px;">
                  <div style="display:flex;gap:8px;flex-wrap:wrap;">
                    <select
                      bind:value={addonKind}
                      aria-label={t("Jenis server")}
                      style="min-width:170px;"
                    >
                      <option value="addon">{t("Server Addon (FLAC)")}</option>
                      <option value="subsonic">Navidrome / OpenSubsonic</option>
                      <option value="jellyfin">Jellyfin Server</option>
                    </select>
                    <input
                      type="text"
                      placeholder={t("Nama sumber (opsional)")}
                      bind:value={addonLabel}
                      style="flex:1;min-width:140px;"
                    />
                    <input
                      type="url"
                      placeholder={addonKind === "subsonic"
                        ? "URL Navidrome (https://…)"
                        : addonKind === "jellyfin"
                          ? "URL Jellyfin (http://192.168.x.x:8096)"
                          : t("URL server addon (https://…)")}
                      bind:value={addonUrl}
                      style="flex:2;min-width:200px;"
                    />
                  </div>
                  {#if addonKind === "subsonic" || addonKind === "jellyfin"}
                    <div style="display:flex;gap:8px;flex-wrap:wrap;">
                      {#if addonKind === "subsonic"}
                        <input
                          type="text"
                          placeholder={t("Username Subsonic/Navidrome")}
                          bind:value={addonUser}
                          style="flex:1;min-width:140px;"
                        />
                      {/if}
                      <input
                        type="password"
                        placeholder={addonKind === "jellyfin"
                          ? t("API Key Jellyfin")
                          : t("Password Subsonic/Navidrome")}
                        bind:value={addonSecret}
                        style="flex:1;min-width:160px;"
                      />
                    </div>
                  {/if}
                  <div style="display:flex;gap:8px;align-items:center;flex-wrap:wrap;">
                    <button
                      type="button"
                      class="ghost-button"
                      disabled={!addonUrl.trim()}
                      onclick={() => {
                        addonTestStatus = t("Menguji koneksi…");
                        void invoke<SourceHealthResult>("test_audio_source", {
                          baseUrl: addonUrl.trim(),
                          kind: addonKind,
                          username: addonUser.trim() || null,
                          secret: addonSecret.trim() || null,
                        })
                          .then((res) => {
                            addonTestStatus = `${res.ok ? "✓" : "✕"} ${res.name}: ${res.message}`;
                            if (res.ok && !addonLabel.trim()) addonLabel = res.name;
                          })
                          .catch((e) => {
                            addonTestStatus = errorText(e);
                          });
                      }}
                    >
                      {t("Uji Koneksi")}
                    </button>
                    <button
                      type="button"
                      disabled={!addonUrl.trim()}
                      onclick={() => {
                        void run(async () => {
                          await invoke<AudioSourceConfig>("add_addon_source", {
                            label: addonLabel.trim(),
                            baseUrl: addonUrl.trim(),
                            pickedQuality: null,
                            kind: addonKind,
                            username: addonUser.trim() || null,
                            secret: addonSecret.trim() || null,
                          });
                          audioSources = await invoke<AudioSourceConfig[]>(
                            "list_audio_sources",
                          );
                          window.dispatchEvent(new Event("audio-sources-changed"));
                          addonLabel = "";
                          addonUrl = "";
                          addonUser = "";
                          addonSecret = "";
                          addonTestStatus = "";
                          notice = t("Sumber audio ditambahkan.");
                        });
                      }}
                    >
                      {t("Tambah Sumber")}
                    </button>
                    {#if addonTestStatus}
                      <small>{addonTestStatus}</small>
                    {/if}
                  </div>
                </div>
              </div>
            {:else}
              <p role="status">{t("Memuat…")}</p>
            {/if}

            <label class="settings-row">
              <span>
                <strong>{t("Mode awal")}</strong>
                <small>{t("Berlaku saat aplikasi berikutnya dibuka.")}</small>
              </span>
              <select
                value={settings.initialMode}
                onchange={(e) =>
                  void change({
                    initialMode: e.currentTarget.value as "audio" | "video",
                  })}
              >
                <option value="audio">Audio</option>
                <option value="video">Video</option>
              </select>
            </label>

            <label class="settings-row">
              <span><strong>{t("Volume awal")}</strong></span>
              <span class="settings-range">
                <input
                  aria-label={t("Volume awal")}
                  type="range"
                  min="0"
                  max="100"
                  value={settings.initialVolume}
                  style={`--range-progress: ${settings.initialVolume}%`}
                  onchange={(e) =>
                    void change({
                      initialVolume: Number(e.currentTarget.value),
                    })}
                />
                <output>{settings.initialVolume}%</output>
              </span>
            </label>

            {#if desktop}
              <label class="settings-row">
                <span>
                  <strong>{t("Cegah komputer tidur saat memutar")}</strong>
                  <small>
                    {t(
                      "Menahan mode idle sleep Windows selama musik sedang diputar agar audio tidak terputus.",
                    )}
                  </small>
                </span>
                <input
                  type="checkbox"
                  checked={settings.preventSleep ?? true}
                  onchange={(e) =>
                    void change({ preventSleep: e.currentTarget.checked })}
                />
              </label>

              <label class="settings-row">
                <span>
                  <strong>{t("Jeda otomatis saat aplikasi lain berbunyi")}</strong>
                  <small>
                    {t(
                      "Otomatis menjeda Sela ketika browser, YouTube, atau pemutar lain memutar media, lalu melanjutkan saat selesai.",
                    )}
                  </small>
                </span>
                <input
                  type="checkbox"
                  checked={Boolean(settings.autoPauseOtherApps)}
                  onchange={(e) =>
                    void change({ autoPauseOtherApps: e.currentTarget.checked })}
                />
              </label>
            {/if}

            <div class="backup-box">
              <h4>{t("Daftar Blokir (Lagu & Artis)")}</h4>
              <p class="backup-help">
                {t(
                  "Lagu dan artis yang diblokir tidak akan muncul di FYP, Home, maupun Putar Otomatis.",
                )}
              </p>
              {#if blockedItems.length === 0}
                <p class="backup-help">{t("Belum ada lagu atau artis yang diblokir.")}</p>
              {:else}
                <ul class="backup-list">
                  {#each blockedItems as item (`${item.kind}:${item.key}`)}
                    <li class="backup-row">
                      <span>
                        <strong>{item.label}</strong>
                        <small>{item.kind === "artist" ? t("Artis") : t("Lagu")}</small>
                      </span>
                      <button
                        type="button"
                        class="secondary-action-btn"
                        onclick={() =>
                          void run(async () => {
                            await invoke("unblock_item", {
                              kind: item.kind,
                              key: item.key,
                            });
                            blockedItems = blockedItems.filter(
                              (b) => !(b.kind === item.kind && b.key === item.key),
                            );
                            notice = t("Blokir dibuka.");
                          })}
                      >
                        {t("Buka blokir")}
                      </button>
                    </li>
                  {/each}
                </ul>
              {/if}
            </div>
          {/if}

          {#if category === "Pintasan global" && hotkeys}
            <p>
              {t(
                "Gunakan Ctrl, Alt, Shift atau Super, misalnya Ctrl+Alt+Space. Konflik tidak mengganti pintasan yang aktif.",
              )}
            </p>
            <label class="settings-row">
              <span><strong>{t("Aktifkan pintasan global")}</strong></span>
              <input
                type="checkbox"
                checked={hotkeys.enabled}
                onchange={(e) => {
                  if (hotkeys) hotkeys.enabled = e.currentTarget.checked;
                }}
              />
            </label>
            {#each hotkeyRows as item (item.key)}
              <label class="settings-row">
                <span><strong>{t(item.label)}</strong></span>
                <input
                  value={hotkeys[item.key]}
                  maxlength={80}
                  spellcheck={false}
                  oninput={(e) => {
                    if (hotkeys) hotkeys[item.key] = e.currentTarget.value;
                  }}
                />
              </label>
            {/each}
            <button
              class="primary-button"
              onclick={() => {
                if (hotkeys) void change({ hotkeys: { ...hotkeys } });
              }}
            >
              {t("Simpan pintasan")}
            </button>
            <h4>{t("Pintasan aplikasi")}</h4>
            <p>
              {t("Ctrl+K: cari musik. Escape: tutup dialog atau antrean.")}
            </p>
          {/if}

          {#if category === "Discord"}
            <DiscordSettings />
          {/if}

          {#if category === "YouTube Music"}
            <p>
              {t(
                "Opsional: hubungkan akun YouTube Music untuk menyinkronkan Lagu Disukai dan Playlist milikmu ke Sela secara lokal.",
              )}
            </p>
            {#if ytm.connected}
              <div class="backup-box">
                <div class="backup-row">
                  <span>
                    <strong>{ytm.name ?? t("Akun YouTube Music")}</strong>
                    <small>
                      {ytm.handle ? `${ytm.handle}` : t("Terhubung")}
                      {ytm.syncedAt
                        ? ` · ${t("Sinkron terakhir")}: ${new Date(ytm.syncedAt * 1000).toLocaleString()}`
                        : ""}
                    </small>
                  </span>
                </div>
                <div class="settings-actions">
                  <button
                    type="button"
                    onclick={() =>
                      void run(async () => {
                        await invoke("ytm_logout");
                        ytm = {
                          connected: false,
                          name: null,
                          handle: null,
                          avatar: null,
                          syncedAt: null,
                        };
                        notice = t("Akun YouTube Music diputuskan.");
                      })}
                  >
                    {t("Putuskan akun")}
                  </button>
                </div>
              </div>
            {:else}
              <div class="settings-actions">
                <button
                  type="button"
                  class="primary-button"
                  onclick={() =>
                    void run(async () => {
                      await invoke("ytm_open_login");
                      notice = t(
                        "Jendela login YouTube Music dibuka. Selesaikan masuk di sana, lalu jendela akan tertutup otomatis.",
                      );
                    })}
                >
                  {t("Masuk dengan Akun YouTube Music")}
                </button>
              </div>
            {/if}
          {/if}

          {#if category === "Scrobbling"}
            <p>
              {t(
                "Kredensial aplikasi Last.fm dan persetujuan akun diperlukan. Rahasia disimpan terlindungi di perangkat.",
              )}
            </p>
            {#if service}
              <p role="status">
                {service.connected
                  ? t("Terhubung sebagai {name}", { name: service.username ?? "" })
                  : service.authorizing
                    ? t("Menunggu persetujuan di browser")
                    : t(
                        service.configured
                          ? "Belum terhubung"
                          : "Belum dikonfigurasi",
                      )} · {t("{count} pengiriman menunggu", {
                  count: service.pending,
                })}
              </p>
            {/if}
            {#if service?.error}
              <p role="alert">{errorText(service.error)}</p>
            {/if}
            <label class="settings-row">
              <span><strong>{t("Kunci API")}</strong></span>
              <input autocomplete="off" bind:value={apiKey} maxlength={32} />
            </label>
            <label class="settings-row">
              <span><strong>{t("Rahasia API")}</strong></span>
              <input
                type="password"
                autocomplete="new-password"
                bind:value={apiSecret}
                maxlength={32}
              />
            </label>
            <div class="settings-actions">
              <button
                disabled={!/^[a-f\d]{32}$/i.test(apiKey) ||
                  !/^[a-f\d]{32}$/i.test(apiSecret)}
                onclick={() =>
                  void run(async () => {
                    service = await invoke<Lastfm>("lastfm_configure", {
                      apiKey,
                      apiSecret,
                    });
                    apiSecret = "";
                    apiKey = "";
                    notice = t("Tersimpan");
                  })}
              >
                {t("Simpan kredensial")}
              </button>
              <button
                disabled={!service?.configured}
                onclick={() =>
                  void run(async () => {
                    await invoke("lastfm_begin_auth");
                    service = await invoke<Lastfm>("lastfm_state");
                  })}
              >
                {t("Hubungkan Last.fm")}
              </button>
              <button
                disabled={!service?.authorizing}
                onclick={() =>
                  void run(async () => {
                    service = await invoke<Lastfm>("lastfm_complete_auth");
                  })}
              >
                {t("Selesaikan otorisasi")}
              </button>
              <button
                disabled={!service?.connected && !service?.authorizing}
                onclick={() =>
                  void run(async () => {
                    service = await invoke<Lastfm>("lastfm_disconnect");
                  })}
              >
                {t("Putuskan koneksi")}
              </button>
            </div>
          {/if}

          {#if category === "Data & penyimpanan"}
            <h4>{t("Cache")}</h4>
            <p>
              {metrics
                ? t("{size} MB · {count} berkas", {
                    size: (metrics.bytes / 1048576).toFixed(2),
                    count: metrics.files,
                  })
                : t("Memuat…")}
            </p>
            <div class="settings-actions">
              <button
                onclick={() =>
                  void run(async () => {
                    metrics = await invoke("cache_metrics");
                  })}
              >
                {t("Hitung ulang")}
              </button>
              <button
                onclick={() =>
                  void run(async () => {
                    metrics = await invoke("clear_cache");
                    notice = t(
                      "Cache dibersihkan tanpa menghapus playlist atau media aktif.",
                    );
                  })}
              >
                {t("Bersihkan cache")}
              </button>
            </div>

            <h4>{t("Playlist saya")}</h4>
            <div class="settings-actions">
              <button
                onclick={() =>
                  void run(async () => {
                    const json = await invoke<string>("export_playlists");
                    const url = URL.createObjectURL(
                      new Blob([json], { type: "application/json" }),
                    );
                    const link = document.createElement("a");
                    link.href = url;
                    link.download = "sela-playlists.json";
                    link.click();
                    setTimeout(() => URL.revokeObjectURL(url), 1000);
                    notice = t("Playlist diekspor.");
                  })}
              >
                {t("Ekspor playlist")}
              </button>
              <label class="file-button">
                {t("Impor playlist")}
                <input
                  type="file"
                  accept="application/json,.json"
                  onchange={(event) => {
                    const file = event.currentTarget.files?.[0];
                    event.currentTarget.value = "";
                    if (!file) return;
                    void run(async () => {
                      if (file.size > 10 * 1024 * 1024) {
                        throw new Error(t("Berkas terlalu besar (maksimal 10 MB)."));
                      }
                      const result = await invoke<{
                        playlists: number;
                        tracks: number;
                      }>("import_playlists", { json: await file.text() });
                      window.dispatchEvent(new Event("library-changed"));
                      notice = t("{count} playlist dan {tracks} lagu diimpor.", {
                        count: result.playlists,
                        tracks: result.tracks,
                      });
                    });
                  }}
                />
              </label>
            </div>

            {@render backupBlock()}

            <h4>{t("Riwayat")}</h4>
            <button
              class="danger"
              onclick={async () => {
                const ok = await askConfirm({
                  title: t("Hapus riwayat"),
                  message: t(
                    "Hapus semua riwayat dengar? Tindakan ini tidak dapat dibatalkan.",
                  ),
                  confirmLabel: t("Hapus riwayat"),
                  danger: true,
                });
                if (ok) {
                  void run(async () => {
                    await invoke("delete_listening_history", {
                      confirmed: true,
                    });
                    window.dispatchEvent(new Event("history-changed"));
                    notice = t("Riwayat dihapus.");
                  });
                }
              }}
            >
              {t("Hapus riwayat")}
            </button>
          {/if}

          {#if category === "Tentang"}
            <div class="about-hero">
              <SelaIcon size={56} />
              <div>
                <p class="about-brand">Sela</p>
                <p class="about-subtitle">By PGM Community</p>
              </div>
            </div>
            <p>{t("Versi")}: {version || t("Memuat…")}</p>
            <div class="about-update-bar">
              <button
                type="button"
                class="secondary-action-btn"
                onclick={() =>
                  void run(async () => {
                    const res =
                      await invoke<UpdateCheckResult>("check_app_update");
                    if (res.updateAvailable) {
                      onClose();
                      setTimeout(
                        () =>
                          window.dispatchEvent(
                            new CustomEvent("open-update-dialog", {
                              detail: res,
                            }),
                          ),
                        60,
                      );
                    } else {
                      notice = t("Sela sudah menggunakan versi terbaru.");
                    }
                  })}
              >
                {t("Cek pembaruan")}
              </button>
              <button
                type="button"
                class="secondary-action-btn"
                onclick={() => {
                  onClose();
                  setTimeout(
                    () => window.dispatchEvent(new Event("open-whats-new")),
                    60,
                  );
                }}
              >
                {t("Yang baru di v0.4.1")}
              </button>
              {#if desktop}
                <button
                  type="button"
                  class="secondary-action-btn"
                  onclick={() => {
                    onClose();
                    setTimeout(
                      () =>
                        window.dispatchEvent(
                          new Event("open-shortcuts-dialog"),
                        ),
                      60,
                    );
                  }}
                >
                  {t("Pintasan Keyboard (?)")}
                </button>
              {/if}
            </div>
            <h4>{t("Lisensi aplikasi")}</h4>
            <p>GNU General Public License v3.0</p>
            <h4>{t("Pengakuan dependensi")}</h4>
            <ul class="license-list">
              <li>Svelte 5 · MIT</li>
              <li>Tauri · MIT / Apache-2.0</li>
              <li>Vite · MIT</li>
              <li>TypeScript · Apache-2.0</li>
              <li>libmpv / mpv · GPL-2.0-or-later / LGPL-2.1-or-later</li>
              <li>yt-dlp · Unlicense</li>
              <li>FFmpeg · LGPL-2.1-or-later / GPL, build-dependent</li>
              <li>LRCLIB · lyrics provider</li>
              <li>YouTube · media source</li>
              <li>Last.fm · scrobbling service</li>
            </ul>
            <p>
              {t(
                "Komponen runtime memiliki lisensinya sendiri; izin distribusi harus ditinjau sebelum distribusi.",
              )}
            </p>
          {/if}
        </fieldset>
      {/if}
    </section>
  </div>
</dialog>
