<script lang="ts">
  import { onMount } from "svelte";
  import { invoke } from "@tauri-apps/api/core";
  import { listen } from "@tauri-apps/api/event";
  import { errorText, t } from "./i18n.svelte";
  import { platform } from "./playback.svelte";
  import { discoveryStore } from "./genreDiscovery.svelte";
  import { showToast } from "./toast.svelte";

  type YtmAccountStatus = {
    connected: boolean;
    name: string | null;
    handle: string | null;
    avatar: string | null;
    syncedAt: number | null;
  };

  type YtmSyncSummary = {
    likedSynced: number;
    playlistsSynced: number;
    tracksSynced: number;
  };

  let ready = $state(false);
  let isAndroid = $state(false);
  let open = $state(false);
  let busy = $state(false);
  let autoSyncing = $state(false);
  let showCookieImport = $state(false);
  let cookieInput = $state("");
  let avatarBroken = $state(false);
  let status = $state<YtmAccountStatus>({
    connected: false,
    name: null,
    handle: null,
    avatar: null,
    syncedAt: null,
  });
  let wrapEl = $state<HTMLDivElement | null>(null);
  let loginPollTimer: ReturnType<typeof setInterval> | null = null;

  function stopLoginPoll() {
    if (loginPollTimer !== null) {
      clearInterval(loginPollTimer);
      loginPollTimer = null;
    }
  }

  async function refreshStatus(notifyIfConnected = false) {
    try {
      const wasConnected = status.connected;
      const prevAvatar = status.avatar;
      const next = await invoke<YtmAccountStatus>("ytm_status");
      if (next.avatar !== prevAvatar) avatarBroken = false;
      status = next;
      if (next.connected && !wasConnected) {
        stopLoginPoll();
        window.dispatchEvent(new Event("sela-refresh-home"));
        if (notifyIfConnected) {
          showToast(
            t("Terhubung ke YouTube Music — rekomendasi disesuaikan dengan akunmu!"),
          );
        }
      }
    } catch {
      // ignore on unsupported platforms
    }
  }

  onMount(() => {
    let alive = true;
    let unlistenAuth: (() => void) | null = null;
    let unlistenSync: (() => void) | null = null;

    void platform
      .then((value) => {
        if (!alive) return;
        isAndroid = value === "android";
        ready = true;
        void refreshStatus(false);
        void listen<boolean>("ytm-auth-changed", (event) => {
          if (!alive) return;
          if (event.payload) autoSyncing = true;
          void refreshStatus(Boolean(event.payload));
        })
          .then((fn) => {
            if (alive) unlistenAuth = fn;
            else fn();
          })
          .catch(() => {});
        void listen<YtmSyncSummary>("ytm-library-synced", () => {
          if (!alive) return;
          autoSyncing = false;
          void refreshStatus(false);
          window.dispatchEvent(new Event("library-changed"));
          window.dispatchEvent(new Event("feedback-changed"));
          window.dispatchEvent(new Event("sela-refresh-home"));
        })
          .then((fn) => {
            if (alive) unlistenSync = fn;
            else fn();
          })
          .catch(() => {});
      })
      .catch(() => {});

    const onWindowFocus = () => {
      if (ready) void refreshStatus(true);
    };
    const onPointerDown = (event: MouseEvent) => {
      if (!open) return;
      if (wrapEl && !wrapEl.contains(event.target as Node)) {
        open = false;
      }
    };
    const onKeyDown = (event: KeyboardEvent) => {
      if (open && event.key === "Escape") {
        event.stopPropagation();
        open = false;
      }
    };
    window.addEventListener("focus", onWindowFocus);
    window.addEventListener("mousedown", onPointerDown);
    window.addEventListener("keydown", onKeyDown);

    return () => {
      alive = false;
      stopLoginPoll();
      unlistenAuth?.();
      unlistenSync?.();
      window.removeEventListener("focus", onWindowFocus);
      window.removeEventListener("mousedown", onPointerDown);
      window.removeEventListener("keydown", onKeyDown);
    };
  });

  async function login() {
    busy = true;
    try {
      open = false;
      if (!isAndroid) {
        showToast(t("Selesaikan masuk di jendela YouTube Music…"));
      }
      await invoke("ytm_open_login");
      await refreshStatus(true);
      if (!isAndroid) {
        stopLoginPoll();
        let ticks = 0;
        loginPollTimer = setInterval(() => {
          ticks += 1;
          void refreshStatus(true);
          if (ticks >= 90) stopLoginPoll();
        }, 1500);
      }
    } catch (e) {
      showToast(errorText(e));
    } finally {
      busy = false;
    }
  }

  async function loginWithCookie() {
    const raw = cookieInput.trim();
    if (!raw) return;
    busy = true;
    try {
      status = await invoke<YtmAccountStatus>("ytm_sign_in_cookie", {
        rawCookie: raw,
      });
      cookieInput = "";
      showCookieImport = false;
      open = false;
    } catch (e) {
      showToast(errorText(e));
    } finally {
      busy = false;
    }
  }

  async function logout() {
    busy = true;
    try {
      await invoke("ytm_logout");
      status = {
        connected: false,
        name: null,
        handle: null,
        avatar: null,
        syncedAt: null,
      };
      discoveryStore.ytmAccount = null;
      autoSyncing = false;
      open = false;
      window.dispatchEvent(new Event("sela-refresh-home"));
      showToast(t("Keluar dari akun YouTube Music."));
    } catch (e) {
      showToast(errorText(e));
    } finally {
      busy = false;
    }
  }

  async function switchAccount() {
    busy = true;
    try {
      await invoke("ytm_logout");
      status = {
        connected: false,
        name: null,
        handle: null,
        avatar: null,
        syncedAt: null,
      };
      discoveryStore.ytmAccount = null;
      autoSyncing = false;
      open = false;
      window.dispatchEvent(new Event("sela-refresh-home"));
      if (!isAndroid) {
        showToast(t("Selesaikan masuk dengan akun baru di jendela Google…"));
      }
      await invoke("ytm_open_login");
      await refreshStatus(true);
      if (!isAndroid) {
        stopLoginPoll();
        let ticks = 0;
        loginPollTimer = setInterval(() => {
          ticks += 1;
          void refreshStatus(true);
          if (ticks >= 90) stopLoginPoll();
        }, 1500);
      }
    } catch (e) {
      showToast(errorText(e));
    } finally {
      busy = false;
    }
  }

  const initial = $derived(
    (status.name?.trim().charAt(0) || "Y").toUpperCase(),
  );
