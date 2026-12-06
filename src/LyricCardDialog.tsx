import { useEffect, useMemo, useRef, useState } from "react";
import { invoke } from "@tauri-apps/api/core";
import { errorText, useTranslation } from "./i18n";
import type { Track } from "./playback";

type CardThemeId = "adaptive" | "midnight" | "ocean" | "sunset";

const CARD_THEMES: {
  id: CardThemeId;
  label: string;
  bgA: string;
  bgB: string;
  accent: string;
  text: string;
  sub: string;
}[] = [
  {
    id: "adaptive",
    label: "Adaptive Cover",
    bgA: "#161922",
    bgB: "#0D0E11",
    accent: "#A8C9F5",
    text: "#F3F4F8",
    sub: "#C3C6CF",
  },
  {
    id: "midnight",
    label: "Stitch Midnight",
    bgA: "#1A1C1E",
    bgB: "#0D0E11",
    accent: "#A8C9F5",
    text: "#E3E2E6",
    sub: "#A0A4AE",
  },
  {
    id: "ocean",
    label: "Ocean Navy",
    bgA: "#0B2948",
    bgB: "#081424",
    accent: "#90CAF9",
    text: "#F0F6FF",
    sub: "#B5CBE2",
  },
  {
    id: "sunset",
    label: "Warm Dusk",
    bgA: "#3D2129",
    bgB: "#181016",
    accent: "#F7B5A5",
    text: "#FFF3F0",
    sub: "#D8B9B3",
  },
];

function wrapLines(
  ctx: CanvasRenderingContext2D,
  text: string,
  maxWidth: number,
): string[] {
  const words = text.split(/\s+/).filter(Boolean);
  const out: string[] = [];
  let line = "";
  for (const word of words) {
    const candidate = line ? `${line} ${word}` : word;
    if (ctx.measureText(candidate).width <= maxWidth) {
      line = candidate;
    } else {
      if (line) out.push(line);
      line = word;
    }
  }
  if (line) out.push(line);
  return out;
}

