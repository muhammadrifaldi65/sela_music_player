<script lang="ts">
  import { untrack } from "svelte";
  import { invoke } from "@tauri-apps/api/core";
  import { playback } from "./playback.svelte";
  import {
    lyricStore,
    selectLyricProvider,
    searchLyricsOverride,
  } from "./lyricState.svelte";
  import LyricCardDialog from "./LyricCardDialog.svelte";
  import { i18n, t } from "./i18n.svelte";

  const errorMessages: Record<string, string> = {
    metadata: "Metadata belum cukup untuk mencari lirik.",
    response: "Respons lirik tidak valid.",
    cooldown: "Penyedia lirik meminta jeda. Coba lagi nanti.",
  };

  const sourceMenuId = `lyric-src-${Math.random().toString(36).slice(2, 8)}`;

  let seekError = $state("");
  let sourcesOpen = $state(false);
  let cardOpen = $state(false);
  let showTranslate = $state(false);
  let translating = $state(false);
  let translatedLines = $state<
    { original: string; translated: string; romanized?: string | null }[] | null
  >(null);
  let offset = $state(0);
  let pending = $state(false);
  let sourceError = $state("");
  let title = $state("");
  let artist = $state("");
  let sourceButton = $state<HTMLButtonElement | null>(null);
  let scrollEl = $state<HTMLDivElement | null>(null);
  let working = false;

  async function changeSource(action: () => Promise<void>) {
    if (working || !lyricStore.trackId) return;
    working = true;
    pending = true;
    sourceError = "";
    try {
      await action();
    } catch (error) {
      sourceError = String(error);
    } finally {
      working = false;
      pending = false;
    }
  }

  $effect(() => {
    const _id = lyricStore.trackId;
    seekError = "";
    offset = 0;
    sourceError = "";
    translatedLines = null;
    const currentTrack = untrack(() => playback.selected ?? playback.current?.track);
    title = currentTrack?.title ?? "";
    artist = currentTrack?.channel ?? "";
  });

  $effect(() => {
    const trackId = lyricStore.trackId;
    const locale = i18n.locale;
    const linesCount = lyricStore.lines.length;
    if (!showTranslate || !trackId) return;
    const sourceLines =
      linesCount > 0
        ? lyricStore.lines.map((l) => l.text || "♪")
        : (lyricStore.result?.plainLyrics ?? "")
            .split(/\r?\n/)
            .map((l) => l.trim())
            .filter(Boolean);
    if (!sourceLines.length) return;
    let alive = true;
    translating = true;
    void invoke<
      { original: string; translated: string; romanized?: string | null }[]
    >("translate_lyric_lines", {
      trackId,
      lines: sourceLines,
      targetLang: locale === "en" ? "en" : "id",
    })
      .then((rows) => {
        if (alive) translatedLines = rows;
      })
      .catch((err) => {
        if (alive) sourceError = String(err);
      })
      .finally(() => {
        if (alive) translating = false;
      });
    return () => {
      alive = false;
    };
  });

  const polledPosition = $derived(playback.state?.position ?? 0);
  const paused = $derived(Boolean(playback.state?.paused));
  let smoothPos = $state(untrack(() => playback.state?.position ?? 0));
  let lastTrackForClock: string | null = null;
  let lastPolledForClock = untrack(() => playback.state?.position ?? 0);
  let didInitialScroll = false;

  // Monotonic drift-corrected 60fps clock (prevents backwards flicker on 400ms IPC polls)
  $effect(() => {
    const tid = lyricStore.trackId;
    const base = polledPosition;
    const isPaused = paused;
    const trackChanged = tid !== lastTrackForClock;
    lastTrackForClock = tid;

    if (trackChanged) {
      didInitialScroll = false;
    }

    if (isPaused) {
      smoothPos = base;
      lastPolledForClock = base;
      return;
    }

    const current = untrack(() => smoothPos);
    const drift = base - current;
    // Snap cleanly on mount/track change or real user seek (> 0.45s); otherwise stay monotonic and blend gently
    const startPos =
      trackChanged || Math.abs(drift) > 0.45 || base < lastPolledForClock - 0.35
        ? base
        : current;
    lastPolledForClock = base;
    smoothPos = startPos;

    // Gentle catch-up rate (0.92x to 1.08x) eliminates drift without any visible jump
    const rate =
      trackChanged || Math.abs(drift) > 0.45
        ? 1
        : Math.max(0.92, Math.min(1.08, 1 + drift * 0.45));

    const anchor = performance.now();
    let raf = 0;
    const tick = () => {
      smoothPos = startPos + ((performance.now() - anchor) / 1000) * rate;
      raf = requestAnimationFrame(tick);
    };
    raf = requestAnimationFrame(tick);
    return () => cancelAnimationFrame(raf);
  });

  const position = $derived(smoothPos);
  const lines = $derived(lyricStore.lines);
  const result = $derived(lyricStore.result);
  const track = $derived(playback.selected ?? playback.current?.track ?? null);
  const canSeek = $derived(
    track?.id === lyricStore.trackId &&
      playback.state?.track?.id === lyricStore.trackId &&
      !playback.loading &&
      !playback.state?.loading,
  );

  const message = $derived(
    lyricStore.status === "idle"
      ? t("Putar lagu untuk melihat lirik.")
      : lyricStore.status === "loading"
        ? t("Mencari lirik…")
        : lyricStore.status === "unavailable"
          ? t("Lirik tidak tersedia untuk lagu ini.")
          : lyricStore.status === "error"
            ? t(
                errorMessages[lyricStore.error ?? ""] ??
                  "Penyedia lirik sedang tidak tersedia.",
              )
            : result?.instrumental
              ? t("Instrumental")
              : "",
  );

  const active = $derived.by(() => {
    let idx = -1;
    for (let i = 0; i < lines.length; i++) {
      if (canSeek && lines[i].time + offset <= position) idx = i;
      else break;
    }
    return idx;
  });

  $effect(() => {
    const idx = active;
    const panel = scrollEl;
    const _len = lines.length;
    if (idx < 0 || !panel || _len === 0) return;

    const instant = !didInitialScroll;
    let raf1 = 0;
    let raf2 = 0;
    const centerActive = (attempt: number) => {
      const line = panel.querySelector<HTMLButtonElement>('button[aria-current="true"]');
      if (!line) return;
      if (panel.clientHeight === 0 && attempt < 2) {
        raf2 = requestAnimationFrame(() => centerActive(attempt + 1));
        return;
      }
      const top =
        line.getBoundingClientRect().top -
        panel.getBoundingClientRect().top +
        panel.scrollTop -
        panel.clientHeight / 2 +
        line.clientHeight / 2;
      panel.scrollTo({
        top: Math.max(0, top),
        behavior:
          instant || document.documentElement.dataset.animations === "false"
            ? "auto"
            : "smooth",
      });
      didInitialScroll = true;
    };
    raf1 = requestAnimationFrame(() => centerActive(0));
    return () => {
      cancelAnimationFrame(raf1);
      cancelAnimationFrame(raf2);
    };
  });

  function translationSub(index: number, original: string): string {
    if (!showTranslate || !translatedLines?.[index]) return "";
    const row = translatedLines[index];
    return [
      row.romanized,
      row.translated &&
      row.translated.toLowerCase() !== original.trim().toLowerCase()
        ? row.translated
        : "",
    ]
      .filter(Boolean)
      .join(" · ");
  }
