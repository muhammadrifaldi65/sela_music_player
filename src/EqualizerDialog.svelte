<script lang="ts">
  import { onMount } from "svelte";
  import { invoke } from "@tauri-apps/api/core";
  import { errorText, t } from "./i18n.svelte";
  import { setAutoMix, setCrossfadeSecs } from "./crossfade.svelte";
  import { dragScroll } from "./dragScroll";
  import type { AudioEffects } from "./audioFxTypes";

  let { onClose }: { onClose: () => void } = $props();

  const BAND_LABELS = [
    "60 Hz",
    "230 Hz",
    "910 Hz",
    "3.6 kHz",
    "7.5 kHz",
    "14 kHz",
  ];

  const PRESETS: {
    id: string;
    label: string;
    bands: [number, number, number, number, number, number];
  }[] = [
    { id: "flat", label: "Flat", bands: [0, 0, 0, 0, 0, 0] },
    { id: "bass_boost", label: "Bass Boost", bands: [6, 4.5, 1, 0, 1, 1.5] },
    { id: "pop", label: "Pop", bands: [-1, 2, 4, 3, 1, -1] },
    { id: "rock", label: "Rock", bands: [4.5, 2.5, -1, 2, 4, 4.5] },
    { id: "acoustic", label: "Acoustic", bands: [3, 2, 1.5, 2.5, 3, 2] },
    { id: "vocal", label: "Vocal", bands: [-2, -1, 3.5, 4.5, 2.5, 0] },
    { id: "late_night", label: "Late Night", bands: [3.5, 2, 0.5, -1.5, -2.5, -3] },
  ];

  const VIBE_PRESETS: {
    id: string;
    label: string;
    apply: (base: AudioEffects) => AudioEffects;
  }[] = [
    {
      id: "normal",
      label: "Normal",
      apply: (base) => ({
        ...base,
        wasapiExclusive: false,
        enabled: false,
        preset: "flat",
        bands: [0, 0, 0, 0, 0, 0],
        speed: 1.0,
        pitchSemitones: 0,
        reverb: 0,
        studioClarity: false,
      }),
    },
    {
      id: "slowed_reverb",
      label: "Slowed + Reverb",
      apply: (base) => ({
        ...base,
        directAudio: false,
        wasapiExclusive: false,
        enabled: true,
        preset: "slowed_reverb",
        bands: [3.5, 2.0, 0, -1.0, -1.5, -2.0],
        speed: 0.85,
        pitchSemitones: -2,
        reverb: 0.65,
        studioClarity: false,
      }),
    },
    {
      id: "nightcore",
      label: "Nightcore",
      apply: (base) => ({
        ...base,
        directAudio: false,
        wasapiExclusive: false,
        enabled: true,
        preset: "nightcore",
        bands: [2.5, 1.0, 0.5, 2.0, 3.0, 3.5],
        speed: 1.25,
        pitchSemitones: 2,
        reverb: 0.15,
        studioClarity: false,
      }),
    },
    {
      id: "studio",
      label: "Studio",
      apply: (base) => ({
        ...base,
        directAudio: false,
        wasapiExclusive: false,
        enabled: true,
        preset: "studio",
        bands: [1.5, 0.5, 0.5, 1.5, 2.0, 2.5],
        speed: 1.0,
        pitchSemitones: 0,
        reverb: 0.12,
        studioClarity: true,
        normalize: true,
      }),
    },
  ];

  const SPEED_STOPS = [0.75, 1, 1.25, 1.5, 2];

  let dialogEl = $state<HTMLDialogElement | null>(null);
  let fx = $state<AudioEffects | null>(null);
  let error = $state("");
  let notice = $state("");

  onMount(() => {
    const element = dialogEl;
    const previous = document.activeElement as HTMLElement | null;
    element?.showModal();
    let active = true;
    void invoke<AudioEffects>("get_audio_effects")
      .then((value) => {
        if (active) fx = value;
      })
      .catch((e) => {
        if (active) error = errorText(e);
      });
    return () => {
      active = false;
      element?.close();
      previous?.focus();
    };
  });

  async function apply(next: AudioEffects) {
    fx = next;
    error = "";
    try {
      const saved = await invoke<AudioEffects>("set_audio_effects", {
        effects: next,
      });
      fx = saved;
      setCrossfadeSecs(saved.crossfadeSecs ?? 0);
      setAutoMix(Boolean(saved.automix));
      notice = t("Efek audio diterapkan.");
    } catch (e) {
      error = errorText(e);
    }
  }
