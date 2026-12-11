<script lang="ts">
  import { invoke } from "@tauri-apps/api/core";
  import { errorText, t } from "./i18n.svelte";
  import type { Track } from "./playback.svelte";

  let {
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
  } = $props();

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

  let dialogEl = $state<HTMLDialogElement | null>(null);
  let canvasEl = $state<HTMLCanvasElement | null>(null);
  let selected = $state<number[]>([]);
  let themeId = $state<CardThemeId>("adaptive");
  let artworkImg = $state<HTMLImageElement | null>(null);
  let status = $state("");
  let error = $state("");

  const cleanLines = $derived(
    lines.map((l) => l.trim()).filter((l) => l.length > 0 && l !== "♪"),
  );
  const chosenLines = $derived(
    [...selected]
      .sort((a, b) => a - b)
      .map((i) => cleanLines[i])
      .filter(Boolean),
  );

  $effect(() => {
    if (!dialogEl) return;
    if (open && !dialogEl.open) dialogEl.showModal();
    if (!open && dialogEl.open) dialogEl.close();
  });

  $effect(() => {
    if (!open) return;
    status = "";
    error = "";
    const start = Math.max(
      0,
      Math.min(initialIndex, Math.max(0, cleanLines.length - 1)),
    );
    const picks: number[] = [];
    for (let i = start; i < Math.min(cleanLines.length, start + 3); i += 1) {
      picks.push(i);
    }
    selected = picks;
  });

  $effect(() => {
    const id = track?.id;
    if (!open || !id) return;
    let alive = true;
    artworkImg = null;
    void invoke<string>("fetch_artwork_data_url", { videoId: id })
      .then((dataUrl) => {
        if (!alive) return;
        const img = new Image();
        img.onload = () => {
          if (alive) artworkImg = img;
        };
        img.src = dataUrl;
      })
      .catch(() => {
        if (alive) artworkImg = null;
      });
    return () => {
      alive = false;
    };
  });

  $effect(() => {
    if (!open || !track || !canvasEl) return;
    const ctx = canvasEl.getContext("2d");
    if (!ctx) return;

    const W = 1080;
    const H = 1350;
    canvasEl.width = W;
    canvasEl.height = H;
    const theme = CARD_THEMES.find((c) => c.id === themeId) ?? CARD_THEMES[0];

    const grad = ctx.createLinearGradient(0, 0, W, H);
    grad.addColorStop(0, theme.bgA);
    grad.addColorStop(1, theme.bgB);
    ctx.fillStyle = grad;
    ctx.fillRect(0, 0, W, H);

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

    ctx.save();
    roundRectPath(ctx, 72, 72, W - 144, H - 144, 38);
    ctx.fillStyle = "rgba(18, 19, 22, 0.56)";
    ctx.fill();
    ctx.lineWidth = 2;
    ctx.strokeStyle = "rgba(255, 255, 255, 0.12)";
    ctx.stroke();
    ctx.restore();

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
    const artistLine =
      wrapLines(ctx, track.channel ?? "Sela Music", metaMaxW)[0] ?? "";
    ctx.fillText(artistLine, metaX, 192 + titleLines.length * 44 + 8);

    ctx.fillStyle = theme.accent;
    roundRectPath(ctx, pad, 336, 76, 6, 3);
    ctx.fill();

    const quotes =
      chosenLines.length > 0 ? chosenLines : [t("Pilih 1–4 baris lirik")];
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
  });

  function toggleLine(index: number) {
    if (selected.includes(index)) {
      selected = selected.filter((i) => i !== index);
    } else if (selected.length >= 4) {
      selected = [...selected.slice(1), index];
    } else {
      selected = [...selected, index];
    }
  }

  async function downloadPng() {
    if (!canvasEl || !track) return;
    try {
      const dataUrl = canvasEl.toDataURL("image/png");
      const safeName =
        track.title
          .replace(/[^a-zA-Z0-9 _-]+/g, "")
          .trim()
          .slice(0, 48) || "sela-lyric-card";
      const base64 = dataUrl.split(",")[1] ?? "";
      const sharedNatively = await invoke<boolean>("share_file", {
        filename: `${safeName}.png`,
        mimeType: "image/png",
        base64Data: base64,
      }).catch(() => false);
      if (sharedNatively) {
        status = t("Menu berbagi kartu lirik dibuka.");
        error = "";
        return;
      }
      const a = document.createElement("a");
      a.href = dataUrl;
      a.download = `${safeName}.png`;
      a.click();
      status = t("Kartu lirik PNG berhasil diunduh.");
      error = "";
    } catch (e) {
      error = errorText(e);
    }
  }

  async function copyImage() {
    if (!canvasEl) return;
    try {
      error = "";
      const blob = await new Promise<Blob | null>((resolve) =>
        canvasEl?.toBlob(resolve, "image/png"),
      );
      if (!blob) throw new Error("Gagal membuat gambar PNG.");
      if (navigator.clipboard && "ClipboardItem" in window) {
        await navigator.clipboard.write([
          new ClipboardItem({ "image/png": blob }),
        ]);
        status = t("Gambar kartu lirik disalin ke clipboard.");
      } else {
        await downloadPng();
      }
    } catch (e) {
      error = errorText(e);
    }
  }
