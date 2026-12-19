use rusqlite::{Connection, OptionalExtension};
use serde::{Deserialize, Serialize};

pub const BAND_FREQS: [u32; 6] = [60, 230, 910, 3600, 7500, 14000];

fn default_audio_quality() -> String {
    "highest".into()
}

#[derive(Serialize, Deserialize, Clone, Debug, PartialEq)]
#[serde(rename_all = "camelCase")]
pub struct AudioEffects {
    pub enabled: bool,
    pub preset: String,
    pub bands: [f64; 6],
    pub normalize: bool,
    pub speed: f64,
    #[serde(default)]
    pub crossfade_secs: u8,
    #[serde(default = "default_audio_quality")]
    pub audio_quality: String,
    #[serde(default)]
    pub direct_audio: bool,
    #[serde(default)]
    pub wasapi_exclusive: bool,
    #[serde(default)]
    pub automix: bool,
    #[serde(default)]
    pub vocal_remover: bool,
    #[serde(default)]
    pub pitch_semitones: i8,
    #[serde(default)]
    pub studio_clarity: bool,
    #[serde(default)]
    pub reverb: f64,
}

impl Default for AudioEffects {
    fn default() -> Self {
        Self {
            enabled: false,
            preset: "flat".into(),
            bands: [0.0; 6],
            normalize: false,
            speed: 1.0,
            crossfade_secs: 0,
            audio_quality: default_audio_quality(),
            direct_audio: false,
            wasapi_exclusive: false,
            automix: false,
            vocal_remover: false,
            pitch_semitones: 0,
            studio_clarity: false,
            reverb: 0.0,
        }
    }
}

pub fn initialize(db: &Connection) -> rusqlite::Result<()> {
    db.execute_batch(
        "CREATE TABLE IF NOT EXISTS desktop_audio_effects(id INTEGER PRIMARY KEY CHECK(id=1), json TEXT NOT NULL);",
    )
}

pub fn validate(fx: &AudioEffects) -> Result<(), String> {
    if !fx.speed.is_finite() || !(0.5..=2.0).contains(&fx.speed) {
        return Err("Kecepatan putar harus antara 0.5x dan 2.0x.".into());
    }
    if fx.preset.is_empty()
        || fx.preset.len() > 32
        || !fx
            .preset
            .bytes()
            .all(|b| b.is_ascii_alphanumeric() || b == b'_' || b == b'-')
    {
        return Err("Nama preset equalizer tidak valid.".into());
    }
    for gain in fx.bands {
        if !gain.is_finite() || !(-12.0..=12.0).contains(&gain) {
            return Err("Gain equalizer harus antara -12 dB dan +12 dB.".into());
        }
    }
    if fx.crossfade_secs > 12 {
        return Err("Durasi crossfade harus antara 0 dan 12 detik.".into());
    }
    if !matches!(fx.audio_quality.as_str(), "saver" | "standard" | "highest" | "lossless") {
        return Err("Pilihan kualitas audio tidak valid.".into());
    }
    if !(-6..=6).contains(&fx.pitch_semitones) {
        return Err("Transpose nada harus antara -6 dan +6 semitone.".into());
    }
    if !fx.reverb.is_finite() || !(0.0..=1.0).contains(&fx.reverb) {
        return Err("Intensitas reverb harus antara 0% dan 100%.".into());
    }
    Ok(())
}

pub fn read(db: &Connection) -> AudioEffects {
    let raw: Option<String> = db
        .query_row(
            "SELECT json FROM desktop_audio_effects WHERE id=1",
            [],
            |r| r.get(0),
        )
        .optional()
        .ok()
        .flatten();
    raw.and_then(|s| serde_json::from_str::<AudioEffects>(&s).ok())
        .filter(|fx| validate(fx).is_ok())
        .unwrap_or_default()
}

pub fn persist(db: &Connection, fx: &AudioEffects) -> Result<(), String> {
    validate(fx)?;
    let raw = serde_json::to_string(fx).map_err(|e| e.to_string())?;
    db.execute(
        "INSERT INTO desktop_audio_effects VALUES(1,?1) ON CONFLICT(id) DO UPDATE SET json=excluded.json",
        [raw],
    )
    .map_err(|e| e.to_string())?;
    Ok(())
}

