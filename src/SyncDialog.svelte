<script lang="ts">
  import { invoke } from "@tauri-apps/api/core";
  import { errorText, t } from "./i18n.svelte";
  import { generateQrMatrix, qrSvgPath } from "./qrSvg";

  type SyncHostInfo = {
    address: string;
    pin: string;
    uri: string;
    playlistCount: number;
    likedCount: number;
  };

  type SyncImportSummary = {
    playlistsAdded: number;
    tracksAdded: number;
    likesMerged: number;
    region: string;
  };

  let { open, onClose }: { open: boolean; onClose: () => void } = $props();

  let dialogEl = $state<HTMLDialogElement | null>(null);
  let fileInputEl = $state<HTMLInputElement | null>(null);
  let tab = $state<"send" | "receive">("send");
  let host = $state<SyncHostInfo | null>(null);
  let busy = $state(false);
  let addressInput = $state("");
  let pinInput = $state("");
  let status = $state("");
  let error = $state("");

  $effect(() => {
    if (!dialogEl) return;
    if (open && !dialogEl.open) dialogEl.showModal();
    if (!open && dialogEl.open) dialogEl.close();
  });

  $effect(() => {
    if (!open) {
      if (host) {
        void invoke("sync_stop_host").catch(() => {});
        host = null;
      }
      status = "";
      error = "";
    }
  });

  const qr = $derived.by(() => {
    if (!host) return null;
    const matrix = generateQrMatrix(host.uri);
    return matrix ? qrSvgPath(matrix) : null;
  });

  async function startHost() {
    busy = true;
    error = "";
    status = "";
    try {
      host = await invoke<SyncHostInfo>("sync_start_host");
    } catch (e) {
      error = errorText(e);
    } finally {
      busy = false;
    }
  }

  async function stopHost() {
    try {
      await invoke("sync_stop_host");
    } finally {
      host = null;
    }
  }

  function applyUriOrAddress(raw: string) {
    const trimmed = raw.trim();
    const match = trimmed.match(/^sela-sync:\/\/([^/]+)\/(\d{6})$/i);
    if (match) {
      addressInput = match[1];
      pinInput = match[2];
    } else {
      addressInput = raw;
    }
  }

  async function pullFromDevice(e: SubmitEvent) {
    e.preventDefault();
    busy = true;
    error = "";
    status = "";
    try {
      const summary = await invoke<SyncImportSummary>("sync_pull_from_host", {
        address: addressInput.trim(),
        pin: pinInput.trim(),
      });
      status = t(
        "Sinkronisasi selesai: +{playlists} playlist, +{tracks} lagu, +{likes} lagu disukai.",
        {
          playlists: summary.playlistsAdded,
          tracks: summary.tracksAdded,
          likes: summary.likesMerged,
        },
      );
      window.dispatchEvent(new Event("library-changed"));
      window.dispatchEvent(new Event("feedback-changed"));
      window.dispatchEvent(new Event("preferences-changed"));
    } catch (e) {
      error = errorText(e);
    } finally {
      busy = false;
    }
  }

  async function exportJsonFile() {
    busy = true;
    error = "";
    try {
      const raw = await invoke<string>("sync_export_json");
      const bytes = new TextEncoder().encode(raw);
      let binary = "";
      for (let i = 0; i < bytes.length; i += 1) {
        binary += String.fromCharCode(bytes[i]);
      }
      const sharedNatively = await invoke<boolean>("share_file", {
        filename: "sela-sync-backup.json",
        mimeType: "application/json",
        base64Data: btoa(binary),
      }).catch(() => false);
      if (sharedNatively) {
        status = t("Menu berbagi file cadangan dibuka.");
        return;
      }
      const blob = new Blob([raw], { type: "application/json" });
      const url = URL.createObjectURL(blob);
      const a = document.createElement("a");
      a.href = url;
      a.download = "sela-sync-backup.json";
      a.click();
      URL.revokeObjectURL(url);
      status = t("File cadangan sinkronisasi (.json) berhasil diunduh.");
    } catch (e) {
      error = errorText(e);
    } finally {
      busy = false;
    }
  }

  async function importJsonFile(file: File) {
    busy = true;
    error = "";
    try {
      const json = await file.text();
      const summary = await invoke<SyncImportSummary>("sync_import_json", {
        json,
      });
      status = t(
        "Impor selesai: +{playlists} playlist, +{tracks} lagu, +{likes} lagu disukai.",
        {
          playlists: summary.playlistsAdded,
          tracks: summary.tracksAdded,
          likes: summary.likesMerged,
        },
      );
      window.dispatchEvent(new Event("library-changed"));
      window.dispatchEvent(new Event("feedback-changed"));
      window.dispatchEvent(new Event("preferences-changed"));
    } catch (e) {
      error = errorText(e);
    } finally {
      busy = false;
    }
  }
</script>

<dialog
  bind:this={dialogEl}
  class="sync-dialog"
  aria-labelledby="sync-dialog-title"
  onclose={onClose}
  oncancel={(e) => {
    e.preventDefault();
    onClose();
  }}
