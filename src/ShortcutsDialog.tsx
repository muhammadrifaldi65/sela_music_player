import { useEffect, useRef } from "react";
import { useTranslation } from "./i18n";

const SHORTCUTS: { keys: string[]; label: string }[] = [
  { keys: ["Space"], label: "Putar / jeda" },
  { keys: ["←", "→"], label: "Mundur / maju 5 detik" },
  { keys: ["Shift", "← / →"], label: "Lagu sebelumnya / berikutnya" },
  { keys: ["↑", "↓"], label: "Naikkan / turunkan volume" },
  { keys: ["M"], label: "Bisukan / aktifkan suara" },
  { keys: ["L"], label: "Sukai / hapus suka lagu aktif" },
  { keys: ["Q"], label: "Buka / tutup antrean" },
  { keys: ["F"], label: "Buka / tutup Sedang Diputar & Lirik" },
  { keys: ["Ctrl", "K"], label: "Cari musik" },
  { keys: ["?"], label: "Tampilkan panduan pintasan" },
];

export function ShortcutsDialog({
  open,
  onClose,
}: {
  open: boolean;
  onClose: () => void;
}) {
  const { t } = useTranslation();
  const dialogRef = useRef<HTMLDialogElement>(null);

  useEffect(() => {
    const dialog = dialogRef.current;
    if (!dialog) return;
    if (open && !dialog.open) dialog.showModal();
    if (!open && dialog.open) dialog.close();
  }, [open]);

  return (
    <dialog
      ref={dialogRef}
      className="shortcuts-dialog"
      aria-labelledby="shortcuts-title"
      onClose={onClose}
      onCancel={(e) => {
        e.preventDefault();
        onClose();
      }}
    >
      <div className="sleep-timer-head">
        <div>
          <h2 id="shortcuts-title">{t("Pintasan Keyboard")}</h2>
          <p className="sleep-timer-sub">
            {t("Kontrol cepat tanpa meninggalkan halaman yang sedang dibuka.")}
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

      <ul className="shortcuts-list">
        {SHORTCUTS.map((item) => (
          <li key={item.label} className="shortcut-row">
            <span>{t(item.label)}</span>
            <span className="shortcut-keys">
              {item.keys.map((k) => (
                <kbd key={k}>{k}</kbd>
              ))}
            </span>
          </li>
        ))}
      </ul>
    </dialog>
  );
}
