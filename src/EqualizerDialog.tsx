import { useEffect, useRef, useState, type CSSProperties } from "react";
import { invoke } from "@tauri-apps/api/core";
import { errorText, useTranslation } from "./i18n";
import { setCrossfadeSecs } from "./crossfade";

export type AudioEffects = {
  enabled: boolean;
  preset: string;
  bands: [number, number, number, number, number, number];
  normalize: boolean;
  speed: number;
  crossfadeSecs?: number;
  audioQuality?: "saver" | "standard" | "highest";
  directAudio?: boolean;
  vocalRemover?: boolean;
  pitchSemitones?: number;
  studioClarity?: boolean;
};

const BAND_LABELS = ["60 Hz", "230 Hz", "910 Hz", "3.6 kHz", "7.5 kHz", "14 kHz"];

const PRESETS: { id: string; label: string; bands: [number, number, number, number, number, number] }[] = [
  { id: "flat", label: "Flat", bands: [0, 0, 0, 0, 0, 0] },
  { id: "bass_boost", label: "Bass Boost", bands: [6, 4.5, 1, 0, 1, 1.5] },
  { id: "pop", label: "Pop", bands: [-1, 2, 4, 3, 1, -1] },
  { id: "rock", label: "Rock", bands: [4.5, 2.5, -1, 2, 4, 4.5] },
  { id: "acoustic", label: "Acoustic", bands: [3, 2, 1.5, 2.5, 3, 2] },
  { id: "vocal", label: "Vocal", bands: [-2, -1, 3.5, 4.5, 2.5, 0] },
  { id: "late_night", label: "Late Night", bands: [3.5, 2, 0.5, -1.5, -2.5, -3] },
];

const SPEED_STOPS = [0.75, 1, 1.25, 1.5, 2];

