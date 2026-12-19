<script lang="ts">
  import { errorText, t } from "./i18n.svelte";
  import { generateQrMatrix, qrSvgPath } from "./qrSvg";
  import { showToast } from "./toast.svelte";
  import {
    joinTogetherRoom,
    refreshRemoteStatus,
    sendTogetherChat,
    startTogetherHost,
    startWifiRemote,
    stopTogetherRoom,
    stopWifiRemote,
    togetherStore,
  } from "./togetherStore.svelte";

  let { open, onClose }: { open: boolean; onClose: () => void } = $props();

  let dialogEl = $state<HTMLDialogElement | null>(null);
  let tab = $state<"together" | "remote">("together");
  let displayName = $state(localStorage.getItem("sela-together-name") || "");
  let joinAddress = $state("");
  let joinCode = $state("");
  let chatInput = $state("");
  let busy = $state(false);
  let error = $state("");

  type ReactionId = "flame" | "heart" | "note" | "spark" | "headphones";
  const quickReactions: { id: ReactionId; token: string; label: string }[] = [
    { id: "flame", token: ":flame:", label: "Fire" },
    { id: "heart", token: ":heart:", label: "Love" },
    { id: "note", token: ":note:", label: "Vibe" },
    { id: "spark", token: ":spark:", label: "Nice" },
    { id: "headphones", token: ":headphones:", label: "Hi-Fi" },
  ];

  function parseReaction(text: string): ReactionId | null {
    const clean = text.trim();
    const hit = quickReactions.find((r) => r.token === clean);
    return hit ? hit.id : null;
  }

  $effect(() => {
    if (!dialogEl) return;
    if (open && !dialogEl.open) {
      dialogEl.showModal();
      void refreshRemoteStatus();
    }
    if (!open && dialogEl.open) {
      dialogEl.close();
    }
  });

  const roomQr = $derived.by(() => {
    const uri = togetherStore.room?.shareUri;
    if (!uri) return null;
    const matrix = generateQrMatrix(uri);
    return matrix ? qrSvgPath(matrix) : null;
  });

  const remoteQr = $derived.by(() => {
    const url = togetherStore.remote?.url;
    if (!url) return null;
    const matrix = generateQrMatrix(url);
    return matrix ? qrSvgPath(matrix) : null;
  });

  function saveDisplayName(val: string) {
    displayName = val;
    try {
      localStorage.setItem("sela-together-name", val);
    } catch {
      // ignore
    }
  }

  function handleJoinInput(raw: string) {
    const trimmed = raw.trim();
    const webJoin = trimmed.match(/\/join\/([A-Za-z0-9-]+)/i);
    if (webJoin) {
      joinAddress = "https://sela-party.rifaldi0823666.workers.dev";
      joinCode = webJoin[1].toUpperCase();
      return;
    }
    const match = trimmed.match(/^sela-together:\/\/([^/]+)\/([A-Za-z0-9-]+)$/i);
    if (match) {
      joinAddress = match[1];
      joinCode = match[2].toUpperCase();
    } else {
      joinAddress = raw;
    }
  }

  async function copyText(text: string, label: string) {
    try {
      await navigator.clipboard.writeText(text);
      showToast(label, "info");
    } catch {
      showToast(t("Gagal menyalin ke clipboard"), "error");
    }
  }

  async function onStartHost() {
    busy = true;
    error = "";
    try {
      await startTogetherHost(displayName);
      showToast(t("Room Dengar Bareng aktif! Status Party tampil di Discord."), "info");
    } catch (e) {
      error = errorText(e);
    } finally {
      busy = false;
    }
  }

  async function onJoinRoom(e: SubmitEvent) {
    e.preventDefault();
    busy = true;
    error = "";
    try {
      await joinTogetherRoom(joinAddress, joinCode, displayName);
      showToast(t("Berhasil bergabung ke room Dengar Bareng"), "info");
    } catch (e) {
      error = errorText(e);
    } finally {
      busy = false;
    }
  }

  async function onStopRoom() {
    busy = true;
    error = "";
    try {
      await stopTogetherRoom();
      showToast(t("Sesi Dengar Bareng diakhiri"), "info");
    } catch (e) {
      error = errorText(e);
    } finally {
      busy = false;
    }
  }

  async function onSendChat(e?: SubmitEvent) {
    e?.preventDefault();
    const text = chatInput.trim();
    if (!text) return;
    chatInput = "";
    try {
      await sendTogetherChat(text);
    } catch (err) {
      error = errorText(err);
    }
  }

  async function onSendReaction(token: string) {
    try {
      await sendTogetherChat(token);
    } catch {
      // ignore
    }
  }

  async function onStartRemote() {
    busy = true;
    error = "";
    try {
      await startWifiRemote();
      showToast(t("Remote HP Wi-Fi aktif. Scan QR dari ponselmu!"), "info");
    } catch (e) {
      error = errorText(e);
    } finally {
      busy = false;
    }
  }

  async function onStopRemote() {
    busy = true;
    error = "";
    try {
      await stopWifiRemote();
      showToast(t("Remote HP Wi-Fi dimatikan"), "info");
    } catch (e) {
      error = errorText(e);
    } finally {
      busy = false;
    }
  }
