export type AudioEffects = {
  enabled: boolean;
  preset: string;
  bands: [number, number, number, number, number, number];
  normalize: boolean;
  speed: number;
  crossfadeSecs?: number;
  audioQuality?: "saver" | "standard" | "highest" | "lossless";
  directAudio?: boolean;
  wasapiExclusive?: boolean;
  automix?: boolean;
  vocalRemover?: boolean;
  pitchSemitones?: number;
  studioClarity?: boolean;
  reverb?: number;
};
