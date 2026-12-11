<script lang="ts">
  import { i18n, t } from "./i18n.svelte";
  import SelaIcon from "./SelaIcon.svelte";
  import {
    previewButtonLabel,
    previewSlotText,
    type DiscordConfig,
    type PreviewTrack,
  } from "./discordConfig";

  let {
    cfg,
    track,
    enabled,
    paused = false,
    position = 0,
    duration = 0,
  }: {
    cfg: DiscordConfig;
    track: PreviewTrack;
    enabled: boolean;
    paused?: boolean;
    position?: number;
    duration?: number;
  } = $props();

  const indonesian = $derived(i18n.locale === "id");
  const appName = $derived(cfg.appName.trim() || "Sela");
  const isYt = $derived(
    !track.local &&
      track.videoId.length === 11 &&
      /^[A-Za-z0-9_-]{11}$/.test(track.videoId),
  );
  const line1 = $derived(
    previewSlotText(cfg.line1, track, appName, paused, indonesian) ??
      track.title,
  );
  const line2 = $derived(
    previewSlotText(cfg.line2, track, appName, paused, indonesian),
  );
  const line3 = $derived(
    cfg.cover && isYt
      ? previewSlotText(cfg.line3, track, appName, paused, indonesian)
      : null,
  );
  const statusText = $derived(
    cfg.hideDetails
      ? appName
      : cfg.statusLine === "line1"
        ? line1
        : cfg.statusLine === "line2"
          ? (line2 ?? line1)
          : appName,
  );

  const offAir = $derived(!enabled || (paused && !cfg.showPaused));
  const showBar = $derived(
    cfg.timestamps && duration > 0 && !(paused && cfg.showPaused),
  );
  const link1 = $derived(cfg.linkLine1 && isYt);
  const link2 = $derived(cfg.linkLine2 && isYt && !!line2);
  const linkCover = $derived(cfg.linkCover && isYt);

  const buttons = $derived.by(() => {
    const out: string[] = [];
    for (const kind of [cfg.button1, cfg.button2]) {
      if (kind === "listen" && !isYt) continue;
      const label = previewButtonLabel(kind, indonesian);
      if (label) out.push(label);
    }
    return out;
  });

  const art = $derived(
    track.thumbnail ??
      (isYt ? `https://i.ytimg.com/vi/${track.videoId}/hqdefault.jpg` : ""),
  );
  const showBadge = $derived(cfg.cover && isYt && cfg.badge);
  const pct = $derived(
    duration > 0 ? Math.min(100, Math.max(0, (position / duration) * 100)) : 0,
  );

  function clock(secs: number) {
    const s = Math.max(0, Math.floor(secs));
    return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, "0")}`;
  }
</script>

<div class="dc-preview-wrap">
  <h4 class="dc-preview-sublabel">{t("Kartu profil")}</h4>
  <div class={`dc-preview-stage ${offAir ? "is-off-air" : ""}`}>
    <div class="dc-card" aria-label={t("Pratinjau kartu Discord")}>
      <div class="dc-card-header">
        <span class="dc-card-listening">Listening to {appName}</span>
        <svg
          class="dc-card-dots"
          width="15"
          height="15"
          viewBox="0 0 24 24"
          fill="currentColor"
          aria-hidden="true"
        >
          <circle cx="5" cy="12" r="2" />
          <circle cx="12" cy="12" r="2" />
          <circle cx="19" cy="12" r="2" />
        </svg>
      </div>

      {#if !cfg.hideDetails}
        <div class="dc-card-body">
          {#if cfg.cover && isYt}
            <div
              class={`dc-card-art ${linkCover ? "is-linked" : ""}`}
              title={line3 ?? undefined}
            >
              {#if art}
                <img src={art} alt="" draggable="false" />
              {:else}
                <div class="dc-card-art-fallback">
                  <SelaIcon size={26} />
                </div>
              {/if}
              {#if showBadge}
                <span class="dc-card-badge" title={appName}>
                  <SelaIcon size={16} />
                </span>
              {/if}
            </div>
          {/if}

          <div class="dc-card-meta">
            <div class={`dc-line1 ${link1 ? "is-linked" : ""}`}>{line1}</div>
            {#if line2}
              <div class={`dc-line2 ${link2 ? "is-linked" : ""}`}>{line2}</div>
            {/if}
            {#if line3}
              <div class="dc-line3">{line3}</div>
            {/if}
            {#if showBar}
              <div class="dc-bar-row">
                <span class="dc-time">{clock(position)}</span>
                <div class="dc-bar-track">
                  <div class="dc-bar-fill" style={`width: ${pct}%`}></div>
                </div>
                <span class="dc-time">{clock(duration)}</span>
              </div>
            {/if}
          </div>
        </div>
      {/if}

      {#if buttons.length > 0 && !cfg.hideDetails}
        <div class="dc-buttons">
          {#each buttons as label, i (i)}
            <div class="dc-btn-mock">{label}</div>
          {/each}
        </div>
      {/if}
    </div>

    <h4 class="dc-preview-sublabel dc-member-heading">
      {t("Status di daftar anggota")}
    </h4>
    <div class="dc-member-row">
      <div class="dc-member-avatar" aria-hidden="true">
        <SelaIcon size={18} />
        <span class="dc-online-dot"></span>
      </div>
      <div class="dc-member-info">
        <div class="dc-member-name">{t("Kamu")}</div>
        <div class="dc-member-status">
          <svg
            width="11"
            height="11"
            viewBox="0 0 24 24"
            fill="none"
            stroke="currentColor"
            stroke-width="2.2"
            stroke-linecap="round"
            stroke-linejoin="round"
            aria-hidden="true"
          >
            <path d="M9 18V5l12-2v13" />
            <circle cx="6" cy="18" r="3" />
            <circle cx="18" cy="16" r="3" />
          </svg>
          <span>Listening to <strong>{statusText}</strong></span>
        </div>
      </div>
    </div>
  </div>

  {#if offAir}
    <p class="dc-off-air-note">
      {enabled
        ? t("Lagu sedang dijeda — kartu disembunyikan sampai diputar lagi.")
        : t("Discord Rich Presence nonaktif — aktifkan untuk menampilkan di profilmu.")}
    </p>
  {/if}
</div>
