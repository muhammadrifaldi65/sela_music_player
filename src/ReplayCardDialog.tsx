import { useEffect, useRef, useState } from "react";
import { invoke } from "@tauri-apps/api/core";
import { errorText, useTranslation } from "./i18n";

export type ReplayCardStats = {
  range: string;
  totalPlays: number;
  uniqueTracks: number;
  uniqueArtists: number;
  estimatedMinutes: number;
  peakHour: number | null;
  topTracks: {
    videoId: string;
    title: string;
    artist: string | null;
    plays: number;
  }[];
  topArtists: {
    artist: string;
    plays: number;
    coverVideoId: string;
  }[];
};

type ReplayThemeId = "midnight" | "aurora" | "crimson";

const THEMES: {
  id: ReplayThemeId;
  label: string;
  bgA: string;
  bgB: string;
  accent: string;
  accentSoft: string;
  text: string;
  muted: string;
}[] = [
  {
    id: "midnight",
    label: "Stitch Midnight",
    bgA: "#161B26",
    bgB: "#0A0B0F",
    accent: "#A8C9F5",
    accentSoft: "rgba(168, 201, 245, 0.16)",
    text: "#F3F4F8",
    muted: "#A6ABB8",
  },
  {
    id: "aurora",
    label: "Deep Emerald",
    bgA: "#0E2D2C",
    bgB: "#091114",
    accent: "#7EE2B8",
    accentSoft: "rgba(126, 226, 184, 0.16)",
    text: "#EFFBF6",
    muted: "#A4C4BC",
  },
  {
    id: "crimson",
    label: "Velvet Dusk",
    bgA: "#351B28",
    bgB: "#100B12",
    accent: "#F7B5A5",
    accentSoft: "rgba(247, 181, 165, 0.16)",
    text: "#FFF3F0",
    muted: "#CEB2B8",
  },
];

function roundRect(
  ctx: CanvasRenderingContext2D,
  x: number,
  y: number,
  w: number,
  h: number,
  r: number,
) {
  ctx.beginPath();
  ctx.moveTo(x + r, y);
  ctx.arcTo(x + w, y, x + w, y + h, r);
  ctx.arcTo(x + w, y + h, x, y + h, r);
  ctx.arcTo(x, y + h, x, y, r);
  ctx.arcTo(x, y, x + w, y, r);
  ctx.closePath();
}

function fitText(ctx: CanvasRenderingContext2D, text: string, maxW: number): string {
  if (ctx.measureText(text).width <= maxW) return text;
  let cut = text;
  while (cut.length > 1 && ctx.measureText(`${cut}…`).width > maxW) {
    cut = cut.slice(0, -1);
  }
  return `${cut}…`;
}

