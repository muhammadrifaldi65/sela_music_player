import { useEffect, useRef } from "react";
import { useTranslation } from "./i18n";
import { SelaIcon } from "./SelaIcon";

export const WHATS_NEW_VERSION = "0.3.0";
const SEEN_KEY = "sela.whatsNew.seen";

export function shouldShowWhatsNew(): boolean {
  try {
    return localStorage.getItem(SEEN_KEY) !== WHATS_NEW_VERSION;
  } catch {
    return false;
  }
}

export function markWhatsNewSeen() {
  try {
    localStorage.setItem(SEEN_KEY, WHATS_NEW_VERSION);
  } catch {
    // ignore
  }
}

const HIGHLIGHTS: { title: string; desc: string }[] = [
  {
    title: "Layar Video Karaoke Besar + Channel Uploader",
    desc: "Tonton video karaoke dalam layar penuh dengan Kurangi Vokal, Transpose Nada (±6 semitone), A–B Loop, serta halaman profil Channel Uploader.",
  },
  {
    title: "Folder Musik Lokal Auto-Next & Hi-Res Studio Engine",
    desc: "Putar Semua atau Acak koleksi FLAC/WAV/MP3 lokal dengan auto-next penuh, plus mode Hi-Res Studio Engine (32-bit Stereo Stage & Clarity DSP).",
  },
  {
    title: "Mix Pintar, Terjemahan Lirik & Kartu Sela Replay",
    desc: "Mix Pintar otomatis dari riwayatmu, terjemahan lirik/Romaji langsung, serta poster Sela Replay 1080×1350 siap bagikan.",
  },
  {
    title: "Pencarian Cepat (Ctrl+K) & Mode Fokus / Berkendara",
    desc: "Cari playlist, lagu lokal, dan aksi instan lewat Ctrl+K, serta Mode Fokus tombol besar kontras tinggi untuk Android & Desktop.",
  },
  {
    title: "Auto-Backup Koleksi & Autoplay Android Lebih Mulus",
    desc: "Cadangan otomatis playlist & lagu disukai (1-klik pulihkan) dan perbaikan stabilitas autoplay offline/online di Android.",
  },
];

export function WhatsNewDialog({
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

  function dismiss() {
    markWhatsNewSeen();
    onClose();
  }

  return (
    <dialog
      ref={dialogRef}
      className="whats-new-dialog"
      aria-labelledby="whats-new-title"
      onClose={dismiss}
      onCancel={(e) => {
        e.preventDefault();
        dismiss();
      }}
    >
      <div className="whats-new-head">
        <div className="whats-new-brand">
          <SelaIcon size={34} />
          <div>
            <span className="special-hero-eyebrow">
              {t("Pembaruan Besar · v{version}", { version: WHATS_NEW_VERSION })}
            </span>
            <h2 id="whats-new-title">{t("Yang Baru di Sela")}</h2>
          </div>
        </div>
        <button
          type="button"
          className="icon-button"
          aria-label={t("Tutup")}
          onClick={dismiss}
        >
          ✕
        </button>
      </div>

      <ul className="whats-new-list">
        {HIGHLIGHTS.map((item) => (
          <li key={item.title} className="whats-new-item">
            <strong>{t(item.title)}</strong>
            <p>{t(item.desc)}</p>
          </li>
        ))}
      </ul>

      <div className="whats-new-foot">
        <button type="button" className="primary-button" onClick={dismiss}>
          {t("Mulai mendengarkan")}
        </button>
      </div>
    </dialog>
  );
}
