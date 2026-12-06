import { useEffect, useRef } from "react";
import { useTranslation } from "./i18n";
import { SelaIcon } from "./SelaIcon";

export const WHATS_NEW_VERSION = "0.2.0";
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
    title: "Tampilan Baru Google Stitch Dark + Full Screen",
    desc: "Antarmuka gelap bersih tanpa sekat, selalu terbuka penuh di Desktop, dengan cover playlist otomatis.",
  },
  {
    title: "Mode Offline & Lagu yang Disukai",
    desc: "Simpan lagu atau satu playlist penuh ke perangkat untuk diputar tanpa internet, plus koleksi otomatis Lagu yang Disukai.",
  },
  {
    title: "Kualitas Audio Tertinggi, Direct Mode & Lossless Lokal",
    desc: "Pilih kualitas streaming (Hemat / Standar / Tertinggi), aktifkan Mode Direct Bit-Perfect, dan lihat badge Lossless asli untuk file FLAC/WAV.",
  },
  {
    title: "Kartu Lirik Estetik, Timer Tidur & Crossfade",
    desc: "Buat kartu lirik 1080×1350 siap bagikan, atur Timer Tidur fade-out halus, dan transisi Crossfade 0–10 detik.",
  },
  {
    title: "Sinkronisasi Wi-Fi Lokal (QR + PIN) & Pintasan Keyboard",
    desc: "Pindahkan playlist & selera musik antara Desktop dan Android lewat Wi-Fi tanpa akun cloud. Tekan ? di Desktop untuk daftar pintasan.",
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
