import { useEffect, useRef, useState } from "react";
import { invoke } from "@tauri-apps/api/core";
import { errorText, useTranslation } from "./i18n";

type ImportResult = {
  id: number;
  name: string;
  imported: number;
  skipped: number;
  source: string;
};

export function ImportPlaylistDialog({
  onClose,
  onImported,
}: {
  onClose: () => void;
  onImported: (result: ImportResult) => void;
}) {
  const { t } = useTranslation();
  const dialog = useRef<HTMLDialogElement>(null);
  const [url, setUrl] = useState("");
  const [customName, setCustomName] = useState("");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");

  useEffect(() => {
    const element = dialog.current!;
    const previous = document.activeElement as HTMLElement | null;
    element.showModal();
    return () => {
      element.close();
      previous?.focus();
    };
  }, []);

  async function submit(event: React.FormEvent) {
    event.preventDefault();
    if (busy || !url.trim()) return;
    setBusy(true);
    setError("");
    try {
      const result = await invoke<ImportResult>("import_external_playlist", {
        url: url.trim(),
        name: customName.trim() ? customName.trim() : null,
      });
      window.dispatchEvent(new Event("library-changed"));
      onImported(result);
    } catch (e) {
      setError(errorText(e));
      setBusy(false);
    }
  }

  return (
    <dialog
      ref={dialog}
      className="import-dialog"
      aria-labelledby="import-playlist-title"
      onCancel={(event) => {
        event.preventDefault();
        if (!busy) onClose();
      }}
    >
      <div className="shelf-heading">
        <h2 id="import-playlist-title">
          {t("Impor dari Spotify / YT Music")}
        </h2>
        <button
          type="button"
          disabled={busy}
          onClick={onClose}
          aria-label={t("Tutup impor playlist")}
        >
          ×
        </button>
      </div>
      <p>
        {t(
          "Tempel tautan playlist publik dari Spotify atau YouTube Music untuk menyalinnya ke koleksi lokal.",
        )}
      </p>
      <div className="import-supported-badges" aria-hidden="true">
        <span className="import-badge">Spotify Playlist</span>
        <span className="import-badge">YouTube Music Playlist</span>
      </div>
      <form onSubmit={(event) => void submit(event)} aria-busy={busy}>
        <label>
          {t("Tautan playlist")}
          <input
            type="url"
            required
            disabled={busy}
            value={url}
            onChange={(e) => setUrl(e.target.value)}
            placeholder="https://open.spotify.com/playlist/... atau https://music.youtube.com/playlist?list=..."
            autoFocus
          />
        </label>
        <label>
          {t("Nama playlist (opsional)")}
          <input
            type="text"
            maxLength={120}
            disabled={busy}
            value={customName}
            onChange={(e) => setCustomName(e.target.value)}
            placeholder={t("Otomatis ikuti nama playlist asli")}
          />
        </label>
        {busy && (
          <p className="import-status" role="status">
            {t("Mengimpor dan mencocokkan lagu…")}
          </p>
        )}
        {error && <p role="alert">{error}</p>}
        <div className="import-actions">
          <button type="button" disabled={busy} onClick={onClose}>
            {t("Batal")}
          </button>
          <button
            type="submit"
            className="primary-button"
            disabled={busy || !url.trim()}
          >
            {busy ? t("Mengimpor…") : t("Impor playlist")}
          </button>
        </div>
      </form>
    </dialog>
  );
}