export function ReplayCardDialog({
  open,
  onClose,
  stats,
  rangeLabel,
}: {
  open: boolean;
  onClose: () => void;
  stats: ReplayCardStats;
  rangeLabel: string;
}) {
  const { t } = useTranslation();
  const dialogRef = useRef<HTMLDialogElement>(null);
  const canvasRef = useRef<HTMLCanvasElement>(null);
  const [themeId, setThemeId] = useState<ReplayThemeId>("midnight");
  const [artworkImg, setArtworkImg] = useState<HTMLImageElement | null>(null);
  const [status, setStatus] = useState("");
  const [error, setError] = useState("");

  const heroVideoId =
    stats.topTracks[0]?.videoId ?? stats.topArtists[0]?.coverVideoId ?? null;

  useEffect(() => {
    const dialog = dialogRef.current;
    if (!dialog) return;
    if (open && !dialog.open) dialog.showModal();
    if (!open && dialog.open) dialog.close();
  }, [open]);

  useEffect(() => {
    if (!open || !heroVideoId) return;
    let alive = true;
    setStatus("");
    setError("");
    setArtworkImg(null);
    void invoke<string>("fetch_artwork_data_url", { videoId: heroVideoId })
      .then((dataUrl) => {
        if (!alive) return;
        const img = new Image();
        img.onload = () => {
          if (alive) setArtworkImg(img);
        };
        img.src = dataUrl;
      })
      .catch(() => {});
    return () => {
      alive = false;
    };
  }, [open, heroVideoId]);

  useEffect(() => {
    if (!open || !canvasRef.current) return;
    const canvas = canvasRef.current;
    const ctx = canvas.getContext("2d");
    if (!ctx) return;

    const W = 1080;
    const H = 1350;
    canvas.width = W;
    canvas.height = H;

    const theme = THEMES.find((item) => item.id === themeId) ?? THEMES[0];

    // Background gradient
    const bg = ctx.createLinearGradient(0, 0, W, H);
    bg.addColorStop(0, theme.bgA);
    bg.addColorStop(1, theme.bgB);
    ctx.fillStyle = bg;
    ctx.fillRect(0, 0, W, H);

    // Subtle blurred cover ambient backdrop
    if (artworkImg) {
      ctx.save();
      ctx.filter = "blur(72px) saturate(1.4) brightness(0.42)";
      const scale = Math.max(W / artworkImg.width, H / artworkImg.height) * 1.15;
      const dw = artworkImg.width * scale;
      const dh = artworkImg.height * scale;
      ctx.drawImage(artworkImg, (W - dw) / 2, (H - dh) / 2, dw, dh);
      ctx.restore();

      const veil = ctx.createLinearGradient(0, 0, 0, H);
      veil.addColorStop(0, "rgba(10,11,15,0.45)");
      veil.addColorStop(0.55, "rgba(10,11,15,0.68)");
      veil.addColorStop(1, "rgba(10,11,15,0.92)");
      ctx.fillStyle = veil;
      ctx.fillRect(0, 0, W, H);
    }

    // Outer frame
    ctx.save();
    roundRect(ctx, 64, 64, W - 128, H - 128, 40);
    ctx.fillStyle = "rgba(16, 18, 23, 0.72)";
    ctx.fill();
    ctx.strokeStyle = "rgba(255, 255, 255, 0.12)";
    ctx.lineWidth = 2;
    ctx.stroke();
    ctx.restore();

    // Header brand + range pill
    ctx.fillStyle = theme.accent;
    ctx.font = "700 26px 'Segoe UI', system-ui, sans-serif";
    ctx.fillText("SELA REPLAY", 120, 148);

    ctx.font = "600 22px 'Segoe UI', system-ui, sans-serif";
    const rangeText = rangeLabel.toUpperCase();
    const pillW = ctx.measureText(rangeText).width + 44;
    roundRect(ctx, W - 120 - pillW, 114, pillW, 46, 23);
    ctx.fillStyle = theme.accentSoft;
    ctx.fill();
    ctx.fillStyle = theme.accent;
    ctx.fillText(rangeText, W - 120 - pillW + 22, 145);

    // Big hero cover + main KPI
    const heroY = 200;
    if (artworkImg) {
      ctx.save();
      roundRect(ctx, 120, heroY, 210, 210, 24);
      ctx.clip();
      const s = Math.max(210 / artworkImg.width, 210 / artworkImg.height);
      const sw = artworkImg.width * s;
      const sh = artworkImg.height * s;
      ctx.drawImage(artworkImg, 120 + (210 - sw) / 2, heroY + (210 - sh) / 2, sw, sh);
      ctx.restore();
    } else {
      roundRect(ctx, 120, heroY, 210, 210, 24);
      ctx.fillStyle = theme.accentSoft;
      ctx.fill();
    }

    const kpiX = 368;
    ctx.fillStyle = theme.muted;
    ctx.font = "600 24px 'Segoe UI', system-ui, sans-serif";
    ctx.fillText(t("Estimasi waktu"), kpiX, heroY + 42);

    const hours = Math.floor(stats.estimatedMinutes / 60);
    const mins = stats.estimatedMinutes % 60;
    const durationText =
      hours > 0
        ? mins > 0
          ? `${hours}j ${mins}m`
          : `${hours} jam`
        : `${stats.estimatedMinutes} mnt`;
    ctx.fillStyle = theme.text;
    ctx.font = "800 72px 'Segoe UI', system-ui, sans-serif";
    ctx.fillText(durationText, kpiX, heroY + 124);

    ctx.fillStyle = theme.muted;
    ctx.font = "600 25px 'Segoe UI', system-ui, sans-serif";
    const metaLine = `${stats.totalPlays} ${t("Total putar")} · ${stats.uniqueTracks} ${t("Lagu unik")} · ${stats.uniqueArtists} ${t("Artis unik")}`;
    ctx.fillText(fitText(ctx, metaLine, W - kpiX - 116), kpiX, heroY + 180);

    // Top 5 tracks section
    let y = 474;
    ctx.fillStyle = theme.accent;
    ctx.font = "700 24px 'Segoe UI', system-ui, sans-serif";
    ctx.fillText(t("Top Lagu").toUpperCase(), 120, y);
    y += 28;

    const topFive = stats.topTracks.slice(0, 5);
    topFive.forEach((track, idx) => {
      roundRect(ctx, 120, y, W - 240, 86, 18);
      ctx.fillStyle = idx === 0 ? theme.accentSoft : "rgba(255,255,255,0.04)";
      ctx.fill();

      ctx.fillStyle = idx === 0 ? theme.accent : theme.muted;
      ctx.font = "800 30px 'Segoe UI', system-ui, sans-serif";
      ctx.fillText(`0${idx + 1}`, 148, y + 54);

      ctx.fillStyle = theme.text;
      ctx.font = "700 27px 'Segoe UI', system-ui, sans-serif";
      ctx.fillText(fitText(ctx, track.title, W - 460), 212, y + 39);

      ctx.fillStyle = theme.muted;
      ctx.font = "500 21px 'Segoe UI', system-ui, sans-serif";
      ctx.fillText(
        fitText(ctx, track.artist ?? "YouTube Music", W - 460),
        212,
        y + 68,
      );

      ctx.fillStyle = theme.accent;
      ctx.font = "700 24px 'Segoe UI', system-ui, sans-serif";
      const playLabel = `${track.plays}×`;
      const pw = ctx.measureText(playLabel).width;
      ctx.fillText(playLabel, W - 148 - pw, y + 52);

      y += 100;
    });

    // Top 3 artists row
    y += 24;
    ctx.fillStyle = theme.accent;
    ctx.font = "700 24px 'Segoe UI', system-ui, sans-serif";
    ctx.fillText(t("Top Artis").toUpperCase(), 120, y);
    y += 24;

    const topThree = stats.topArtists.slice(0, 3);
    const colGap = 18;
    const colW = (W - 240 - colGap * 2) / 3;
    topThree.forEach((artist, idx) => {
      const cx = 120 + idx * (colW + colGap);
      roundRect(ctx, cx, y, colW, 118, 18);
      ctx.fillStyle = "rgba(255,255,255,0.05)";
      ctx.fill();

      ctx.fillStyle = theme.accent;
      ctx.font = "700 20px 'Segoe UI', system-ui, sans-serif";
      ctx.fillText(`#${idx + 1}`, cx + 20, y + 36);

      ctx.fillStyle = theme.text;
      ctx.font = "700 24px 'Segoe UI', system-ui, sans-serif";
      ctx.fillText(fitText(ctx, artist.artist, colW - 40), cx + 20, y + 72);

      ctx.fillStyle = theme.muted;
      ctx.font = "500 19px 'Segoe UI', system-ui, sans-serif";
      ctx.fillText(`${artist.plays}×`, cx + 20, y + 100);
    });

    // Footer signature
    ctx.fillStyle = theme.muted;
    ctx.font = "600 22px 'Segoe UI', system-ui, sans-serif";
    const peak =
      stats.peakHour !== null
        ? `${t("Jam paling aktif")} ${String(stats.peakHour).padStart(2, "0")}:00`
        : "Sela Music Player";
    ctx.fillText(peak, 120, H - 108);

    const sig = "sela · by PGM Community";
    const sw = ctx.measureText(sig).width;
    ctx.fillStyle = theme.accent;
    ctx.fillText(sig, W - 120 - sw, H - 108);
  }, [open, stats, rangeLabel, themeId, artworkImg, t]);

  async function saveOrSharePng() {
    const canvas = canvasRef.current;
    if (!canvas) return;
    try {
      setError("");
      const dataUrl = canvas.toDataURL("image/png");
      const base64 = dataUrl.split(",")[1] ?? "";
      const filename = `sela-replay-${stats.range}.png`;
      const sharedNatively = await invoke<boolean>("share_file", {
        filename,
        mimeType: "image/png",
        base64Data: base64,
      }).catch(() => false);
      if (sharedNatively) {
        setStatus(t("Menu berbagi kartu Replay dibuka."));
        return;
      }
      const a = document.createElement("a");
      a.href = dataUrl;
      a.download = filename;
      a.click();
      setStatus(t("Kartu Replay PNG berhasil diunduh."));
    } catch (e) {
      setError(errorText(e));
    }
  }

  async function copyImage() {
    const canvas = canvasRef.current;
    if (!canvas) return;
    try {
      setError("");
      const blob = await new Promise<Blob | null>((resolve) =>
        canvas.toBlob(resolve, "image/png"),
      );
      if (!blob) throw new Error("Gagal membuat gambar PNG.");
      if (navigator.clipboard && "ClipboardItem" in window) {
        await navigator.clipboard.write([
          new ClipboardItem({ "image/png": blob }),
        ]);
        setStatus(t("Gambar kartu Replay disalin ke clipboard."));
      } else {
        await saveOrSharePng();
      }
    } catch (e) {
      setError(errorText(e));
    }
  }

  return (
    <dialog
      ref={dialogRef}
      className="replay-card-dialog"
      aria-labelledby="replay-card-title"
      onClose={onClose}
      onCancel={(e) => {
        e.preventDefault();
        onClose();
      }}
    >
      <div className="lyric-card-head">
        <div>
          <h2 id="replay-card-title">{t("Bagikan Kartu Replay")}</h2>
          <p>{t("Poster statistik 1080×1350 siap bagikan ke Instagram Story atau WhatsApp.")}</p>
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

      <div className="replay-card-preview">
        <canvas
          ref={canvasRef}
          className="lyric-card-canvas"
          aria-label={t("Pratinjau kartu Replay")}
        />
        <div className="lyric-card-themes" role="group" aria-label={t("Tema kartu")}>
          {THEMES.map((item) => (
            <button
              key={item.id}
              type="button"
              className={themeId === item.id ? "is-active" : undefined}
              onClick={() => setThemeId(item.id)}
            >
              <span
                className="theme-dot"
                style={{
                  background: `linear-gradient(135deg, ${item.bgA}, ${item.accent})`,
                }}
              />
              {item.label}
            </button>
          ))}
        </div>
        {status && (
          <p className="special-notice" role="status">
            {status}
          </p>
        )}
        {error && <p role="alert">{error}</p>}
        <div className="lyric-card-actions">
          <button
            type="button"
            className="primary-button"
            onClick={() => void saveOrSharePng()}
          >
            {document.documentElement.dataset.platform === "android"
              ? t("Bagikan PNG")
              : t("Simpan PNG")}
          </button>
          <button
            type="button"
            className="secondary-action-btn"
            onClick={() => void copyImage()}
          >
            {t("Salin Gambar")}
          </button>
        </div>
      </div>
    </dialog>
  );
}