export function EqualizerDialog({ onClose }: { onClose: () => void }) {
  const { t } = useTranslation();
  const dialog = useRef<HTMLDialogElement>(null);
  const [fx, setFx] = useState<AudioEffects | null>(null);
  const [error, setError] = useState("");
  const [notice, setNotice] = useState("");

  useEffect(() => {
    const element = dialog.current!;
    const previous = document.activeElement as HTMLElement | null;
    element.showModal();
    let active = true;
    void invoke<AudioEffects>("get_audio_effects")
      .then((value) => {
        if (active) setFx(value);
      })
      .catch((e) => {
        if (active) setError(errorText(e));
      });
    return () => {
      active = false;
      element.close();
      previous?.focus();
    };
  }, []);

  async function apply(next: AudioEffects) {
    setFx(next);
    setError("");
    try {
      const saved = await invoke<AudioEffects>("set_audio_effects", { effects: next });
      setFx(saved);
      setCrossfadeSecs(saved.crossfadeSecs ?? 0);
      setNotice(t("Efek audio diterapkan."));
    } catch (e) {
      setError(errorText(e));
    }
  }

  return (
    <dialog
      ref={dialog}
      className="eq-dialog"
      aria-labelledby="eq-title"
      onCancel={(event) => {
        event.preventDefault();
        onClose();
      }}
    >
      <div className="shelf-heading">
        <div>
          <h2 id="eq-title">{t("Equalizer & Audio")}</h2>
          <p>{t("Atur karakter suara, normalisasi volume, dan kecepatan putar secara langsung.")}</p>
        </div>
        <button type="button" onClick={onClose} aria-label={t("Tutup equalizer")}>
          ×
        </button>
      </div>

      {error && <p role="alert">{error}</p>}
      {notice && !error && (
        <p className="settings-notice" role="status">
          {notice}
        </p>
      )}

      {!fx ? (
        <p role="status">{t("Memuat…")}</p>
      ) : (
        <div className="eq-body">
          <div className="eq-section">
            <div className="eq-section-head">
              <strong>{t("Kualitas audio streaming")}</strong>
              <span className="eq-value-pill">
                {(fx.audioQuality ?? "highest") === "saver"
                  ? t("Hemat Data")
                  : (fx.audioQuality ?? "highest") === "standard"
                    ? t("Standar")
                    : t("Tertinggi (Opus)")}
              </span>
            </div>
            <div className="home-chips" role="group" aria-label={t("Kualitas audio streaming")}>
              {(
                [
                  ["saver", "Hemat (≤96 kbps)"],
                  ["standard", "Standar (≤160 kbps)"],
                  ["highest", "Tertinggi (Opus / Hi-Res)"],
                ] as const
              ).map(([id, label]) => (
                <button
                  key={id}
                  type="button"
                  aria-pressed={(fx.audioQuality ?? "highest") === id}
                  onClick={() => void apply({ ...fx, audioQuality: id })}
                >
                  {t(label)}
                </button>
              ))}
            </div>
          </div>

          <label className="settings-row">
            <span>
              <strong>{t("Hi-Res Studio Engine (Stereo Stage & Clarity)")}</strong>
              <small>
                {t("Pemrosesan DSP 32-bit untuk memperluas panggung stereo, mengencangkan sub-bass, dan memperjernih detail vokal pada streaming YouTube.")}
              </small>
            </span>
            <input
              type="checkbox"
              disabled={Boolean(fx.directAudio)}
              checked={Boolean(fx.studioClarity) && !fx.directAudio}
              onChange={(e) => void apply({ ...fx, studioClarity: e.target.checked })}
            />
          </label>

          <label className="settings-row">
            <span>
              <strong>{t("Mode Direct (Bit-Perfect Bypass)")}</strong>
              <small>
                {t("Matikan seluruh filter DSP/EQ untuk suara murni tanpa pewarnaan — ideal untuk file lokal Lossless FLAC/WAV.")}
              </small>
            </span>
            <input
              type="checkbox"
              checked={Boolean(fx.directAudio)}
              onChange={(e) => void apply({ ...fx, directAudio: e.target.checked })}
            />
          </label>

          <label className="settings-row">
            <span>
              <strong>{t("Kurangi Vokal (Mode Karaoke)")}</strong>
              <small>
                {t("Meredam vokal utama di kanal tengah secara real-time agar instrumen lebih menonjol.")}
              </small>
            </span>
            <input
              type="checkbox"
              checked={Boolean(fx.vocalRemover)}
              onChange={(e) => void apply({ ...fx, vocalRemover: e.target.checked })}
            />
          </label>

          <div className="eq-section">
            <div className="eq-section-head">
              <strong>{t("Transpose nada (Semitone)")}</strong>
              <span className="eq-value-pill">
                {(fx.pitchSemitones ?? 0) > 0
                  ? `+${fx.pitchSemitones}`
                  : (fx.pitchSemitones ?? 0)}{" "}
                st
              </span>
            </div>
            <input
              aria-label={t("Transpose nada (Semitone)")}
              type="range"
              min="-6"
              max="6"
              step="1"
              value={fx.pitchSemitones ?? 0}
              style={{ "--range-progress": `${(((fx.pitchSemitones ?? 0) + 6) / 12) * 100}%` } as CSSProperties}
              onChange={(e) =>
                void apply({ ...fx, pitchSemitones: Number(e.target.value) })
              }
            />
          </div>

          <label className="settings-row">
            <span>
              <strong>{t("Normalisasi volume")}</strong>
              <small>
                {t("Menjaga kestabilan volume antar lagu YouTube agar tidak terlalu pelan atau keras.")}
              </small>
            </span>
            <input
              type="checkbox"
              checked={fx.normalize}
              onChange={(e) => void apply({ ...fx, normalize: e.target.checked })}
            />
          </label>

          <div className="eq-section">
            <div className="eq-section-head">
              <strong>{t("Kecepatan putar")}</strong>
              <span className="eq-value-pill">{fx.speed.toFixed(2)}×</span>
            </div>
            <div className="eq-speed-row">
              <div className="home-chips">
                {SPEED_STOPS.map((val) => (
                  <button
                    key={val}
                    type="button"
                    aria-pressed={Math.abs(fx.speed - val) < 0.01}
                    onClick={() => void apply({ ...fx, speed: val })}
                  >
                    {val}×
                  </button>
                ))}
              </div>
              <input
                aria-label={t("Kecepatan putar")}
                type="range"
                min="0.5"
                max="2"
                step="0.05"
                value={fx.speed}
                style={{ "--range-progress": `${((fx.speed - 0.5) / 1.5) * 100}%` } as CSSProperties}
                onChange={(e) => void apply({ ...fx, speed: Number(e.target.value) })}
              />
            </div>
          </div>

          <div className="eq-section">
            <div className="eq-section-head">
              <strong>{t("Crossfade antar lagu")}</strong>
              <span className="eq-value-pill">
                {(fx.crossfadeSecs ?? 0) === 0
                  ? t("Mati")
                  : `${fx.crossfadeSecs ?? 0}s`}
              </span>
            </div>
            <input
              aria-label={t("Crossfade antar lagu")}
              type="range"
              min="0"
              max="10"
              step="1"
              value={fx.crossfadeSecs ?? 0}
              style={{ "--range-progress": `${((fx.crossfadeSecs ?? 0) / 10) * 100}%` } as CSSProperties}
              onChange={(e) =>
                void apply({ ...fx, crossfadeSecs: Number(e.target.value) })
              }
            />
          </div>

          <label className="settings-row">
            <span>
              <strong>{t("Equalizer 6-Band")}</strong>
              <small>{t("Aktifkan preset atau sesuaikan tiap frekuensi secara manual.")}</small>
            </span>
            <input
              type="checkbox"
              checked={fx.enabled}
              onChange={(e) => void apply({ ...fx, enabled: e.target.checked })}
            />
          </label>

          <div className="eq-section">
            <div className="home-chips eq-presets" role="group" aria-label={t("Preset equalizer")}>
              {PRESETS.map((preset) => (
                <button
                  key={preset.id}
                  type="button"
                  aria-pressed={fx.preset === preset.id}
                  onClick={() =>
                    void apply({
                      ...fx,
                      enabled: true,
                      preset: preset.id,
                      bands: [...preset.bands] as AudioEffects["bands"],
                    })
                  }
                >
                  {preset.label}
                </button>
              ))}
            </div>

            <div className="eq-bands">
              {BAND_LABELS.map((label, idx) => {
                const gain = fx.bands[idx];
                const pct = ((gain + 12) / 24) * 100;
                return (
                  <label className="eq-band-row" key={label}>
                    <span className="eq-band-freq">{label}</span>
                    <input
                      aria-label={`${label} dB`}
                      type="range"
                      min="-12"
                      max="12"
                      step="0.5"
                      value={gain}
                      disabled={!fx.enabled}
                      style={{ "--range-progress": `${pct}%` } as CSSProperties}
                      onChange={(e) => {
                        const bands = [...fx.bands] as AudioEffects["bands"];
                        bands[idx] = Number(e.target.value);
                        void apply({ ...fx, enabled: true, preset: "custom", bands });
                      }}
                    />
                    <output className="eq-band-db">
                      {gain > 0 ? `+${gain.toFixed(1)}` : gain.toFixed(1)} dB
                    </output>
                  </label>
                );
              })}
            </div>
          </div>

          <div className="import-actions">
            <button
              type="button"
              onClick={() =>
                void apply({
                  enabled: false,
                  preset: "flat",
                  bands: [0, 0, 0, 0, 0, 0],
                  normalize: false,
                  speed: 1.0,
                  crossfadeSecs: 0,
                  audioQuality: "highest",
                  directAudio: false,
                  vocalRemover: false,
                  pitchSemitones: 0,
                })
              }
            >
              {t("Reset audio")}
            </button>
            <button type="button" className="primary-button" onClick={onClose}>
              {t("Selesai")}
            </button>
          </div>
        </div>
      )}
    </dialog>
  );
}
