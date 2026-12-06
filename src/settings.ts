import { useEffect, useState } from "react";
import { invoke } from "@tauri-apps/api/core";
import { setLanguage } from "./i18n";
export type AppSettings = {
  language: "system" | "id" | "en";
  startup: boolean;
  notifications: boolean;
  closeToTray: boolean;
  recordHistory: boolean;
  initialMode: "audio" | "video";
  initialVolume: number;
  appearance: {
    accent: string;
    background: string;
    blur: number;
    opacity: number;
    radius: number;
    glow: number;
    textSize: number;
    animations: boolean;
  };
  hotkeys: {
    enabled: boolean;
    playPause: string;
    next: string;
    previous: string;
    volumeUp: string;
    volumeDown: string;
  };
};
let saved: AppSettings | null = null;
let request: Promise<AppSettings> | null = null;
function accentLuminance(hex: string): number {
  const m = /^#([0-9a-f]{6})$/i.exec(hex);
  if (!m) return 0.7;
  const n = parseInt(m[1], 16);
  const r = (n >> 16) & 255;
  const g = (n >> 8) & 255;
  const b = n & 255;
  return (0.299 * r + 0.587 * g + 0.114 * b) / 255;
}
function readableAccent(hex: string): string {
  const m = /^#([0-9a-f]{6})$/i.exec(hex);
  if (!m) return "#a8c9f5";
  const n = parseInt(m[1], 16);
  const r = (n >> 16) & 255;
  const g = (n >> 8) & 255;
  const b = n & 255;
  if (Math.max(r, g, b) < 48) return "#a8c9f5";
  const luminance = (0.299 * r + 0.587 * g + 0.114 * b) / 255;
  if (luminance >= 0.28) return hex;
  const lift = (c: number) => Math.round(c + (234 - c) * 0.52);
  return `#${((lift(r) << 16) | (lift(g) << 8) | lift(b)).toString(16).padStart(6, "0")}`;
}
export function applySettings(settings: AppSettings) {
  saved = settings;
  setLanguage(settings.language);
  const a = settings.appearance,
    root = document.documentElement;
  const effectiveAccent = readableAccent(a.accent);
  const onAccent = accentLuminance(effectiveAccent) >= 0.52 ? "#083256" : "#e3e2e6";
  for (const [key, value] of Object.entries({
    "--accent": effectiveAccent,
    "--on-accent": onAccent,
    "--bg": a.background,
    "--canvas": a.background,
    "--glass-blur": `${a.blur}px`,
    "--panel-opacity": String(a.opacity),
    "--panel-radius": `${a.radius}px`,
    "--glow": String(a.glow / 100),
    "--text-size": `${a.textSize}px`,
  }))
    root.style.setProperty(key, value);
  root.dataset.animations = String(a.animations);
  window.dispatchEvent(new Event("settings-changed"));
}
export function useSettings() {
  const [settings, setSettings] = useState(saved),
    [error, setError] = useState<unknown>(null);
  useEffect(() => {
    let active = true;
    const changed = () => setSettings(saved);
    window.addEventListener("settings-changed", changed);
    request ??= invoke<AppSettings>("get_app_settings")
      .then(async (value) => {
        const prevBg = value.appearance.background.toLowerCase();
        const prevAccent = value.appearance.accent.toLowerCase();
        if (
          localStorage.getItem("sela-stitch-theme-v1") !== "1" &&
          (prevBg === "#0f1729" || prevBg === "#1f1f1f") &&
          (prevAccent === "#a8ccf0" || prevAccent === "#fa2d48")
        ) {
          const migrated: AppSettings = {
            ...value,
            appearance: {
              ...value.appearance,
              accent: "#a8c9f5",
              background: "#121316",
            },
          };
          localStorage.setItem("sela-stitch-theme-v1", "1");
          const savedResult = await invoke<AppSettings>("save_app_settings", {
            settings: migrated,
          }).catch(() => migrated);
          applySettings(savedResult);
          return savedResult;
        }
        localStorage.setItem("sela-stitch-theme-v1", "1");
        applySettings(value);
        return value;
      })
      .catch((error) => {
        request = null;
        throw error;
      });
    void request.catch((error) => {
      if (active) setError(error);
    });
    return () => {
      active = false;
      window.removeEventListener("settings-changed", changed);
    };
  }, []);
  return {
    settings,
    error,
    save: async (value: AppSettings) => {
      const result = await invoke<AppSettings>("save_app_settings", {
        settings: value,
      });
      applySettings(result);
      setError(null);
    },
  };
}