>
  <div class="sync-dialog-head">
    <div>
      <h2 id="sync-dialog-title">{t("Sinkronisasi Desktop ↔ Android")}</h2>
      <p>
        {t(
          "Pindahkan playlist, lagu yang disukai, genre, dan server negara langsung lewat Wi-Fi lokal tanpa akun cloud.",
        )}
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

  <div class="sync-tabs" role="tablist">
    <button
      type="button"
      role="tab"
      aria-selected={tab === "send"}
      class={tab === "send" ? "is-active" : undefined}
      onclick={() => (tab = "send")}
    >
      {t("Kirim dari perangkat ini")}
    </button>
    <button
      type="button"
      role="tab"
      aria-selected={tab === "receive"}
      class={tab === "receive" ? "is-active" : undefined}
      onclick={() => (tab = "receive")}
    >
      {t("Terima dari perangkat lain")}
    </button>
  </div>

  {#if tab === "send"}
    <div class="sync-pane">
      {#if !host}
        <div class="sync-start-card">
          <p>
            {t(
              "Pastikan Desktop dan Android terhubung di jaringan Wi-Fi yang sama, lalu aktifkan server sementara selama 5 menit.",
            )}
          </p>
          <div class="sync-btn-row">
            <button
              type="button"
              class="primary-button"
              disabled={busy}
              onclick={() => void startHost()}
            >
              {busy ? t("Menyiapkan…") : t("Aktifkan Sinkronisasi Wi-Fi")}
            </button>
            <button
              type="button"
              class="secondary-action-btn"
              disabled={busy}
              onclick={() => void exportJsonFile()}
            >
              {t("Ekspor File JSON")}
            </button>
          </div>
        </div>
      {:else}
        <div class="sync-host-live">
          {#if qr}
            <div class="sync-qr-box" aria-label={t("Kode QR sinkronisasi")}>
              <svg
                viewBox={`0 0 ${qr.size} ${qr.size}`}
                shape-rendering="crispEdges"
              >
                <rect width={qr.size} height={qr.size} fill="#FFFFFF" />
                <path d={qr.path} fill="#0D0E11" />
              </svg>
            </div>
          {/if}
          <div class="sync-host-details">
            <span class="sync-live-pill">
              {t("Aktif di Wi-Fi Lokal · 5 mnt")}
            </span>
            <div class="sync-kv">
              <span>{t("Alamat Host")}</span>
              <code>{host.address}</code>
            </div>
            <div class="sync-kv">
              <span>{t("PIN Keamanan")}</span>
              <code class="sync-pin-code">{host.pin}</code>
            </div>
            <p class="sync-meta-note">
              {t("{playlists} playlist · {likes} lagu disukai siap dikirim.", {
                playlists: host.playlistCount,
                likes: host.likedCount,
              })}
            </p>
            <div class="sync-btn-row">
              <button
                type="button"
                class="secondary-action-btn"
                onclick={() => {
                  if (!host) return;
                  void navigator.clipboard?.writeText(host.uri);
                  status = t("Kode tautan sinkronisasi disalin.");
                }}
              >
                {t("Salin kode tautan")}
              </button>
              <button
                type="button"
                class="sleep-cancel-btn"
                onclick={() => void stopHost()}
              >
                {t("Hentikan")}
              </button>
            </div>
          </div>
        </div>
      {/if}
    </div>
  {:else}
    <div class="sync-pane">
      <form class="sync-receive-form" onsubmit={pullFromDevice}>
        <label>
          <span>{t("Alamat Host atau tautan QR (sela-sync://…)")}</span>
          <input
            type="text"
            value={addressInput}
            oninput={(e) => applyUriOrAddress(e.currentTarget.value)}
            placeholder="192.168.1.12:54321"
            required
          />
        </label>
        <label>
          <span>{t("PIN 6 digit")}</span>
          <input
            type="text"
            inputmode="numeric"
            maxlength={6}
            value={pinInput}
            oninput={(e) =>
              (pinInput = e.currentTarget.value.replace(/\D/g, ""))}
            placeholder="123456"
            required
          />
        </label>
        <div class="sync-btn-row">
          <button
            type="submit"
            class="primary-button"
            disabled={busy || !addressInput.trim() || pinInput.length !== 6}
          >
            {busy ? t("Menyinkronkan…") : t("Tarik Data Sekarang")}
          </button>
          <button
            type="button"
            class="secondary-action-btn"
            disabled={busy}
            onclick={() => fileInputEl?.click()}
          >
            {t("Impor File JSON")}
          </button>
          <input
            bind:this={fileInputEl}
            type="file"
            accept="application/json,.json"
            hidden
            onchange={(e) => {
              const file = e.currentTarget.files?.[0];
              if (file) void importJsonFile(file);
              e.currentTarget.value = "";
            }}
          />
        </div>
      </form>
    </div>
  {/if}

  {#if status}
    <p class="special-notice" role="status">{status}</p>
  {/if}
  {#if error}
    <p role="alert">{error}</p>
  {/if}
</dialog>
