import { useEffect, useRef, useState } from "react";
import { invoke } from "@tauri-apps/api/core";
import { errorText, useTranslation } from "./i18n";
import { SelaIcon } from "./SelaIcon";

export type UpdateCheckResult = {
  currentVersion: string;
  latestVersion: string;
  updateAvailable: boolean;
  releaseName: string;
  releaseUrl: string;
  downloadUrl?: string | null;
  assetName?: string | null;
  assetSizeBytes?: number | null;
  notes?: string | null;
  publishedAt?: string | null;
};

type DownloadProgress = {
  stage: "idle" | "downloading" | "launching";
  downloadedBytes: number;
  totalBytes: number;
};

const SKIPPED_KEY = "sela.update.skippedVersion";

export function isUpdateVersionSkipped(version: string): boolean {
  try {
    return localStorage.getItem(SKIPPED_KEY) === version;
  } catch {
    return false;
  }
}

export function skipUpdateVersion(version: string) {
  try {
    localStorage.setItem(SKIPPED_KEY, version);
  } catch {
    // ignore
  }
}

function formatMb(bytes: number): string {
  return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
}

export function UpdateDialog({
  update,
  isDesktop,
  onClose,
}: {
  update: UpdateCheckResult | null;
  isDesktop: boolean;
  onClose: () => void;
}) {
  const { t } = useTranslation();
  const dialogRef = useRef<HTMLDialogElement>(null);
  const [busy, setBusy] = useState(false);
  const [progress, setProgress] = useState<DownloadProgress>({
    stage: "idle",
    downloadedBytes: 0,
    totalBytes: 0,
  });
  const [error, setError] = useState("");

  const open = Boolean(update && update.updateAvailable);

  useEffect(() => {
    const dialog = dialogRef.current;
    if (!dialog) return;
    if (open && !dialog.open) dialog.showModal();
    if (!open && dialog.open) dialog.close();
  }, [open]);

  useEffect(() => {
    if (!open) {
      setBusy(false);
      setError("");
      setProgress({ stage: "idle", downloadedBytes: 0, totalBytes: 0 });
    }
  }, [open]);

  useEffect(() => {
    if (!busy || !isDesktop) return;
    const timer = setInterval(() => {
      void invoke<DownloadProgress>("update_download_progress")
        .then(setProgress)
        .catch(() => {});
    }, 220);
    return () => clearInterval(timer);
  }, [busy, isDesktop]);

  if (!update) return null;

  const totalBytes = progress.totalBytes || update.assetSizeBytes || 0;
  const pct =
    totalBytes > 0
      ? Math.min(100, Math.round((progress.downloadedBytes / totalBytes) * 100))
      : 0;

  async function startUpdate() {
    if (!update || busy) return;
    setError("");
    if (isDesktop && update.downloadUrl) {
      setBusy(true);
      setProgress({
        stage: "downloading",
        downloadedBytes: 0,
        totalBytes: update.assetSizeBytes ?? 0,
      });
      try {
        await invoke("download_and_install_update", {
          downloadUrl: update.downloadUrl,
          version: update.latestVersion,
        });
      } catch (e) {
        setError(errorText(e));
        setBusy(false);
      }
      return;
    }

    const targetUrl = update.downloadUrl || update.releaseUrl;
    try {
      await invoke("open_external_url", { url: targetUrl });
      onClose();
    } catch (e) {
      setError(errorText(e));
    }
  }

  return (
    <dialog
      ref={dialogRef}
      className="update-dialog"
      aria-labelledby="update-dialog-title"
      onClose={() => {
        if (!busy) onClose();
      }}
      onCancel={(e) => {
        e.preventDefault();
        if (!busy) onClose();
      }}
    >
      <div className="whats-new-head">
        <div className="whats-new-brand">
          <SelaIcon size={36} />
          <div>
            <span className="special-hero-eyebrow">
              {t("Pembaruan Sela Tersedia")}
            </span>
            <h2 id="update-dialog-title">
              {update.releaseName || `Sela v${update.latestVersion}`}
            </h2>
          </div>
        </div>
        {!busy && (
          <button
            type="button"
            className="icon-button"
            aria-label={t("Tutup")}
            onClick={onClose}
          >
            ✕
          </button>
        )}
      </div>

      <div className="update-version-bar">
        <span className="update-ver-pill">v{update.currentVersion}</span>
        <span className="update-ver-arrow" aria-hidden="true">→</span>
        <span className="update-ver-pill is-latest">v{update.latestVersion}</span>
        {update.assetSizeBytes ? (
          <span className="update-size-meta">
            {formatMb(update.assetSizeBytes)}
          </span>
        ) : null}
      </div>

      {update.notes && (
        <div className="update-notes-box">
          <strong>{t("Catatan rilis")}</strong>
          <p>{update.notes}</p>
        </div>
      )}

      {busy && isDesktop && (
        <div className="update-progress-wrap" role="status">
          <div className="update-progress-head">
            <span>
              {progress.stage === "launching"
                ? t("Membuka installer pembaruan…")
                : t("Mengunduh pembaruan…")}
            </span>
            <span>
              {totalBytes > 0
                ? `${formatMb(progress.downloadedBytes)} / ${formatMb(totalBytes)} (${pct}%)`
                : formatMb(progress.downloadedBytes)}
            </span>
          </div>
          <div className="update-progress-track">
            <div
              className="update-progress-fill"
              style={{ width: `${progress.stage === "launching" ? 100 : pct}%` }}
            />
          </div>
        </div>
      )}

      {error && <p role="alert">{error}</p>}

      <div className="update-dialog-actions">
        <div className="update-dialog-secondary">
          <button
            type="button"
            className="secondary-action-btn"
            disabled={busy}
            onClick={() => {
              skipUpdateVersion(update.latestVersion);
              onClose();
            }}
          >
            {t("Lewati versi ini")}
          </button>
          <button
            type="button"
            className="secondary-action-btn"
            disabled={busy}
            onClick={() => {
              void invoke("open_external_url", { url: update.releaseUrl }).catch(
                (e) => setError(errorText(e)),
              );
            }}
          >
            {t("Lihat di GitHub")}
          </button>
        </div>

        <div className="update-dialog-primary">
          <button
            type="button"
            className="secondary-action-btn"
            disabled={busy}
            onClick={onClose}
          >
            {t("Nanti")}
          </button>
          <button
            type="button"
            className="primary-button"
            disabled={busy}
            onClick={() => void startUpdate()}
          >
            {busy
              ? t("Memperbarui…")
              : isDesktop && update.downloadUrl
                ? t("Update Sekarang")
                : !isDesktop && update.downloadUrl
                  ? t("Unduh Update APK")
                  : t("Unduh Pembaruan")}
          </button>
        </div>
      </div>
    </dialog>
  );
}
