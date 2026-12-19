import { playback } from "./playback.svelte";
import { settingsStore } from "./settings.svelte";

type AccentPair = { accent: string; onAccent: string };

const colorCache = new Map<string, AccentPair>();
let activeReqId = 0;

function rgbToReadableAccent(r: number, g: number, b: number): AccentPair {
  const rn = r / 255;
  const gn = g / 255;
  const bn = b / 255;
  const max = Math.max(rn, gn, bn);
  const min = Math.min(rn, gn, bn);
  const d = max - min;

  let h = 0;
  let s = 0;
  let l = (max + min) / 2;

  if (d > 0.0001) {
    s = l > 0.5 ? d / (2 - max - min) : d / (max + min);
    if (max === rn) h = ((gn - bn) / d + (gn < bn ? 6 : 0)) / 6;
    else if (max === gn) h = ((bn - rn) / d + 2) / 6;
    else h = ((rn - gn) / d + 4) / 6;
  }

  // Keep adaptive accent refined, vibrant, and always readable on dark studio surfaces
  const finalS = d < 0.06 ? 0.18 : Math.min(0.76, Math.max(0.46, s * 1.15));
  const finalL = Math.min(0.76, Math.max(0.66, l * 0.25 + 0.6));

  const hue2rgb = (p: number, q: number, t: number) => {
    let tt = t;
    if (tt < 0) tt += 1;
    if (tt > 1) tt -= 1;
    if (tt < 1 / 6) return p + (q - p) * 6 * tt;
    if (tt < 1 / 2) return q;
    if (tt < 2 / 3) return p + (q - p) * (2 / 3 - tt) * 6;
    return p;
  };

  const q = finalL < 0.5 ? finalL * (1 + finalS) : finalL + finalS - finalL * finalS;
  const p = 2 * finalL - q;
  const rr = Math.round(hue2rgb(p, q, h + 1 / 3) * 255);
  const gg = Math.round(hue2rgb(p, q, h) * 255);
  const bb = Math.round(hue2rgb(p, q, h - 1 / 3) * 255);

  const hex = `#${((rr << 16) | (gg << 8) | bb).toString(16).padStart(6, "0")}`;
  const lum = (0.299 * rr + 0.587 * gg + 0.114 * bb) / 255;
  return {
    accent: hex,
    onAccent: lum >= 0.52 ? "#0b1320" : "#f4f6fb",
  };
}

function sampleTrackAccent(videoId: string): Promise<AccentPair | null> {
  const cached = colorCache.get(videoId);
  if (cached) return Promise.resolve(cached);

  return new Promise((resolve) => {
    const img = new Image();
    img.crossOrigin = "anonymous";
    img.referrerPolicy = "no-referrer";
    img.onload = () => {
      try {
        const canvas = document.createElement("canvas");
        canvas.width = 16;
        canvas.height = 16;
        const ctx = canvas.getContext("2d", { willReadFrequently: true });
        if (!ctx) {
          resolve(null);
          return;
        }
        ctx.drawImage(img, 0, 0, 16, 16);
        const data = ctx.getImageData(0, 0, 16, 16).data;
        let rSum = 0;
        let gSum = 0;
        let bSum = 0;
        let wSum = 0;
        // Sample center rows (y = 3..12) to skip YouTube's 4:3 black letterbox bars
        for (let y = 3; y <= 12; y++) {
          for (let x = 1; x <= 14; x++) {
            const idx = (y * 16 + x) * 4;
            const pr = data[idx];
            const pg = data[idx + 1];
            const pb = data[idx + 2];
            const max = Math.max(pr, pg, pb);
            const min = Math.min(pr, pg, pb);
            // Ignore near-black or pure-white pixels
            if (max < 28 || min > 238) continue;
            const sat = (max - min) / 255;
            const weight = 0.25 + sat * sat * 4.0;
            rSum += pr * weight;
            gSum += pg * weight;
            bSum += pb * weight;
            wSum += weight;
          }
        }
        if (wSum <= 0) {
          resolve(null);
          return;
        }
        const pair = rgbToReadableAccent(rSum / wSum, gSum / wSum, bSum / wSum);
        if (colorCache.size > 120) {
          const firstKey = colorCache.keys().next().value;
          if (firstKey) colorCache.delete(firstKey);
        }
        colorCache.set(videoId, pair);
        resolve(pair);
      } catch {
        resolve(null);
      }
    };
    img.onerror = () => resolve(null);
    img.src = `https://i.ytimg.com/vi/${videoId}/hqdefault.jpg`;
  });
}

function applyPair(pair: AccentPair) {
  const root = document.documentElement;
  root.style.setProperty("--accent", pair.accent);
  root.style.setProperty("--on-accent", pair.onAccent);
}

export function syncAdaptiveAccentNow() {
  const enabled = Boolean(settingsStore.value?.appearance.adaptiveAccent);
  const trackId =
    playback.state?.track?.id ?? playback.current?.track.id ?? playback.selected?.id ?? null;

  const req = ++activeReqId;
  if (
    !enabled ||
    !trackId ||
    trackId.startsWith("local:") ||
    trackId.startsWith("content:")
  ) {
    return;
  }

  const cached = colorCache.get(trackId);
  if (cached) {
    applyPair(cached);
    return;
  }

  void sampleTrackAccent(trackId).then((pair) => {
    if (req !== activeReqId) return;
    if (!settingsStore.value?.appearance.adaptiveAccent) return;
    if (pair) applyPair(pair);
  });
}