</script>

{#if ready}
  <div class="account-menu-wrap" bind:this={wrapEl}>
    <button
      type="button"
      class={`account-avatar-btn ${status.connected ? "is-connected" : ""}`}
      aria-label={status.connected
        ? t("Akun YouTube Music: {name}", { name: status.name ?? "YouTube Music" })
        : t("Masuk ke YouTube Music")}
      title={status.connected
        ? `${status.name ?? "YouTube Music"} · ${t("Algoritma YT Music aktif")}`
        : t("Masuk ke YouTube Music")}
      aria-expanded={open}
      aria-haspopup="dialog"
      onclick={() => {
        open = !open;
        if (open) void refreshStatus(false);
      }}
    >
      {#if status.connected && status.avatar && !avatarBroken}
        <img
          src={status.avatar}
          alt=""
          referrerpolicy="no-referrer"
          class="account-avatar-img"
          onerror={() => (avatarBroken = true)}
        />
      {:else if status.connected}
        <span class="account-avatar-initial">{initial}</span>
      {:else}
        <svg
          width="16"
          height="16"
          viewBox="0 0 24 24"
          fill="none"
          stroke="currentColor"
          stroke-width="1.9"
          stroke-linecap="round"
          stroke-linejoin="round"
          aria-hidden="true"
        >
          <circle cx="12" cy="8.5" r="4" />
          <path d="M4.5 20a7.5 7.5 0 0 1 15 0" />
        </svg>
      {/if}
      {#if status.connected}
        <span class="account-status-dot" aria-hidden="true"></span>
      {/if}
    </button>

    {#if open}
      <div
        class="account-popover"
        role="dialog"
        aria-label={t("Akun YouTube Music")}
      >
        {#if status.connected}
          <div class="account-popover-header">
            <div class="account-popover-avatar-ring">
              {#if status.avatar && !avatarBroken}
                <img
                  src={status.avatar}
                  alt=""
                  referrerpolicy="no-referrer"
                  class="account-popover-avatar"
                  onerror={() => (avatarBroken = true)}
                />
              {:else}
                <div class="account-popover-avatar is-fallback">{initial}</div>
              {/if}
              <span class="account-popover-online-dot" aria-hidden="true"></span>
            </div>
            <div class="account-popover-identity">
              <strong>{status.name ?? t("Akun YouTube Music")}</strong>
              {#if status.handle}
                <span>{status.handle}</span>
              {/if}
              <span class="account-sync-pill" class:is-syncing={autoSyncing}>
                <i aria-hidden="true"></i>
                {autoSyncing
                  ? t("Sedang menyinkronkan Lagu Disukai & Playlist di latar belakang…")
                  : status.syncedAt
                    ? t("Tersinkron otomatis · {time}", {
                        time: new Date(status.syncedAt * 1000).toLocaleTimeString([], {
                          hour: "2-digit",
                          minute: "2-digit",
                        }),
                      })
                    : t("Lagu Disukai & Playlist tersinkron otomatis.")}
              </span>
            </div>
          </div>

          <div class="account-popover-divider" aria-hidden="true"></div>

          <div class="account-popover-actions">
            <button
              type="button"
              class="account-menu-row"
              disabled={busy}
              onclick={() => void switchAccount()}
            >
              <span class="account-row-icon" aria-hidden="true">
                <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                  <path d="M16 21v-2a4 4 0 0 0-4-4H6a4 4 0 0 0-4 4v2" />
                  <circle cx="9" cy="7" r="4" />
                  <path d="M19 8v6M22 11h-6" />
                </svg>
              </span>
              <span class="account-row-label">{t("Ganti akun Google")}</span>
              <svg class="account-row-chevron" width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                <path d="m9 18 6-6-6-6" />
              </svg>
            </button>
            <button
              type="button"
              class="account-menu-row account-logout-btn"
              disabled={busy}
              onclick={() => void logout()}
            >
              <span class="account-row-icon" aria-hidden="true">
                <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                  <path d="M9 21H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h4" />
                  <polyline points="16 17 21 12 16 7" />
                  <line x1="21" y1="12" x2="9" y2="12" />
                </svg>
              </span>
              <span class="account-row-label">{t("Keluar dari akun")}</span>
            </button>
          </div>
        {:else}
          <div class="account-popover-guest">
            <div class="account-guest-hero">
              <div class="account-ytm-emblem" aria-hidden="true">
                <svg width="20" height="20" viewBox="0 0 24 24" fill="none">
                  <circle cx="12" cy="12" r="10" fill="#FF0033" />
                  <circle cx="12" cy="12" r="6.6" stroke="#FFFFFF" stroke-width="1.35" opacity="0.92" />
                  <path d="M10.2 8.9 15.6 12l-5.4 3.1V8.9Z" fill="#FFFFFF" />
                </svg>
              </div>
              <div class="account-guest-title">
                <strong>YouTube Music</strong>
                <span>{t("Hubungkan akun untuk pengalaman penuh")}</span>
              </div>
            </div>

            <ul class="account-perks">
              <li>
                <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                  <path d="M12 3l1.6 3.8L17.5 8.5l-3.9 1.6L12 14l-1.6-3.9-3.9-1.6 3.9-1.7L12 3Z" />
                </svg>
                <span>{t("FYP, Quick Picks & Dengarkan Lagi sesuai akunmu")}</span>
              </li>
              <li>
                <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                  <path d="M18.178 8c5.096 0 5.096 8 0 8-5.095 0-7.133-8-12.739-8-4.585 0-4.585 8 0 8 5.606 0 7.644-8 12.74-8Z" />
                </svg>
                <span>{t("Autoplay & Radio mengikuti algoritma YT Music")}</span>
              </li>
              <li>
                <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                  <path d="M19 14c1.49-1.46 3-3.21 3-5.5A5.5 5.5 0 0 0 16.5 3c-1.76 0-3 .5-4.5 2-1.5-1.5-2.74-2-4.5-2A5.5 5.5 0 0 0 2 8.5c0 2.3 1.5 4.05 3 5.5l7 7Z" />
                </svg>
                <span>{t("Sinkronisasi dua arah Lagu Disukai & Playlist")}</span>
              </li>
            </ul>

            <button
              type="button"
              class="google-signin-btn"
              disabled={busy}
              onclick={() => void login()}
            >
              <svg width="18" height="18" viewBox="0 0 24 24" aria-hidden="true">
                <path fill="#4285F4" d="M22.56 12.25c0-.78-.07-1.53-.2-2.25H12v4.26h5.92c-.26 1.37-1.04 2.53-2.21 3.31v2.77h3.57c2.08-1.92 3.28-4.74 3.28-8.09Z" />
                <path fill="#34A853" d="M12 23c2.97 0 5.46-.98 7.28-2.66l-3.57-2.77c-.98.66-2.23 1.06-3.71 1.06-2.86 0-5.29-1.93-6.16-4.53H2.18v2.84C3.99 20.53 7.7 23 12 23Z" />
                <path fill="#FBBC05" d="M5.84 14.09c-.22-.66-.35-1.36-.35-2.09s.13-1.43.35-2.09V7.07H2.18C1.43 8.55 1 10.22 1 12s.43 3.45 1.18 4.93l3.66-2.84Z" />
                <path fill="#EA4335" d="M12 5.38c1.62 0 3.06.56 4.21 1.64l3.15-3.15C17.45 2.09 14.97 1 12 1 7.7 1 3.99 3.47 2.18 7.07l3.66 2.84c.87-2.6 3.3-4.53 6.16-4.53Z" />
              </svg>
              <span>{busy ? t("Membuka Google…") : t("Lanjutkan dengan Google")}</span>
            </button>

            <div class="account-guest-footer">
              <span class="account-privacy-line">
                <svg width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                  <rect x="4" y="11" width="16" height="10" rx="2" />
                  <path d="M8 11V7a4 4 0 0 1 8 0v4" />
                </svg>
                {t("Login resmi Google · Kata sandi tidak disimpan Sela")}
              </span>
              <button
                type="button"
                class="account-alt-toggle"
                onclick={() => (showCookieImport = !showCookieImport)}
              >
                {showCookieImport
                  ? t("Tutup koneksi manual")
                  : t("Hubungkan via sesi browser")}
              </button>
            </div>

            {#if showCookieImport}
              <div class="account-cookie-box">
                <p>
                  {t(
                    "Buka YouTube Music di browser default yang sudah login, lalu tempel header Cookie untuk masuk tanpa mengetik kata sandi.",
                  )}
                </p>
                <button
                  type="button"
                  disabled={busy}
                  onclick={() =>
                    void invoke("open_external_url", {
                      url: "https://music.youtube.com/",
                    }).catch((e) => showToast(errorText(e)))}
                >
                  {t("Buka YouTube Music di Browser")}
                </button>
                <input
                  type="password"
                  autocomplete="off"
                  placeholder={t("Tempel header Cookie…")}
                  bind:value={cookieInput}
                />
                <button
                  type="button"
                  class="primary-button"
                  disabled={busy || !cookieInput.trim()}
                  onclick={() => void loginWithCookie()}
                >
                  {busy ? t("Memverifikasi…") : t("Hubungkan Akun")}
                </button>
              </div>
            {/if}
          </div>
        {/if}
      </div>
    {/if}
  </div>
{/if}
