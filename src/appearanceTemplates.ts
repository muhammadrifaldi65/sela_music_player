export type ThemePresetId =
  | "liquid_glass"
  | "obsidian"
  | "midnight"
  | "sakura"
  | "emerald"
  | "sunset"
  | "nordic"
  | "oled"
  | "custom";

export type LayoutStyleId = "classic" | "compact" | "editorial";
export type CardStyleId = "soft" | "sharp" | "glass";
export type ScrubberStyleId = "minimal" | "glow" | "waveform";
export type FontPresetId = "modern" | "editorial" | "mono";
export type CoverStyleId = "rounded" | "vinyl" | "disc";
export type LyricsPresetId = "aurora" | "vinyl" | "oled" | "crt";

export type ThemeTemplate = {
  id: Exclude<ThemePresetId, "custom">;
  name: string;
  tagline: string;
  accent: string;
  background: string;
  surface: string;
  blur: number;
  opacity: number;
  radius: number;
  glow: number;
  ambientGlow: boolean;
};

export const THEME_TEMPLATES: ThemeTemplate[] = [
  {
    id: "liquid_glass",
    name: "Apple Liquid Glass",
    tagline: "Kaca cair bening berkilau ala Apple Music",
    accent: "#c4ddff",
    background: "#090b10",
    surface: "#181d28",
    blur: 36,
    opacity: 0.62,
    radius: 18,
    glow: 26,
    ambientGlow: true,
  },
  {
    id: "obsidian",
    name: "Obsidian Studio",
    tagline: "Gelap elegan khas Sela",
    accent: "#a8c9f5",
    background: "#121316",
    surface: "#1c1f24",
    blur: 24,
    opacity: 0.9,
    radius: 12,
    glow: 12,
    ambientGlow: false,
  },
  {
    id: "oled",
    name: "Pure OLED",
    tagline: "Hitam pekat hemat layar AMOLED",
    accent: "#e2e8f0",
    background: "#000000",
    surface: "#0d0e11",
    blur: 20,
    opacity: 0.96,
    radius: 14,
    glow: 10,
    ambientGlow: false,
  },
  {
    id: "midnight",
    name: "Midnight Violet",
    tagline: "Ungu malam atmosferik",
    accent: "#c4a8ff",
    background: "#0f0e1b",
    surface: "#1a182d",
    blur: 28,
    opacity: 0.86,
    radius: 16,
    glow: 24,
    ambientGlow: true,
  },
  {
    id: "sakura",
    name: "Sakura Dusk",
    tagline: "Hangat lembut nuansa mawar",
    accent: "#f9a8c9",
    background: "#161116",
    surface: "#231a22",
    blur: 26,
    opacity: 0.88,
    radius: 16,
    glow: 20,
    ambientGlow: true,
  },
  {
    id: "emerald",
    name: "Emerald Noir",
    tagline: "Hijau zamrud hi-fi bersih",
    accent: "#6ee7b7",
    background: "#0c1512",
    surface: "#15231e",
    blur: 24,
    opacity: 0.9,
    radius: 12,
    glow: 16,
    ambientGlow: false,
  },
  {
    id: "sunset",
    name: "Sunset Vinyl",
    tagline: "Amber hangat ala piringan hitam",
    accent: "#fbbf77",
    background: "#16110d",
    surface: "#241c16",
    blur: 24,
    opacity: 0.9,
    radius: 10,
    glow: 18,
    ambientGlow: true,
  },
  {
    id: "nordic",
    name: "Arctic Slate",
    tagline: "Biru dingin jernih & modern",
    accent: "#7dd3fc",
    background: "#0f151d",
    surface: "#19222e",
    blur: 28,
    opacity: 0.86,
    radius: 14,
    glow: 18,
    ambientGlow: false,
  },
];

export const LAYOUT_OPTIONS: {
  id: LayoutStyleId;
  name: string;
  desc: string;
}[] = [
  {
    id: "classic",
    name: "Klasik",
    desc: "Proporsi seimbang",
  },
  {
    id: "compact",
    name: "Ringkas",
    desc: "Lebih padat & cepat",
  },
  {
    id: "editorial",
    name: "Editorial",
    desc: "Artwork besar & lega",
  },
];

export const CARD_STYLE_OPTIONS: {
  id: CardStyleId;
  name: string;
  desc: string;
}[] = [
  {
    id: "soft",
    name: "Lembut",
    desc: "Sudut modern membulat",
  },
  {
    id: "sharp",
    name: "Tegas",
    desc: "Gaya studio kotak",
  },
  {
    id: "glass",
    name: "Kaca",
    desc: "Frosted glass berkilau",
  },
];

export const SCRUBBER_STYLE_OPTIONS: {
  id: ScrubberStyleId;
  name: string;
  desc: string;
}[] = [
  {
    id: "minimal",
    name: "Minimalis",
    desc: "Garis tipis bersih",
  },
  {
    id: "glow",
    name: "Neon Glow",
    desc: "Kilau lembut ikut aksen",
  },
  {
    id: "waveform",
    name: "Waveform",
    desc: "Pola bilah sinyal audio",
  },
];

export const FONT_PRESET_OPTIONS: {
  id: FontPresetId;
  name: string;
  desc: string;
  sample: string;
}[] = [
  {
    id: "modern",
    name: "Modern Sans",
    desc: "Geometris bersih khas Sela",
    sample: "Aa",
  },
  {
    id: "editorial",
    name: "Editorial Serif",
    desc: "Klasik bergaya majalah musik",
    sample: "Aa",
  },
  {
    id: "mono",
    name: "Studio Mono",
    desc: "Presisi teknikal hi-fi",
    sample: "01",
  },
];

export const COVER_STYLE_OPTIONS: {
  id: CoverStyleId;
  name: string;
  desc: string;
}[] = [
  {
    id: "rounded",
    name: "Klasik",
    desc: "Sampul album modern",
  },
  {
    id: "vinyl",
    name: "Vinyl Sleeve",
    desc: "Piringan hitam mengintip",
  },
  {
    id: "disc",
    name: "Spinning Disc",
    desc: "Piringan bundar berputar",
  },
];

export const LYRICS_STAGE_PRESETS: {
  id: LyricsPresetId;
  name: string;
  desc: string;
  swatch: string;
}[] = [
  {
    id: "aurora",
    name: "Aurora",
    desc: "Cahaya mengalir 60fps",
    swatch: "linear-gradient(135deg, #76341a, #183476, #6c1636)",
  },
  {
    id: "vinyl",
    name: "Vinyl",
    desc: "Piringan hitam berputar",
    swatch: "radial-gradient(circle, #383842 22%, #111116 55%, #050508 100%)",
  },
  {
    id: "oled",
    name: "OLED",
    desc: "Hitam murni kontras tinggi",
    swatch: "linear-gradient(135deg, #000000, #16181f)",
  },
  {
    id: "crt",
    name: "CRT",
    desc: "Retro phosphor lo-fi",
    swatch: "linear-gradient(135deg, #2b1808, #8c4d18, #0e0804)",
  },
];