pub fn build_af_string(fx: &AudioEffects) -> String {
    // Direct / Bit-Perfect bypass disables all DSP filters for uncolored audio output,
    // unless Karaoke Vocal Remover or Pitch Transpose is explicitly active.
    if (fx.direct_audio || fx.wasapi_exclusive) && !fx.vocal_remover && fx.pitch_semitones == 0 {
        return String::new();
    }
    let mut filters = Vec::new();
    if fx.vocal_remover {
        // Center-channel phase cancellation reduces dead-center lead vocals cleanly across all libmpv builds.
        filters.push("pan=stereo|c0=c0-0.95*c1|c1=c1-0.95*c0".into());
    }
    if fx.pitch_semitones != 0 {
        let factor = 2.0_f64.powf(fx.pitch_semitones as f64 / 12.0);
        let shifted_rate = (48000.0 * factor).round() as u32;
        let tempo_comp = (1.0 / factor).clamp(0.5, 2.0);
        filters.push(format!(
            "aresample=48000,asetrate={shifted_rate},aresample=48000,atempo={tempo_comp:.5}"
        ));
    }
    if !fx.direct_audio && !fx.wasapi_exclusive {
        if fx.enabled {
            for (freq, gain) in BAND_FREQS.iter().zip(fx.bands.iter()) {
                if gain.abs() >= 0.05 {
                    filters.push(format!("equalizer=f={freq}:t=q:w=1.1:g={gain:.1}"));
                }
            }
        }
        if fx.studio_clarity {
            // Hi-Res Studio Clarity: subtle stereo soundstage widening via pan + crisp treble air & tight low-end definition.
            filters.push("pan=stereo|c0=1.12*c0-0.12*c1|c1=1.12*c1-0.12*c0".into());
            filters.push("equalizer=f=65:t=q:w=1.2:g=1.8".into());
            filters.push("equalizer=f=3200:t=q:w=1.4:g=1.4".into());
            filters.push("equalizer=f=11500:t=q:w=1.3:g=2.4".into());
        }
        if fx.reverb >= 0.05 {
            let wet = (0.18 + fx.reverb * 0.42).clamp(0.18, 0.60);
            let tail = (wet * 0.62).clamp(0.10, 0.42);
            filters.push(format!("aecho=0.8:0.88:55|115:{wet:.2}|{tail:.2}"));
        }
        if fx.normalize {
            filters.push("dynaudnorm=f=150:g=15:p=0.9:m=5".into());
        }
    }
    if filters.is_empty() {
        String::new()
    } else {
        format!("lavfi=[{}]", filters.join(","))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn builds_clean_mpv_filter_chain_and_validates_bounds() {
        let mut fx = AudioEffects::default();
        assert_eq!(build_af_string(&fx), "");
        fx.normalize = true;
        assert_eq!(build_af_string(&fx), "lavfi=[dynaudnorm=f=150:g=15:p=0.9:m=5]");
        fx.enabled = true;
        fx.bands = [5.0, 2.5, 0.0, -1.5, 0.0, 3.0];
        let af = build_af_string(&fx);
        assert!(af.contains("equalizer=f=60:t=q:w=1.1:g=5.0"));
        assert!(af.contains("equalizer=f=3600:t=q:w=1.1:g=-1.5"));
        assert!(af.contains("dynaudnorm=f=150:g=15:p=0.9:m=5"));

        fx.speed = 3.0;
        assert!(validate(&fx).is_err());
        fx.speed = 1.25;
        fx.bands[0] = 20.0;
        assert!(validate(&fx).is_err());
        fx.bands[0] = 5.0;
        fx.crossfade_secs = 13;
        assert!(validate(&fx).is_err());
        fx.crossfade_secs = 5;
        assert!(validate(&fx).is_ok());
    }

    #[test]
    fn persists_and_reads_audio_effects() {
        let db = Connection::open_in_memory().unwrap();
        initialize(&db).unwrap();
        assert_eq!(read(&db), AudioEffects::default());
        let custom = AudioEffects {
            enabled: true,
            preset: "bass_boost".into(),
            bands: [6.0, 4.0, 1.0, 0.0, 1.0, 2.0],
            normalize: true,
            speed: 1.15,
            crossfade_secs: 4,
            audio_quality: "highest".into(),
            direct_audio: true,
            wasapi_exclusive: true,
            automix: true,
            vocal_remover: false,
            pitch_semitones: 0,
            studio_clarity: false,
            reverb: 0.0,
        };
        assert_eq!(build_af_string(&custom), "");
        persist(&db, &custom).unwrap();
        assert_eq!(read(&db), custom);

        let mut studio = AudioEffects::default();
        studio.studio_clarity = true;
        studio.reverb = 0.65;
        let studio_af = build_af_string(&studio);
        assert!(studio_af.contains("pan=stereo|c0=1.12*c0-0.12*c1"));
        assert!(studio_af.contains("aecho=0.8:0.88:55|115:"));

        let mut karaoke = AudioEffects::default();
        karaoke.vocal_remover = true;
        karaoke.pitch_semitones = -2;
        assert!(validate(&karaoke).is_ok());
        let kaf = build_af_string(&karaoke);
        assert!(kaf.contains("pan=stereo"));
        assert!(kaf.contains("asetrate="));
        assert!(kaf.contains("atempo="));
        karaoke.pitch_semitones = 9;
        assert!(validate(&karaoke).is_err());
    }
}
