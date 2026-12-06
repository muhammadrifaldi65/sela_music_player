import { useEffect, useMemo, useRef, useState } from "react";
import { invoke } from "@tauri-apps/api/core";
import { errorText, useTranslation } from "./i18n";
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

export function SyncDialog({
  open,
  onClose,
}: {
  open: boolean;
  onClose: () => void;
}) {
  const { t } = useTranslation();
  const dialogRef = useRef<HTMLDialogElement>(null);
  const [tab, setTab] = useState<"send" | "receive">("send");
  const [host, setHost] = useState<SyncHostInfo | null>(null);
  const [busy, setBusy] = useState(false);
  const [addressInput, setAddressInput] = useState("");
  const [pinInput, setPinInput] = useState("");
  const [status, setStatus] = useState("");
  const [error, setError] = useState("");
  const fileInputRef = useRef<HTMLInputElement>(null);

  useEffect(() => {
    const dialog = dialogRef.current;
    if (!dialog) return;
    if (open && !dialog.open) dialog.showModal();
    if (!open && dialog.open) dialog.close();
  }, [open]);

  useEffect(() => {
    if (!open) {
      if (host) {
        void invoke("sync_stop_host").catch(() => {});
        setHost(null);
      }
      setStatus("");
      setError("");
    }
  }, [open]);

  const qr = useMemo(() => {
    if (!host) return null;
    const matrix = generateQrMatrix(host.uri);
    return matrix ? qrSvgPath(matrix) : null;
  }, [host]);

  async function startHost() {
    setBusy(true);
    setError("");
    setStatus("");
    try {
      const info = await invoke<SyncHostInfo>("sync_start_host");
      setHost(info);
    } catch (e) {
      setError(errorText(e));
    } finally {
      setBusy(false);
    }
  }

  async function stopHost() {
    try {
      await invoke("sync_stop_host");
    } finally {
      setHost(null);
    }
  }

  function applyUriOrAddress(raw: string) {
    const trimmed = raw.trim();
    const match = trimmed.match(/^sela-sync:\/\/([^/]+)\/(\d{6})$/i);
    if (match) {
      setAddressInput(match[1]);
      setPinInput(match[2]);
    } else {
      setAddressInput(raw);
    }
  }

  async function pullFromDevice(e: React.FormEvent) {
    e.preventDefault();
    setBusy(true);
    setError("");
    setStatus("");
    try {
      const summary = await invoke<SyncImportSummary>("sync_pull_from_host", {
        address: addressInput.trim(),
        pin: pinInput.trim(),
      });
      setStatus(
        t(
          "Sinkronisasi selesai: +{playlists} playlist, +{tracks} lagu, +{likes} lagu disukai.",
          {
            playlists: summary.playlistsAdded,
            tracks: summary.tracksAdded,
            likes: summary.likesMerged,
          },
        ),
      );
      window.dispatchEvent(new Event("library-changed"));
      window.dispatchEvent(new Event("feedback-changed"));
      window.dispatchEvent(new Event("preferences-changed"));
    } catch (e) {
      setError(errorText(e));
    } finally {
      setBusy(false);
    }
  }

  async function exportJsonFile() {
    setBusy(true);
    setError("");
    try {
      const raw = await invoke<string>("sync_export_json");
      // On Android, open native Share Sheet to save/send backup JSON reliably
      const bytes = new TextEncoder().encode(raw);
      let binary = "";
      for (let i = 0; i < bytes.length; i += 1) binary += String.fromCharCode(bytes[i]);
      const sharedNatively = await invoke<boolean>("share_file", {
        filename: "sela-sync-backup.json",
        mimeType: "application/json",
        base64Data: btoa(binary),
      }).catch(() => false);
      if (sharedNatively) {
        setStatus(t("Menu berbagi file cadangan dibuka."));
        return;
      }
      const blob = new Blob([raw], { type: "application/json" });
      const url = URL.createObjectURL(blob);
      const a = document.createElement("a");
      a.href = url;
      a.download = "sela-sync-backup.json";
      a.click();
      URL.revokeObjectURL(url);
      setStatus(t("File cadangan sinkronisasi (.json) berhasil diunduh."));
    } catch (e) {
      setError(errorText(e));
    } finally {
      setBusy(false);
    }
  }

  async function importJsonFile(file: File) {
    setBusy(true);
    setError("");
    try {
      const json = await file.text();
      const summary = await invoke<SyncImportSummary>("sync_import_json", {
        json,
      });
      setStatus(
        t(
          "Impor selesai: +{playlists} playlist, +{tracks} lagu, +{likes} lagu disukai.",
          {
            playlists: summary.playlistsAdded,
            tracks: summary.tracksAdded,
            likes: summary.likesMerged,
          },
        ),
      );
      window.dispatchEvent(new Event("library-changed"));
      window.dispatchEvent(new Event("feedback-changed"));
      window.dispatchEvent(new Event("preferences-changed"));
    } catch (e) {
      setError(errorText(e));
    } finally {
      setBusy(false);
    }
  }

  return (
    <dialog
      ref={dialogRef}
      className="sync-dialog"
      aria-labelledby="sync-dialog-title"
      onClose={onClose}
      onCancel={(e) => {
        e.preventDefault();
        onClose();
      }}
    >
      <div className="sync-dialog-head">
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
          className="icon-button"
          aria-label={t("Tutup")}
          onClick={onClose}
        >
          ✕
        </button>
      </div>

      <div className="sync-tabs" role="tablist">
        <button
          type="button"
          role="tab"
          aria-selected={tab === "send"}
          className={tab === "send" ? "is-active" : undefined}
          onClick={() => setTab("send")}
        >
          {t("Kirim dari perangkat ini")}
        </button>
        <button
          type="button"
          role="tab"
          aria-selected={tab === "receive"}
          className={tab === "receive" ? "is-active" : undefined}
          onClick={() => setTab("receive")}
        >
          {t("Terima dari perangkat lain")}
        </button>
      </div>

      {tab === "send" ? (
        <div className="sync-pane">
          {!host ? (
            <div className="sync-start-card">
              <p>
                {t(
                  "Pastikan Desktop dan Android terhubung di jaringan Wi-Fi yang sama, lalu aktifkan server sementara selama 5 menit.",
                )}
              </p>
              <div className="sync-btn-row">
                <button
                  type="button"
                  className="primary-button"
                  disabled={busy}
                  onClick={() => void startHost()}
                >
                  {busy ? t("Menyiapkan…") : t("Aktifkan Sinkronisasi Wi-Fi")}
                </button>
                <button
                  type="button"
                  className="secondary-action-btn"
                  disabled={busy}
                  onClick={() => void exportJsonFile()}
                >
                  {t("Ekspor File JSON")}
                </button>
              </div>
            </div>
          ) : (
            <div className="sync-host-live">
              {qr && (
                <div className="sync-qr-box" aria-label={t("Kode QR sinkronisasi")}>
                  <svg
                    viewBox={`0 0 ${qr.size} ${qr.size}`}
                    shapeRendering="crispEdges"
                  >
                    <rect width={qr.size} height={qr.size} fill="#FFFFFF" />
                    <path d={qr.path} fill="#0D0E11" />
                  </svg>
                </div>
              )}
              <div className="sync-host-details">
                <span className="sync-live-pill">{t("Aktif di Wi-Fi Lokal · 5 mnt")}</span>
                <div className="sync-kv">
                  <span>{t("Alamat Host")}</span>
                  <code>{host.address}</code>
                </div>
                <div className="sync-kv">
                  <span>{t("PIN Keamanan")}</span>
                  <code className="sync-pin-code">{host.pin}</code>
                </div>
                <p className="sync-meta-note">
                  {t("{playlists} playlist · {likes} lagu disukai siap dikirim.", {
                    playlists: host.playlistCount,
                    likes: host.likedCount,
                  })}
                </p>
                <div className="sync-btn-row">
                  <button
                    type="button"
                    className="secondary-action-btn"
                    onClick={() => {
                      void navigator.clipboard?.writeText(host.uri);
                      setStatus(t("Kode tautan sinkronisasi disalin."));
                    }}
                  >
                    {t("Salin kode tautan")}
                  </button>
                  <button
                    type="button"
                    className="sleep-cancel-btn"
                    onClick={() => void stopHost()}
                  >
                    {t("Hentikan")}
                  </button>
                </div>
              </div>
            </div>
          )}
        </div>
      ) : (
        <div className="sync-pane">
          <form className="sync-receive-form" onSubmit={pullFromDevice}>
            <label>
              <span>{t("Alamat Host atau tautan QR (sela-sync://…)")}</span>
              <input
                type="text"
                value={addressInput}
                onChange={(e) => applyUriOrAddress(e.target.value)}
                placeholder="192.168.1.12:54321"
                required
              />
            </label>
            <label>
              <span>{t("PIN 6 digit")}</span>
              <input
                type="text"
                inputMode="numeric"
                maxLength={6}
                value={pinInput}
                onChange={(e) => setPinInput(e.target.value.replace(/\D/g, ""))}
                placeholder="123456"
                required
              />
            </label>
            <div className="sync-btn-row">
              <button
                type="submit"
                className="primary-button"
                disabled={busy || !addressInput.trim() || pinInput.length !== 6}
              >
                {busy ? t("Menyinkronkan…") : t("Tarik Data Sekarang")}
              </button>
              <button
                type="button"
                className="secondary-action-btn"
                disabled={busy}
                onClick={() => fileInputRef.current?.click()}
              >
                {t("Impor File JSON")}
              </button>
              <input
                ref={fileInputRef}
                type="file"
                accept="application/json,.json"
                hidden
                onChange={(e) => {
                  const file = e.target.files?.[0];
                  if (file) void importJsonFile(file);
                  e.target.value = "";
                }}
              />
            </div>
          </form>
        </div>
      )}

      {status && <p className="special-notice" role="status">{status}</p>}
      {error && <p role="alert">{error}</p>}
    </dialog>
  );
}