function roundRectPath(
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

export function LyricCardDialog({
  open,
  onClose,
  track,
  lines,
  initialIndex = 0,
}: {
  open: boolean;
  onClose: () => void;
  track: Track | null;
  lines: string[];
  initialIndex?: number;
}) {
  const { t } = useTranslation();
  const dialogRef = useRef<HTMLDialogElement>(null);
  const canvasRef = useRef<HTMLCanvasElement>(null);
  const [selected, setSelected] = useState<number[]>([]);
  const [themeId, setThemeId] = useState<CardThemeId>("adaptive");
  const [artworkUrl, setArtworkUrl] = useState<string | null>(null);
  const [artworkImg, setArtworkImg] = useState<HTMLImageElement | null>(null);
  const [status, setStatus] = useState("");
  const [error, setError] = useState("");

  const cleanLines = useMemo(
    () => lines.map((l) => l.trim()).filter((l) => l.length > 0 && l !== "♪"),
    [lines],
  );

  useEffect(() => {
    const dialog = dialogRef.current;
    if (!dialog) return;
    if (open && !dialog.open) dialog.showModal();
    if (!open && dialog.open) dialog.close();
  }, [open]);

  useEffect(() => {
    if (!open) return;
    setStatus("");
    setError("");
    const start = Math.max(0, Math.min(initialIndex, Math.max(0, cleanLines.length - 1)));
    const picks: number[] = [];
    for (let i = start; i < Math.min(cleanLines.length, start + 3); i += 1) {
      picks.push(i);
    }
    setSelected(picks);
  }, [open, initialIndex, cleanLines.length]);

  useEffect(() => {
    if (!open || !track) return;
    let alive = true;
    setArtworkUrl(null);
    setArtworkImg(null);
    void invoke<string>("fetch_artwork_data_url", { videoId: track.id })
      .then((dataUrl) => {
        if (!alive) return;
        setArtworkUrl(dataUrl);
      })
      .catch(() => {
        if (!alive) return;
        setArtworkUrl(null);
      });
    return () => {
      alive = false;
    };
  }, [open, track?.id]);

  useEffect(() => {
    if (!artworkUrl) {
      setArtworkImg(null);
      return;
    }
    const img = new Image();
    img.onload = () => setArtworkImg(img);
    img.onerror = () => setArtworkImg(null);
    img.src = artworkUrl;
  }, [artworkUrl]);

  const chosenLines = useMemo(
    () =>
      [...selected]
        .sort((a, b) => a - b)
        .map((i) => cleanLines[i])
        .filter(Boolean),
    [selected, cleanLines],
  );

  useEffect(() => {
    if (!open || !track || !canvasRef.current) return;
    const canvas = canvasRef.current;
    const ctx = canvas.getContext("2d");
    if (!ctx) return;

    const W = 1080;
    const H = 1350;
    canvas.width = W;
    canvas.height = H;
    const theme = CARD_THEMES.find((c) => c.id === themeId) ?? CARD_THEMES[0];

    // Background gradient
    const grad = ctx.createLinearGradient(0, 0, W, H);
    grad.addColorStop(0, theme.bgA);
    grad.addColorStop(1, theme.bgB);
    ctx.fillStyle = grad;
    ctx.fillRect(0, 0, W, H);

    // Optional blurred cover backdrop for adaptive theme
    if (themeId === "adaptive" && artworkImg) {
      ctx.save();
      ctx.filter = "blur(64px) saturate(1.45) brightness(0.48)";
      const scale = Math.max(W / artworkImg.width, H / artworkImg.height) * 1.15;
      const dw = artworkImg.width * scale;
      const dh = artworkImg.height * scale;
      ctx.drawImage(artworkImg, (W - dw) / 2, (H - dh) / 2, dw, dh);
      ctx.restore();

      const overlay = ctx.createLinearGradient(0, 0, 0, H);
      overlay.addColorStop(0, "rgba(13,14,17,0.38)");
      overlay.addColorStop(0.55, "rgba(13,14,17,0.58)");
      overlay.addColorStop(1, "rgba(13,14,17,0.86)");
      ctx.fillStyle = overlay;
      ctx.fillRect(0, 0, W, H);
    }

    // Subtle glass card frame
    ctx.save();
    roundRectPath(ctx, 72, 72, W - 144, H - 144, 38);
    ctx.fillStyle = "rgba(18, 19, 22, 0.56)";
    ctx.fill();
    ctx.lineWidth = 2;
    ctx.strokeStyle = "rgba(255, 255, 255, 0.12)";
    ctx.stroke();
    ctx.restore();

    // Header: square cover + track metadata
    const pad = 128;
    const artSize = 140;
    ctx.save();
    roundRectPath(ctx, pad, 134, artSize, artSize, 18);
    ctx.clip();
    if (artworkImg) {
      const side = Math.min(artworkImg.width, artworkImg.height);
      const sx = (artworkImg.width - side) / 2;
      const sy = (artworkImg.height - side) / 2;
      ctx.drawImage(artworkImg, sx, sy, side, side, pad, 134, artSize, artSize);
    } else {
      ctx.fillStyle = "#292A2D";
      ctx.fillRect(pad, 134, artSize, artSize);
    }
    ctx.restore();

    const metaX = pad + artSize + 34;
    const metaMaxW = W - pad - metaX;
    ctx.fillStyle = theme.text;
    ctx.font = '700 36px "Red Hat Display", "Segoe UI", sans-serif';
    const titleLines = wrapLines(ctx, track.title, metaMaxW).slice(0, 2);
    titleLines.forEach((line, i) => {
      ctx.fillText(line, metaX, 188 + i * 44);
    });
    ctx.fillStyle = theme.sub;
    ctx.font = '500 28px "Commissioner", "Segoe UI", sans-serif';
    const artistLine = wrapLines(ctx, track.channel ?? "Sela Music", metaMaxW)[0] ?? "";
    ctx.fillText(artistLine, metaX, 192 + titleLines.length * 44 + 8);

    // Decorative quote accent bar
    ctx.fillStyle = theme.accent;
    roundRectPath(ctx, pad, 336, 76, 6, 3);
    ctx.fill();

    // Lyrics body
    const quotes = chosenLines.length > 0 ? chosenLines : [t("Pilih 1–4 baris lirik")];
    const fontSize = quotes.join(" ").length > 140 ? 48 : 58;
    ctx.font = `700 ${fontSize}px "Red Hat Display", "Segoe UI", sans-serif`;
    ctx.fillStyle = theme.text;
    const lineHeight = Math.round(fontSize * 1.38);
    let y = 430;
    const maxLyricY = H - 220;

    for (const rawLine of quotes) {
      const wrapped = wrapLines(ctx, rawLine, W - pad * 2);
      for (const wline of wrapped) {
        if (y > maxLyricY) break;
        ctx.fillText(wline, pad, y);
        y += lineHeight;
      }
      y += 18;
    }

    // Footer Sela watermark
    ctx.fillStyle = theme.accent;
    roundRectPath(ctx, pad, H - 186, 44, 44, 10);
    ctx.fill();
    ctx.fillStyle = "#083256";
    ctx.font = '800 26px "Red Hat Display", sans-serif';
    ctx.fillText("S", pad + 14, H - 154);

    ctx.fillStyle = theme.text;
    ctx.font = '700 28px "Red Hat Display", sans-serif';
    ctx.fillText("Sela", pad + 60, H - 155);

    ctx.fillStyle = theme.sub;
    ctx.font = '500 22px "Commissioner", sans-serif';
    ctx.fillText("selamusic.rifaldi.my.id", W - pad - 245, H - 156);
  }, [open, track, chosenLines, themeId, artworkImg, t]);

  function toggleLine(index: number) {
    setSelected((prev) => {
      if (prev.includes(index)) {
        return prev.filter((i) => i !== index);
      }
      if (prev.length >= 4) {
        return [...prev.slice(1), index];
      }
      return [...prev, index];
    });
  }

  async function downloadPng() {
    const canvas = canvasRef.current;
    if (!canvas || !track) return;
    try {
      const dataUrl = canvas.toDataURL("image/png");
      const safeName =
        track.title
          .replace(/[^a-zA-Z0-9 _-]+/g, "")
          .trim()
          .slice(0, 48) || "sela-lyric-card";
      const base64 = dataUrl.split(",")[1] ?? "";
      // On Android, invoke native Share Sheet (WhatsApp, IG Story, Files) directly!
      const sharedNatively = await invoke<boolean>("share_file", {
        filename: `${safeName}.png`,
        mimeType: "image/png",
        base64Data: base64,
      }).catch(() => false);
      if (sharedNatively) {
        setStatus(t("Menu berbagi kartu lirik dibuka."));
        setError("");
        return;
      }
      const a = document.createElement("a");
      a.href = dataUrl;
      a.download = `${safeName}.png`;
      a.click();
      setStatus(t("Kartu lirik PNG berhasil diunduh."));
      setError("");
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
        setStatus(t("Gambar kartu lirik disalin ke clipboard."));
      } else {
        downloadPng();
      }
    } catch (e) {
      setError(errorText(e));
    }
  }

  if (!track) return null;

  return (
    <dialog
      ref={dialogRef}
      className="lyric-card-dialog"
      aria-labelledby="lyric-card-title"
      onClose={onClose}
      onCancel={(e) => {
        e.preventDefault();
        onClose();
      }}
    >
      <div className="lyric-card-head">
        <div>
          <h2 id="lyric-card-title">{t("Bagikan Kartu Lirik")}</h2>
          <p>{t("Pilih 1–4 baris lirik dan tema kartu untuk dibagikan.")}</p>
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

      <div className="lyric-card-body">
        <div className="lyric-card-preview-col">
          <canvas
            ref={canvasRef}
            className="lyric-card-canvas"
            aria-label={t("Pratinjau kartu lirik")}
          />
          <div className="lyric-card-themes" role="group" aria-label={t("Tema kartu")}>
            {CARD_THEMES.map((item) => (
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
        </div>

        <div className="lyric-card-picker-col">
          <div className="lyric-card-picker-head">
            <strong>{t("Pilih baris lirik ({count}/4)", { count: selected.length })}</strong>
          </div>
          <div className="lyric-card-lines">
            {cleanLines.map((line, index) => {
              const isSelected = selected.includes(index);
              return (
                <button
                  key={index}
                  type="button"
                  className={isSelected ? "lyric-pick-line is-selected" : "lyric-pick-line"}
                  onClick={() => toggleLine(index)}
                >
                  {line}
                </button>
              );
            })}
          </div>
          {status && <p className="special-notice" role="status">{status}</p>}
          {error && <p role="alert">{error}</p>}
          <div className="lyric-card-actions">
            <button
              type="button"
              className="primary-button"
              disabled={chosenLines.length === 0}
              onClick={() => void downloadPng()}
            >
              {document.documentElement.dataset.platform === "android"
                ? t("Bagikan PNG")
                : t("Simpan PNG")}
            </button>
            <button
              type="button"
              className="secondary-action-btn"
              disabled={chosenLines.length === 0}
              onClick={() => void copyImage()}
            >
              {t("Salin Gambar")}
            </button>
          </div>
        </div>
      </div>
    </dialog>
  );
}
