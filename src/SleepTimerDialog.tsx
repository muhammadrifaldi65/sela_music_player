import { useEffect, useRef, useState } from "react";
import { useTranslation } from "./i18n";
import {
  cancelSleepTimer,
  formatSleepCountdown,
  startSleepTimerEndOfTrack,
  startSleepTimerMinutes,
  useSleepTimer,
} from "./sleepTimer";

const PRESETS = [15, 30, 45, 60];

export function SleepTimerDialog({
  open,
  onClose,
}: {
  open: boolean;
  onClose: () => void;
}) {
  const { t } = useTranslation();
  const dialogRef = useRef<HTMLDialogElement>(null);
  const timer = useSleepTimer();
  const [customMins, setCustomMins] = useState("25");

  useEffect(() => {
    const dialog = dialogRef.current;
    if (!dialog) return;
    if (open && !dialog.open) dialog.showModal();
    if (!open && dialog.open) dialog.close();
  }, [open]);

  return (
    <dialog
      ref={dialogRef}
      className="sleep-timer-dialog"
      aria-labelledby="sleep-timer-title"
      onClose={onClose}
      onCancel={(e) => {
        e.preventDefault();
        onClose();
      }}
    >
      <div className="sleep-timer-head">
        <div>
          <h2 id="sleep-timer-title">{t("Timer Tidur")}</h2>
          <p className="sleep-timer-sub">
            {t("Musik akan mengecil perlahan lalu berhenti otomatis.")}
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

      {timer.mode !== "off" && (
        <div className="sleep-timer-active" role="status">
          <div className="sleep-timer-active-copy">
            <strong>
              {timer.mode === "end-of-track"
                ? t("Berhenti setelah lagu ini selesai")
                : timer.fading
                  ? t("Mengecilkan volume…")
                  : t("Berhenti dalam {time}", {
                      time: formatSleepCountdown(timer.remainingSeconds),
                    })}
            </strong>
            <span>
              {timer.mode === "countdown"
                ? t("Volume otomatis dipulihkan saat diputar lagi")
                : t("Pemutaran akan dijeda di akhir lagu saat ini")}
            </span>
          </div>
          <button
            type="button"
            className="sleep-cancel-btn"
            onClick={() => cancelSleepTimer()}
          >
            {t("Batalkan timer")}
          </button>
        </div>
      )}

      <div className="sleep-preset-grid">
        {PRESETS.map((mins) => (
          <button
            key={mins}
            type="button"
            className="sleep-preset-btn"
            onClick={() => {
              startSleepTimerMinutes(mins);
              onClose();
            }}
          >
            <strong>{mins}</strong>
            <span>{t("menit")}</span>
          </button>
        ))}
      </div>

      <button
        type="button"
        className={`sleep-eot-btn ${timer.mode === "end-of-track" ? "is-active" : ""}`}
        onClick={() => {
          startSleepTimerEndOfTrack();
          onClose();
        }}
      >
        <svg viewBox="0 0 24 24" aria-hidden="true">
          <path d="M5 18V6l10 6-10 6Z" />
          <path d="M19 6v12" />
        </svg>
        <span>{t("Berhenti setelah lagu ini selesai")}</span>
      </button>

      <form
        className="sleep-custom-row"
        onSubmit={(e) => {
          e.preventDefault();
          const n = Number(customMins);
          if (Number.isFinite(n) && n >= 1 && n <= 180) {
            startSleepTimerMinutes(n);
            onClose();
          }
        }}
      >
        <label htmlFor="sleep-custom-input">{t("Durasi khusus (menit)")}</label>
        <div className="sleep-custom-controls">
          <input
            id="sleep-custom-input"
            type="number"
            min={1}
            max={180}
            value={customMins}
            onChange={(e) => setCustomMins(e.target.value)}
          />
          <button type="submit" className="primary-button">
            {t("Mulai timer")}
          </button>
        </div>
      </form>
    </dialog>
  );
}