</script>

{#if track}
  <dialog
    bind:this={dialogEl}
    class="lyric-card-dialog"
    aria-labelledby="lyric-card-title"
    onclose={onClose}
    oncancel={(e) => {
      e.preventDefault();
      onClose();
    }}
  >
    <div class="lyric-card-head">
      <div>
        <h2 id="lyric-card-title">{t("Bagikan Kartu Lirik")}</h2>
        <p>{t("Pilih 1–4 baris lirik dan tema kartu untuk dibagikan.")}</p>
      </div>
      <button
        type="button"
        class="icon-button"
        aria-label={t("Tutup")}
        onclick={onClose}
      >
        ✕
      </button>
    </div>

    <div class="lyric-card-body">
      <div class="lyric-card-preview-col">
        <canvas
          bind:this={canvasEl}
          class="lyric-card-canvas"
          aria-label={t("Pratinjau kartu lirik")}
        ></canvas>
        <div
          class="lyric-card-themes"
          role="group"
          aria-label={t("Tema kartu")}
        >
          {#each CARD_THEMES as item (item.id)}
            <button
              type="button"
              class={themeId === item.id ? "is-active" : undefined}
              onclick={() => (themeId = item.id)}
            >
              <span
                class="theme-dot"
                style={`background: linear-gradient(135deg, ${item.bgA}, ${item.accent})`}
              ></span>
              {item.label}
            </button>
          {/each}
        </div>
      </div>

      <div class="lyric-card-picker-col">
        <div class="lyric-card-picker-head">
          <strong>{t("Pilih baris lirik ({count}/4)", { count: selected.length })}</strong>
        </div>
        <div class="lyric-card-lines">
          {#each cleanLines as line, index (index)}
            {@const isSelected = selected.includes(index)}
            <button
              type="button"
              class={isSelected ? "lyric-pick-line is-selected" : "lyric-pick-line"}
              onclick={() => toggleLine(index)}
            >
              {line}
            </button>
          {/each}
        </div>
        {#if status}
          <p class="special-notice" role="status">{status}</p>
        {/if}
        {#if error}
          <p role="alert">{error}</p>
        {/if}
        <div class="lyric-card-actions">
          <button
            type="button"
            class="primary-button"
            disabled={chosenLines.length === 0}
            onclick={() => void downloadPng()}
          >
            {document.documentElement.dataset.platform === "android"
              ? t("Bagikan PNG")
              : t("Simpan PNG")}
          </button>
          <button
            type="button"
            class="secondary-action-btn"
            disabled={chosenLines.length === 0}
            onclick={() => void copyImage()}
          >
            {t("Salin Gambar")}
          </button>
        </div>
      </div>
    </div>
  </dialog>
{/if}
