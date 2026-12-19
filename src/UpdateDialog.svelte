<script lang="ts">
  import { invoke } from "@tauri-apps/api/core";
  import { errorText, t } from "./i18n.svelte";
  import SelaIcon from "./SelaIcon.svelte";
  import { skipUpdateVersion, type UpdateCheckResult } from "./updateUtils";

  type DownloadProgress = {
    stage: "idle" | "downloading" | "launching";
    downloadedBytes: number;
    totalBytes: number;
  };

  let {
    update,
    isDesktop,
    onClose,
  }: {
    update: UpdateCheckResult | null;
    isDesktop: boolean;
    onClose: () => void;
  } = $props();

  function formatMb(bytes: number): string {
    return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
  }

  let dialogEl = $state<HTMLDialogElement | null>(null);
  let busy = $state(false);
  let progress = $state<DownloadProgress>({
    stage: "idle",
    downloadedBytes: 0,
    totalBytes: 0,
  });
  let statusNotice = $state("");
  let error = $state("");

  const open = $derived(Boolean(update && update.updateAvailable));

  $effect(() => {
    if (!dialogEl) return;
    if (open && !dialogEl.open) dialogEl.showModal();
    if (!open && dialogEl.open) dialogEl.close();
  });

  $effect(() => {
    if (!open) {
      busy = false;
      error = "";
      statusNotice = "";
      progress = { stage: "idle", downloadedBytes: 0, totalBytes: 0 };
    }
  });

  $effect(() => {
    if (!busy) return;
    const timer = setInterval(() => {
      void invoke<DownloadProgress>("update_download_progress")
        .then((p) => (progress = p))
        .catch(() => {});
    }, 220);
    return () => clearInterval(timer);
  });

  const totalBytes = $derived(
    progress.totalBytes || update?.assetSizeBytes || 0,
  );
  const pct = $derived(
    totalBytes > 0
      ? Math.min(100, Math.round((progress.downloadedBytes / totalBytes) * 100))
      : 0,
  );

  async function startUpdate() {
    if (!update || busy) return;
    error = "";
    statusNotice = "";
    if (update.downloadUrl) {
      busy = true;
      progress = {
        stage: "downloading",
        downloadedBytes: 0,
        totalBytes: update.assetSizeBytes ?? 0,
      };
      try {
        const res = await invoke<string>("download_and_install_update", {
          downloadUrl: update.downloadUrl,
          version: update.latestVersion,
        });
        if (!isDesktop) {
          busy = false;
          if (res === "permission_required") {
            statusNotice = t(
              "Izinkan “Instal aplikasi tak dikenal” untuk Sela di pengaturan Android, lalu tekan “Pasang Pembaruan” lagi.",
            );
          } else {
            statusNotice = t(
              "Paket pembaruan siap dipasang. Konfirmasi dialog sistem Android untuk memperbarui Sela.",
            );
          }
        }
      } catch (e) {
        error = errorText(e);
        busy = false;
      }
      return;
    }

    error = t(
      "File installer untuk perangkat ini belum tersedia di rilis GitHub terbaru.",
    );
  }
</script>

{#if update}
  <dialog
    bind:this={dialogEl}
    class="update-dialog"
    aria-labelledby="update-dialog-title"
    onclose={() => {
      if (!busy) onClose();
    }}
    oncancel={(e) => {
      e.preventDefault();
      if (!busy) onClose();
    }}
  >
    <div class="whats-new-head">
      <div class="whats-new-brand">
        <SelaIcon size={36} />
        <div>
          <span class="special-hero-eyebrow">
            {t("Pembaruan Sela Tersedia")}
          </span>
          <h2 id="update-dialog-title">
            {update.releaseName || `Sela v${update.latestVersion}`}
          </h2>
        </div>
      </div>
      {#if !busy}
        <button
          type="button"
          class="icon-button"
          aria-label={t("Tutup")}
          onclick={onClose}
        >
          ✕
        </button>
      {/if}
    </div>

    <div class="update-version-bar">
      <span class="update-ver-pill">v{update.currentVersion}</span>
      <span class="update-ver-arrow" aria-hidden="true">→</span>
      <span class="update-ver-pill is-latest">v{update.latestVersion}</span>
      {#if update.assetSizeBytes}
        <span class="update-size-meta">
          {formatMb(update.assetSizeBytes)}
        </span>
      {/if}
    </div>

    {#if update.notes}
      <div class="update-notes-box">
        <strong>{t("Catatan rilis")}</strong>
        <p>{update.notes}</p>
      </div>
    {/if}

    {#if busy}
      <div class="update-progress-wrap" role="status">
        <div class="update-progress-head">
          <span>
            {progress.stage === "launching"
              ? isDesktop
                ? t("Memasang pembaruan & memulai ulang Sela…")
                : t("Membuka installer pembaruan…")
              : t("Mengunduh pembaruan…")}
          </span>
          <span>
            {totalBytes > 0
              ? `${formatMb(progress.downloadedBytes)} / ${formatMb(totalBytes)} (${pct}%)`
              : formatMb(progress.downloadedBytes)}
          </span>
        </div>
        <div class="update-progress-track">
          <div
            class="update-progress-fill"
            style={`width: ${progress.stage === "launching" ? 100 : pct}%`}
          ></div>
        </div>
      </div>
    {/if}

    {#if statusNotice}
      <p class="special-notice" role="status">{statusNotice}</p>
    {/if}

    {#if error}
      <p role="alert">{error}</p>
    {/if}

    <div class="update-dialog-actions">
      <div class="update-dialog-secondary">
        <button
          type="button"
          class="secondary-action-btn"
          disabled={busy}
          onclick={() => {
            if (!update) return;
            skipUpdateVersion(update.latestVersion);
            onClose();
          }}
        >
          {t("Lewati versi ini")}
        </button>
        <button
          type="button"
          class="secondary-action-btn"
          disabled={busy}
          onclick={() => {
            if (!update) return;
            void invoke("open_external_url", { url: update.releaseUrl }).catch(
              (e) => {
                error = errorText(e);
              },
            );
          }}
        >
          {t("Lihat di GitHub")}
        </button>
      </div>

      <div class="update-dialog-primary">
        <button
          type="button"
          class="secondary-action-btn"
          disabled={busy}
          onclick={onClose}
        >
          {t("Nanti")}
        </button>
        <button
          type="button"
          class="primary-button"
          disabled={busy || !update.downloadUrl}
          onclick={() => void startUpdate()}
        >
          {busy
            ? progress.stage === "launching"
              ? t("Memasang…")
              : t("Mengunduh…")
            : statusNotice
              ? t("Pasang Pembaruan")
              : t("Unduh & Pasang")}
        </button>
      </div>
    </div>
  </dialog>
{/if}