</script>

{#snippet reactionGlyph(id: ReactionId)}
  {#if id === "flame"}
    <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
      <path d="M12 3c.5 4-2.5 5.8-2.5 9a3.5 3.5 0 0 0 7 0c0-2.1-.9-3.8-2-5.2 2.9 1.4 4.5 4.1 4.5 7.2a7 7 0 1 1-14 0c0-4.1 2.9-7.9 7-11Z" />
    </svg>
  {:else if id === "heart"}
    <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
      <path d="M19.5 12.6 12 20l-7.5-7.4a5 5 0 0 1 7.5-6.6 5 5 0 0 1 7.5 6.6Z" />
    </svg>
  {:else if id === "note"}
    <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
      <path d="M9 18V5l12-2v13" />
      <circle cx="6" cy="18" r="3" />
      <circle cx="18" cy="16" r="3" />
    </svg>
  {:else if id === "spark"}
    <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
      <path d="M12 3 14.4 9.6 21 12l-6.6 2.4L12 21l-2.4-6.6L3 12l6.6-2.4L12 3Z" />
    </svg>
  {:else}
    <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
      <path d="M3 18v-6a9 9 0 0 1 18 0v6" />
      <path d="M21 19a2 2 0 0 1-2 2h-1a2 2 0 0 1-2-2v-3a2 2 0 0 1 2-2h3Z" />
      <path d="M3 19a2 2 0 0 0 2 2h1a2 2 0 0 0 2-2v-3a2 2 0 0 0-2-2H3Z" />
    </svg>
  {/if}
{/snippet}

<dialog
  bind:this={dialogEl}
  class="together-dialog"
  aria-label={t("Dengar Bareng & Remote HP")}
  oncancel={(e) => {
    e.preventDefault();
    onClose();
  }}
  onclick={(e) => {
    if (e.target === dialogEl) onClose();
  }}
>
  <div class="together-panel">
    <header class="together-head">
      <div class="together-head-copy">
        <div class="together-head-title-row">
          <span class="together-head-icon" aria-hidden="true">
            <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round">
              <path d="M16 21v-2a4 4 0 0 0-4-4H6a4 4 0 0 0-4 4v2" />
              <circle cx="9" cy="7" r="3.5" />
              <path d="M22 21v-2a4 4 0 0 0-3-3.87" />
              <path d="M16 3.13a3.5 3.5 0 0 1 0 6.75" />
            </svg>
          </span>
          <h2>{t("Dengar Bareng & Remote")}</h2>
        </div>
        <p class="together-sub">
          {t("Sinkronkan musik real-time bersama teman (terintegrasi Discord Party) atau kontrol Sela dari HP.")}
        </p>
      </div>
      <button
        type="button"
        class="together-close-btn"
        aria-label={t("Tutup")}
        onclick={onClose}
      >
        <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" aria-hidden="true">
          <path d="M18 6 6 18M6 6l12 12" />
        </svg>
      </button>
    </header>

    <div class="together-tabs" role="tablist">
      <span
        class={`together-tab-glider ${tab === "remote" ? "is-right" : ""}`}
        aria-hidden="true"
      ></span>
      <button
        type="button"
        role="tab"
        aria-selected={tab === "together"}
        class={`together-tab ${tab === "together" ? "active" : ""}`}
        onclick={() => {
          tab = "together";
          error = "";
        }}
      >
        <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
          <path d="M16 21v-2a4 4 0 0 0-4-4H6a4 4 0 0 0-4 4v2" />
          <circle cx="9" cy="7" r="3.5" />
          <path d="M22 21v-2a4 4 0 0 0-3-3.87" />
        </svg>
        <span>{t("Dengar Bareng")}</span>
        {#if togetherStore.room}
          <span class="together-live-dot" aria-hidden="true"></span>
        {/if}
      </button>
      <button
        type="button"
        role="tab"
        aria-selected={tab === "remote"}
        class={`together-tab ${tab === "remote" ? "active" : ""}`}
        onclick={() => {
          tab = "remote";
          error = "";
        }}
      >
        <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
          <rect x="6" y="2.5" width="12" height="19" rx="2.5" />
          <path d="M11 18h2" />
        </svg>
        <span>{t("Remote HP (Wi-Fi)")}</span>
        {#if togetherStore.remote}
          <span class="together-live-dot" aria-hidden="true"></span>
        {/if}
      </button>
    </div>

    {#if error || togetherStore.syncError}
      <p class="together-error" role="alert">
        {error || errorText(togetherStore.syncError)}
      </p>
    {/if}

    {#if tab === "together"}
      {#if !togetherStore.room}
        <div class="together-grid">
          <section class="together-card">
            <div class="together-card-head">
              <span class="together-card-icon" aria-hidden="true">
                <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round">
                  <path d="M4.9 19.1C1 15.2 1 8.8 4.9 4.9M7.8 16.2c-2.3-2.3-2.3-6.1 0-8.5M19.1 4.9c3.9 3.9 3.9 10.3 0 14.2M16.2 7.8c2.3 2.3 2.3 6.1 0 8.5" />
                  <circle cx="12" cy="12" r="2" />
                </svg>
              </span>
              <h3>{t("Buat Room Baru")}</h3>
            </div>
            <p class="together-hint">
              {t("Lagu, play/pause, dan detik pemutaranmu akan tersinkron ke semua teman di room & tampil sebagai Discord Party.")}
            </p>
            <label class="together-field">
              <span>{t("Nama tampilan")}</span>
              <input
                type="text"
                maxlength="32"
                placeholder={t("Contoh: Ferdy")}
                value={displayName}
                oninput={(e) => saveDisplayName((e.currentTarget as HTMLInputElement).value)}
              />
            </label>
            <button
              type="button"
              class="together-btn-primary together-action-btn"
              disabled={busy}
              onclick={() => void onStartHost()}
            >
              {busy ? t("Menyiapkan room…") : t("Mulai Room Dengar Bareng")}
            </button>
          </section>

          <form class="together-card" onsubmit={(e) => void onJoinRoom(e)}>
            <div class="together-card-head">
              <span class="together-card-icon" aria-hidden="true">
                <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round">
                  <path d="M10 13a5 5 0 0 0 7.54.54l3-3a5 5 0 0 0-7.07-7.07l-1.72 1.71" />
                  <path d="M14 11a5 5 0 0 0-7.54-.54l-3 3a5 5 0 0 0 7.07 7.07l1.71-1.71" />
                </svg>
              </span>
              <h3>{t("Gabung ke Room")}</h3>
            </div>
            <p class="together-hint">
              {t("Tempel link undangan (sela-party.rifaldi0823666.workers.dev/join/…) atau cukup masukkan kode room.")}
            </p>
            <label class="together-field">
              <span>{t("Link undangan / Alamat Host")}</span>
              <input
                type="text"
                placeholder="https://sela-party.rifaldi0823666.workers.dev/join/SELA-XXXX"
                value={joinAddress}
                oninput={(e) => handleJoinInput((e.currentTarget as HTMLInputElement).value)}
                required
              />
            </label>
            <div class="together-row-2">
              <label class="together-field">
                <span>{t("Kode Room")}</span>
                <input
                  type="text"
                  placeholder="SELA-XXXX"
                  bind:value={joinCode}
                />
              </label>
              <label class="together-field">
                <span>{t("Namamu")}</span>
                <input
                  type="text"
                  maxlength="32"
                  placeholder={t("Teman Sela")}
                  value={displayName}
                  oninput={(e) => saveDisplayName((e.currentTarget as HTMLInputElement).value)}
                />
              </label>
            </div>
            <button
              type="submit"
              class="together-btn-secondary together-action-btn"
              disabled={busy || !joinAddress.trim()}
            >
              {busy ? t("Menghubungkan…") : t("Gabung Room")}
            </button>
          </form>
        </div>
      {:else}
        {@const room = togetherStore.room}
        <div class="together-active">
          <div class="together-active-top">
            <div class="together-room-meta">
              <div class="together-badges">
                <span class="together-role-badge">
                  <span class="together-live-dot" aria-hidden="true"></span>
                  {room.role === "host" ? t("HOST") : t("TERHUBUNG")}
                </span>
                <span class="together-code-badge">{room.roomCode}</span>
                <span class="together-discord-pill">
                  <svg width="13" height="13" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true">
                    <path d="M19.7 5.1a18 18 0 0 0-4.4-1.4l-.6 1.2a16 16 0 0 0-5.4 0l-.6-1.2a18 18 0 0 0-4.4 1.4C1.5 9.3.8 13.4 1.2 17.5a18 18 0 0 0 5.4 2.8l1.1-1.8-1.7-.8.4-.3a13 13 0 0 0 11.2 0l.4.3-1.7.8 1.1 1.8a18 18 0 0 0 5.4-2.8c.5-4.8-.8-8.8-3.1-12.4ZM8.5 15.1c-1 0-1.8-.9-1.8-2s.8-2 1.8-2 1.8.9 1.8 2-.8 2-1.8 2Zm7 0c-1 0-1.8-.9-1.8-2s.8-2 1.8-2 1.8.9 1.8 2-.8 2-1.8 2Z" />
                  </svg>
                  Discord Party ({room.listeners.length}/16)
                </span>
              </div>
              <p class="together-uri-line">{room.shareUri}</p>
              <div class="together-copy-row">
                <button
                  type="button"
                  class="together-btn-primary"
                  onclick={() =>
                    void copyText(
                      room.inviteText,
                      t("Undangan Discord disalin! Tempel ke chat temanmu."),
                    )}
                >
                  <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                    <rect x="9" y="9" width="13" height="13" rx="2" />
                    <path d="M5 15H4a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h9a2 2 0 0 1 2 2v1" />
                  </svg>
                  <span>{t("Salin Undangan Discord")}</span>
                </button>
                <button
                  type="button"
                  class="together-btn-secondary"
                  onclick={() =>
                    void copyText(room.shareUri, t("Link room disalin"))}
                >
                  {t("Salin Link")}
                </button>
                <button
                  type="button"
                  class="danger-btn"
                  disabled={busy}
                  onclick={() => void onStopRoom()}
                >
                  {room.role === "host" ? t("Akhiri Room") : t("Keluar")}
                </button>
              </div>
            </div>

            {#if roomQr}
              <div class="together-qr-box" title={room.shareUri}>
                <svg
                  viewBox={`0 0 ${roomQr.size} ${roomQr.size}`}
                  aria-label="QR Code"
                >
                  <rect width={roomQr.size} height={roomQr.size} fill="#ffffff" />
                  <path d={roomQr.path} fill="#0e1015" />
                </svg>
              </div>
            {/if}
          </div>

          <div class="together-listeners">
            <span class="together-section-label">
              {t("Pendengar ({count})", { count: room.listeners.length })}
            </span>
            <div class="together-listener-chips">
              {#each room.listeners as listener (listener)}
                <span class="together-listener-chip">
                  <span class="together-listener-dot" aria-hidden="true"></span>
                  {listener}
                </span>
              {/each}
            </div>
          </div>

          <div class="together-chat">
            <div class="together-chat-head">
              <span class="together-section-label">{t("Obrolan & Reaksi")}</span>
              <div class="together-reactions">
                {#each quickReactions as r (r.id)}
                  <button
                    type="button"
                    class="together-react-btn"
                    title={r.label}
                    aria-label={r.label}
                    onclick={() => void onSendReaction(r.token)}
                  >
                    {@render reactionGlyph(r.id)}
                  </button>
                {/each}
              </div>
            </div>
            <div class="together-chat-list">
              {#if room.messages.length === 0}
                <p class="together-chat-empty">
                  {t("Kirim reaksi atau pesan singkat ke teman di room ini.")}
                </p>
              {:else}
                {#each room.messages as msg (`${msg.tsMs}-${msg.sender}`)}
                  {@const glyph = parseReaction(msg.text)}
                  <div class="together-chat-item">
                    <strong>{msg.sender}</strong>
                    {#if glyph}
                      <span class="together-chat-reaction-chip">
                        {@render reactionGlyph(glyph)}
                      </span>
                    {:else}
                      <span>{msg.text}</span>
                    {/if}
                  </div>
                {/each}
              {/if}
            </div>
            <form class="together-chat-form" onsubmit={(e) => void onSendChat(e)}>
              <input
                type="text"
                maxlength="180"
                placeholder={t("Tulis pesan ke room…")}
                bind:value={chatInput}
              />
              <button
                type="submit"
                class="together-btn-secondary"
                disabled={!chatInput.trim()}
              >
                {t("Kirim")}
              </button>
            </form>
          </div>
        </div>
      {/if}
    {:else}
      <div class="together-remote-view">
        {#if !togetherStore.remote}
          <div class="together-card together-remote-idle">
            <div class="together-card-head">
              <span class="together-card-icon" aria-hidden="true">
                <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round">
                  <rect x="6" y="2.5" width="12" height="19" rx="2.5" />
                  <path d="M11 18h2" />
                </svg>
              </span>
              <h3>{t("Kontrol Sela Desktop dari Ponsel")}</h3>
            </div>
            <p class="together-hint">
              {t("Tidak perlu install aplikasi tambahan. Cukup scan QR Code dari kamera HP yang terhubung ke Wi-Fi yang sama untuk Play/Pause, Next/Prev, Seek, dan atur Volume.")}
            </p>
            <button
              type="button"
              class="together-btn-primary together-action-btn"
              disabled={busy}
              onclick={() => void onStartRemote()}
            >
              {busy ? t("Mengaktifkan Remote…") : t("Aktifkan Remote HP Wi-Fi")}
            </button>
          </div>
        {:else}
          {@const remote = togetherStore.remote}
          <div class="together-remote-active">
            {#if remoteQr}
              <div class="together-qr-box large" title={remote.url}>
                <svg
                  viewBox={`0 0 ${remoteQr.size} ${remoteQr.size}`}
                  aria-label="Remote QR Code"
                >
                  <rect width={remoteQr.size} height={remoteQr.size} fill="#ffffff" />
                  <path d={remoteQr.path} fill="#0e1015" />
                </svg>
              </div>
            {/if}
            <div class="together-remote-info">
              <div class="together-badges">
                <span class="together-role-badge">
                  <span class="together-live-dot" aria-hidden="true"></span>
                  {t("WI-FI REMOTE AKTIF")}
                </span>
                <span class="together-code-badge">PIN: {remote.pin}</span>
              </div>
              <p class="together-hint">
                {t("Scan QR di samping dengan kamera HP atau buka alamat berikut di browser ponsel (Wi-Fi yang sama):")}
              </p>
              <code class="together-remote-url">{remote.url}</code>
              <div class="together-copy-row">
                <button
                  type="button"
                  class="together-btn-primary"
                  onclick={() =>
                    void copyText(remote.url, t("URL Remote HP disalin"))}
                >
                  {t("Salin URL")}
                </button>
                <button
                  type="button"
                  class="danger-btn"
                  disabled={busy}
                  onclick={() => void onStopRemote()}
                >
                  {t("Matikan Remote")}
                </button>
              </div>
            </div>
          </div>
        {/if}
      </div>
    {/if}
  </div>
</dialog>