</script>

<dialog
  bind:this={dialogEl}
  class="eq-dialog"
  aria-labelledby="eq-title"
  oncancel={(event) => {
    event.preventDefault();
    onClose();
  }}
>
  <div class="shelf-heading">
    <div>
      <h2 id="eq-title">{t("Equalizer & Audio")}</h2>
      <p>
        {t(
          "Atur karakter suara, normalisasi volume, dan kecepatan putar secara langsung.",
        )}
      </p>
    </div>
    <button type="button" onclick={onClose} aria-label={t("Tutup equalizer")}>
      ×
    </button>
  </div>

  {#if error}
    <p role="alert">{error}</p>
  {/if}
  {#if notice && !error}
    <p class="settings-notice" role="status">{notice}</p>
  {/if}

  {#if !fx}
    <p role="status">{t("Memuat…")}</p>
  {:else}
    <div class="eq-body">
      <div class="eq-section">
        <div class="eq-section-head">
          <strong>{t("Kualitas audio streaming")}</strong>
          <span class="eq-value-pill">
            {(fx.audioQuality ?? "highest") === "saver"
              ? t("Hemat Data")
              : (fx.audioQuality ?? "highest") === "standard"
                ? t("Standar")
                : t("Tertinggi (Opus)")}
          </span>
        </div>
        <div
          class="home-chips"
          role="group"
          aria-label={t("Kualitas audio streaming")}
          use:dragScroll
        >
          {#each [
            ["saver", "Hemat (≤96 kbps)"],
            ["standard", "Standar (≤160 kbps)"],
            ["highest", "Tertinggi (Opus / Hi-Res)"],
          ] as const as [id, label] (id)}
            <button
              type="button"
              aria-pressed={(fx.audioQuality ?? "highest") === id}
              onclick={() => void apply({ ...fx!, audioQuality: id })}
            >
              {t(label)}
            </button>
          {/each}
        </div>
      </div>

      <label class="settings-row">
        <span>
          <strong>{t("Hi-Res Studio Engine (Stereo Stage & Clarity)")}</strong>
          <small>
            {t(
              "Pemrosesan DSP 32-bit untuk memperluas panggung stereo, mengencangkan sub-bass, dan memperjernih detail vokal pada streaming YouTube.",
            )}
          </small>
        </span>
        <input
          type="checkbox"
          checked={Boolean(fx.studioClarity) && !fx.directAudio}
          onchange={(e) => {
            const on = e.currentTarget.checked;
            void apply({
              ...fx!,
              studioClarity: on,
              directAudio: on ? false : fx!.directAudio,
              wasapiExclusive: on ? false : fx!.wasapiExclusive,
            });
          }}
        />
      </label>

      <label class="settings-row">
        <span>
          <strong>{t("Mode Direct (Bit-Perfect Bypass)")}</strong>
          <small>
            {t(
              "Matikan seluruh filter DSP/EQ untuk suara murni tanpa pewarnaan — ideal untuk file lokal Lossless FLAC/WAV.",
            )}
          </small>
        </span>
        <input
          type="checkbox"
          checked={Boolean(fx.directAudio)}
          onchange={(e) => {
            const on = e.currentTarget.checked;
            void apply({
              ...fx!,
              directAudio: on,
              studioClarity: on ? false : fx!.studioClarity,
              wasapiExclusive: on ? fx!.wasapiExclusive : false,
            });
          }}
        />
      </label>

      <label class="settings-row">
        <span>
          <strong>{t("WASAPI Exclusive (Bit-Perfect DAC)")}</strong>
          <small>
            {t(
              "Kirim audio Lossless langsung ke DAC/headphone tanpa Windows Mixer. Otomatis mundur ke mode Shared saat panggilan suara/Discord aktif agar audio voice tidak berpindah ke speaker.",
            )}
          </small>
        </span>
        <input
          type="checkbox"
          checked={Boolean(fx.wasapiExclusive)}
          onchange={(e) => {
            const on = e.currentTarget.checked;
            void apply({
              ...fx!,
              wasapiExclusive: on,
              directAudio: on ? true : fx!.directAudio,
              studioClarity: on ? false : fx!.studioClarity,
            });
          }}
        />
      </label>

      <label class="settings-row">
        <span>
          <strong>{t("Kurangi Vokal (Mode Karaoke)")}</strong>
          <small>
            {t(
              "Meredam vokal utama di kanal tengah secara real-time agar instrumen lebih menonjol.",
            )}
          </small>
        </span>
        <input
          type="checkbox"
          checked={Boolean(fx.vocalRemover)}
          onchange={(e) =>
            void apply({ ...fx!, vocalRemover: e.currentTarget.checked })}
        />
      </label>

      <div class="eq-section">
        <div class="eq-section-head">
          <strong>{t("Preset Nuansa Instan")}</strong>
          <span class="eq-value-pill">
            {fx.preset === "slowed_reverb"
              ? "Slowed + Reverb"
              : fx.preset === "nightcore"
                ? "Nightcore"
                : fx.preset === "studio"
                  ? "Studio"
                  : t("Kustom / Normal")}
          </span>
        </div>
        <div class="home-chips" role="group" aria-label={t("Preset Nuansa Instan")} use:dragScroll>
          {#each VIBE_PRESETS as vibe (vibe.id)}
            <button
              type="button"
              aria-pressed={fx.preset === vibe.id || (vibe.id === "normal" && fx.preset === "flat" && (fx.reverb ?? 0) === 0 && fx.speed === 1)}
              onclick={() => void apply(vibe.apply(fx!))}
            >
              {vibe.label}
            </button>
          {/each}
        </div>
      </div>

      <div class="eq-section">
        <div class="eq-section-head">
          <strong>{t("Reverb (Ruang / Gema)")}</strong>
          <span class="eq-value-pill">
            {Math.round((fx.reverb ?? 0) * 100)}%
          </span>
        </div>
        <input
          aria-label={t("Reverb (Ruang / Gema)")}
          type="range"
          min="0"
          max="100"
          step="5"
          value={Math.round((fx.reverb ?? 0) * 100)}
          style={`--range-progress: ${Math.round((fx.reverb ?? 0) * 100)}%`}
          oninput={(e) => {
            const val = Number(e.currentTarget.value) / 100;
            void apply({
              ...fx!,
              reverb: val,
              directAudio: val > 0 ? false : fx!.directAudio,
            });
          }}
        />
      </div>

      <div class="eq-section">
        <div class="eq-section-head">
          <strong>{t("Transpose nada (Semitone)")}</strong>
          <span class="eq-value-pill">
            {(fx.pitchSemitones ?? 0) > 0
              ? `+${fx.pitchSemitones}`
              : (fx.pitchSemitones ?? 0)} st
          </span>
        </div>
        <input
          aria-label={t("Transpose nada (Semitone)")}
          type="range"
          min="-6"
          max="6"
          step="1"
          value={fx.pitchSemitones ?? 0}
          style={`--range-progress: ${(((fx.pitchSemitones ?? 0) + 6) / 12) * 100}%`}
          oninput={(e) =>
            void apply({
              ...fx!,
              pitchSemitones: Number(e.currentTarget.value),
            })}
        />
      </div>

      <label class="settings-row">
        <span>
          <strong>{t("Normalisasi volume")}</strong>
          <small>
            {t(
              "Menjaga kestabilan volume antar lagu YouTube agar tidak terlalu pelan atau keras.",
            )}
          </small>
        </span>
        <input
          type="checkbox"
          checked={fx.normalize}
          onchange={(e) =>
            void apply({
              ...fx!,
              normalize: e.currentTarget.checked,
              directAudio: e.currentTarget.checked ? false : fx!.directAudio,
            })}
        />
      </label>

      <div class="eq-section">
        <div class="eq-section-head">
          <strong>{t("Kecepatan putar")}</strong>
          <span class="eq-value-pill">{fx.speed.toFixed(2)}×</span>
        </div>
        <div class="eq-speed-row">
          <div class="home-chips" use:dragScroll>
            {#each SPEED_STOPS as val (val)}
              <button
                type="button"
                aria-pressed={Math.abs(fx.speed - val) < 0.01}
                onclick={() => void apply({ ...fx!, speed: val })}
              >
                {val}×
              </button>
            {/each}
          </div>
          <input
            aria-label={t("Kecepatan putar")}
            type="range"
            min="0.5"
            max="2"
            step="0.05"
            value={fx.speed}
            style={`--range-progress: ${((fx.speed - 0.5) / 1.5) * 100}%`}
            oninput={(e) =>
              void apply({ ...fx!, speed: Number(e.currentTarget.value) })}
          />
        </div>
      </div>

      <label class="settings-row">
        <span>
          <strong>{t("AutoMix (Transisi Pintar)")}</strong>
          <small>
            {t(
              "Gunakan kurva equal-power (S-curve) halus otomatis saat pergantian lagu agar transisi terasa mulus seperti DJ.",
            )}
          </small>
        </span>
        <input
          type="checkbox"
          checked={Boolean(fx.automix)}
          onchange={(e) =>
            void apply({
              ...fx!,
              automix: e.currentTarget.checked,
            })}
        />
      </label>

      <div class="eq-section">
        <div class="eq-section-head">
          <strong>{t("Crossfade antar lagu")}</strong>
          <span class="eq-value-pill">
            {(fx.crossfadeSecs ?? 0) === 0
              ? fx.automix
                ? t("Otomatis")
                : t("Mati")
              : `${fx.crossfadeSecs ?? 0}s`}
          </span>
        </div>
        <input
          aria-label={t("Crossfade antar lagu")}
          type="range"
          min="0"
          max="12"
          step="1"
          value={fx.crossfadeSecs ?? 0}
          style={`--range-progress: ${((fx.crossfadeSecs ?? 0) / 12) * 100}%`}
          oninput={(e) =>
            void apply({
              ...fx!,
              crossfadeSecs: Number(e.currentTarget.value),
            })}
        />
      </div>

      <label class="settings-row">
        <span>
          <strong>{t("Equalizer 6-Band")}</strong>
          <small>
            {t("Aktifkan preset atau sesuaikan tiap frekuensi secara manual.")}
          </small>
        </span>
        <input
          type="checkbox"
          checked={fx.enabled}
          onchange={(e) =>
            void apply({
              ...fx!,
              enabled: e.currentTarget.checked,
              directAudio: e.currentTarget.checked ? false : fx!.directAudio,
            })}
        />
      </label>

      <div class="eq-section">
        <div
          class="home-chips eq-presets"
          role="group"
          aria-label={t("Preset equalizer")}
          use:dragScroll
        >
          {#each PRESETS as preset (preset.id)}
            <button
              type="button"
              aria-pressed={fx.preset === preset.id}
              onclick={() =>
                void apply({
                  ...fx!,
                  enabled: true,
                  directAudio: false,
                  preset: preset.id,
                  bands: [...preset.bands] as AudioEffects["bands"],
                })}
            >
              {preset.label}
            </button>
          {/each}
        </div>

        <div class="eq-bands">
          {#each BAND_LABELS as label, idx (label)}
            {@const gain = fx.bands[idx]}
            {@const pct = ((gain + 12) / 24) * 100}
            <label class="eq-band-row">
              <span class="eq-band-freq">{label}</span>
              <input
                aria-label={`${label} dB`}
                type="range"
                min="-12"
                max="12"
                step="0.5"
                value={gain}
                disabled={!fx.enabled}
                style={`--range-progress: ${pct}%`}
                oninput={(e) => {
                  const bands = [...fx!.bands] as AudioEffects["bands"];
                  bands[idx] = Number(e.currentTarget.value);
                  void apply({
                    ...fx!,
                    enabled: true,
                    directAudio: false,
                    preset: "custom",
                    bands,
                  });
                }}
              />
              <output class="eq-band-db">
                {gain > 0 ? `+${gain.toFixed(1)}` : gain.toFixed(1)} dB
              </output>
            </label>
          {/each}
        </div>
      </div>

      <div class="import-actions">
        <button
          type="button"
          onclick={() =>
            void apply({
              enabled: false,
              preset: "flat",
              bands: [0, 0, 0, 0, 0, 0],
              normalize: false,
              speed: 1.0,
              crossfadeSecs: 0,
              audioQuality: "highest",
              directAudio: false,
              wasapiExclusive: false,
              automix: false,
              vocalRemover: false,
              pitchSemitones: 0,
              studioClarity: false,
              reverb: 0,
            })}
        >
          {t("Reset audio")}
        </button>
        <button type="button" class="primary-button" onclick={onClose}>
          {t("Selesai")}
        </button>
      </div>
    </div>
  {/if}
</dialog>
