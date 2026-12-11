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
  import DiscordSettings from "./DiscordSettings.svelte";
  import SelaIcon from "./SelaIcon.svelte";
  import { platform, type PlaybackState } from "./playback.svelte";
  import { crossfadeStore, setCrossfadeSecs } from "./crossfade.svelte";
  import type { UpdateCheckResult } from "./updateUtils";
  import type { RepeatMode } from "./advance";
  import type { AudioEffects } from "./audioFxTypes";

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
  let ytm = $state<YtmAccountStatus>({
    connected: false,
    name: null,
    handle: null,
    avatar: null,
    syncedAt: null,
  });
  let apiKey = $state("");
  let apiSecret = $state("");
  let audioQuality = $state<"saver" | "standard" | "highest">(
    (localStorage.getItem("sela.audioQuality") as
      | "saver"
      | "standard"
      | "highest"
      | null) ?? "highest",
  );
  let notchSize = $state<"compact" | "expanded">(
    localStorage.getItem("sela.notchPinned") === "1" ? "expanded" : "compact",
  );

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

            {#if desktop}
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
              onclick={() =>
                void run(async () => {
                  await invoke("quit_app");
                })}
            >
              {t("Keluar dari Sela")}
            </button>
          {/if}

          {#if category === "Tampilan"}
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

            <label class="settings-row">
              <span>
                <strong>{t("Animasi")}</strong>
                <small>
                  {t("Preferensi kurangi gerakan sistem selalu dihormati.")}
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
                        [key]: e.currentTarget.value,
                      },
                    })}
                />
              </label>
            {/each}

            <div class="settings-row">
              <span>
                <strong>{t("Reset tema")}</strong>
                <small>
                  {t("Kembalikan warna, blur, dan gaya tampilan ke bawaan Sela.")}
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
                        glow: 8,
                        textSize: 16,
                        animations: true,
                        ambientGlow: false,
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
                      | "highest";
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
                    max={10}
                    step={1}
                    value={crossfadeStore.secs}
                    style={`--range-progress: ${(crossfadeStore.secs / 10) * 100}%`}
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
              onclick={() => {
                if (
                  confirm(
                    t(
                      "Hapus semua riwayat dengar? Tindakan ini tidak dapat dibatalkan.",
                    ),
                  )
                ) {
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
                {t("Yang baru di v0.4.0")}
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