</script>

<section
  class="lyrics-panel"
  style={track
    ? `--artwork: url("https://i.ytimg.com/vi/${track.id}/hqdefault.jpg")`
    : undefined}
  aria-label={t("Lirik")}
>
  <h2 class="sr-only">{t("Lirik")}</h2>
  {#if message}
    <p role="status">{message}</p>
  {/if}
  {#if seekError}
    <p role="alert">
      {t("Gagal memindahkan posisi pemutaran.")} {seekError}
    </p>
  {/if}

  {#if lines.length > 0}
    <div class="lyrics-scroll" bind:this={scrollEl}>
      {#if canSeek && active === -1 && position < lines[0].time + offset}
        <div class="lyric-interlude" aria-hidden="true">
          <span></span>
          <span></span>
          <span></span>
        </div>
      {/if}
      {#each lines as line, index (index)}
        {@const distance = active >= 0 ? Math.abs(index - active) : Math.min(index, 4)}
        {@const lineState =
          active < 0
            ? "upcoming"
            : index < active
              ? "past"
              : index === active
                ? "active"
                : "upcoming"}
        {@const sub = translationSub(index, line.text)}
        <button
          aria-current={index === active ? "true" : undefined}
          class={index === active ? "lyric active" : "lyric"}
          data-distance={Math.min(distance, 4)}
          data-state={lineState}
          disabled={!canSeek}
          onclick={() => {
            const target = Math.max(0, line.time + offset);
            smoothPos = target;
            lastPolledForClock = target;
            void invoke("seek", { seconds: target })
              .then(() => {
                seekError = "";
              })
              .catch((e) => {
                seekError = String(e);
              });
          }}
        >
          {#if line.words && line.words.length > 0 && index === active}
            <span class="lyric-words">
              {#each line.words as word, wIdx (wIdx)}
                {@const wStart = word.start + offset}
                {@const wEnd = Math.max(wStart + 0.08, word.end + offset)}
                {@const pct = position <= wStart ? 0 : position >= wEnd ? 100 : ((position - wStart) / (wEnd - wStart)) * 100}
                <span
                  class={`lyric-word ${pct >= 100 ? "is-sung" : pct > 0 ? "is-singing" : ""} ${word.bg ? "is-bg-word" : ""}`}
                  style={pct > 0 && pct < 100 ? `--wp: ${pct.toFixed(1)}%` : undefined}
                >{word.text}</span>
              {/each}
            </span>
          {:else}
            <span>{line.text || "♪"}</span>
          {/if}
          {#if sub}
            <small class="lyric-translation">{sub}</small>
          {/if}
        </button>
      {/each}
    </div>
  {:else}
    <p class="plain-lyrics">{result?.plainLyrics ?? ""}</p>
  {/if}

  <footer class="lyrics-footer">
    <div class="lyrics-footer-bar">
      <button
        bind:this={sourceButton}
        aria-expanded={sourcesOpen}
        aria-controls={sourceMenuId}
        disabled={!lyricStore.trackId}
        onclick={() => (sourcesOpen = !sourcesOpen)}
      >
        {t("Sumber lirik")}:
        {lyricStore.providers?.find((p) => p.id === lyricStore.resolvedProvider)?.name ??
          lyricStore.resolvedProvider ??
          t("Otomatis")}
        · {lyricStore.wordSynced
          ? t("Per kata")
          : lines.length
            ? t("Sinkron")
            : t("Tanpa sinkronisasi")}
      </button>

      {#if (lines.length > 0 || !!result?.plainLyrics?.trim()) && track}
        <div class="lyrics-footer-actions">
          <button
            type="button"
            class="lyric-share-btn"
            onclick={() => window.dispatchEvent(new Event("open-fullscreen-lyrics"))}
          >
            <svg
              width="14"
              height="14"
              viewBox="0 0 24 24"
              fill="none"
              stroke="currentColor"
              stroke-width="2"
              stroke-linecap="round"
              stroke-linejoin="round"
              aria-hidden="true"
            >
              <path d="M15 3h6v6M9 21H3v-6M21 3l-7 7M3 21l7-7" />
            </svg>
            {t("Layar Penuh Lirik")}
          </button>
          <button
            type="button"
            class={`lyric-share-btn ${showTranslate ? "is-active" : ""}`}
            aria-pressed={showTranslate}
            onclick={() => (showTranslate = !showTranslate)}
          >
            {translating ? t("Menerjemahkan…") : t("Terjemahan / Romaji")}
          </button>
          {#if document.documentElement.dataset.platform !== "android"}
            <button
              type="button"
              class="lyric-share-btn"
              onclick={() => {
                window.dispatchEvent(new Event("toggle-now-playing"));
                setTimeout(() => window.dispatchEvent(new Event("open-karaoke")), 80);
              }}
            >
              {t("Mode Karaoke")}
            </button>
          {/if}
          <button
            type="button"
            class="lyric-share-btn"
            onclick={() => (cardOpen = true)}
          >
            <svg
              width="14"
              height="14"
              viewBox="0 0 24 24"
              fill="none"
              stroke="currentColor"
              stroke-width="2"
              stroke-linecap="round"
              stroke-linejoin="round"
              aria-hidden="true"
            >
              <rect x="3" y="3" width="18" height="18" rx="3" />
              <path d="M7 9h10M7 13h7M7 17h4" />
            </svg>
            {t("Bagikan kartu lirik")}
          </button>
        </div>
      {/if}
    </div>

    {#if sourcesOpen}
      <!-- svelte-ignore a11y_no_noninteractive_element_interactions -->
      <section
        id={sourceMenuId}
        class="lyrics-source-menu"
        aria-label={t("Sumber lirik")}
        aria-busy={pending}
        onkeydown={(event) => {
          if (event.key !== "Escape") return;
          event.preventDefault();
          event.stopPropagation();
          sourcesOpen = false;
          sourceButton?.focus();
        }}
      >
        <h3>{t("Sumber lirik")}</h3>
        <p>{t("Pilihan berlaku untuk lagu ini. Otomatis mengutamakan lirik sinkron.")}</p>
        {#each [{ id: "automatic", name: t("Otomatis"), status: "", synced: false }, ...(lyricStore.providers ?? [])] as provider (provider.id)}
          <div class="lyric-provider">
            <label>
              <input
                type="radio"
                name={`lyric-provider-${sourceMenuId}`}
                value={provider.id}
                checked={(lyricStore.selectedProvider ?? "automatic") === provider.id}
                disabled={pending}
                onchange={() => void changeSource(() => selectLyricProvider(provider.id))}
              />
              {provider.name}
            </label>
            <small>
              {provider.synced
                ? t("Sinkron")
                : provider.status === "loading"
                  ? t("Mencari…")
                  : provider.status === "unavailable"
                    ? t("Tidak ditemukan")
                    : provider.status === "error"
                      ? t("Tidak terjangkau")
                      : provider.status === "ready"
                        ? t("Tanpa sinkronisasi")
                        : ""}
            </small>
            {#if provider.status === "error" || provider.status === "unavailable"}
              <button
                disabled={pending}
                aria-label={`${t("Coba lagi")}: ${provider.name}`}
                onclick={() =>
                  void changeSource(() => selectLyricProvider(provider.id, true))}
              >
                {t("Coba lagi")}
              </button>
            {/if}
          </div>
        {/each}

        <label class="lyric-timing">
          {t("Timing (detik)")}
          <input
            aria-label={t("Timing (detik)")}
            type="number"
            min="-30"
            max="30"
            step="0.1"
            value={offset}
            onchange={(event) => {
              const value = event.currentTarget.valueAsNumber;
              if (Number.isFinite(value)) offset = Math.max(-30, Math.min(30, value));
            }}
          />
        </label>
        <p>{t("Nilai positif menunda lirik agar sesuai vokal.")}</p>

        <details class="lyric-correction">
          <summary>{t("Lagu salah? Cari berdasarkan judul")}</summary>
          <form
            onsubmit={(event) => {
              event.preventDefault();
              if (title.trim() && artist.trim()) {
                void changeSource(() =>
                  searchLyricsOverride(title.trim(), artist.trim()),
                );
              }
            }}
          >
            <input
              aria-label={t("Judul lagu")}
              placeholder={t("Judul lagu")}
              bind:value={title}
              maxlength={500}
              required
            />
            <input
              aria-label={t("Artis")}
              placeholder={t("Artis")}
              bind:value={artist}
              maxlength={500}
              required
            />
            <button disabled={pending || !title.trim() || !artist.trim()}>
              {t("Cari lirik")}
            </button>
          </form>
        </details>
        {#if sourceError}
          <p role="alert">{sourceError}</p>
        {/if}
      </section>
    {/if}
  </footer>

  <LyricCardDialog
    open={cardOpen}
    onClose={() => (cardOpen = false)}
    {track}
    lines={lines.length > 0
      ? lines.map((l) => l.text)
      : (result?.plainLyrics ?? "").split(/\r?\n/)}
    initialIndex={active >= 0 ? active : 0}
  />
</section>
