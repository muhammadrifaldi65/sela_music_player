<script lang="ts">
  import { invoke } from "@tauri-apps/api/core";
  import { playTrack } from "./playback.svelte";
  import { errorText, t } from "./i18n.svelte";
  import ReplayCardDialog, { type ReplayCardStats } from "./ReplayCardDialog.svelte";

  const RANGES = [
    { id: "week", label: "Minggu ini" },
    { id: "month", label: "Bulan ini" },
    { id: "all", label: "Semua waktu" },
  ] as const;

  function formatMinutes(minutes: number) {
    if (minutes < 60) return t("{min} mnt", { min: minutes });
    const h = Math.floor(minutes / 60);
    const m = minutes % 60;
    return m > 0
      ? t("{hr} jam {min} mnt", { hr: h, min: m })
      : t("{hr} jam", { hr: h });
  }

  let range = $state<"week" | "month" | "all">("month");
  let stats = $state<ReplayCardStats | null>(null);
  let error = $state("");
  let loading = $state(true);
  let shareOpen = $state(false);

  $effect(() => {
    const activeRange = range;
    let active = true;
    const load = () => {
      loading = true;
      void invoke<ReplayCardStats>("listening_stats", { range: activeRange })
        .then((res) => {
          if (active) {
            stats = res;
            error = "";
          }
        })
        .catch((e) => {
          if (active) error = errorText(e);
        })
        .finally(() => {
          if (active) loading = false;
        });
    };
    load();
    window.addEventListener("history-changed", load);
    return () => {
      active = false;
      window.removeEventListener("history-changed", load);
    };
  });

  const maxTrackPlays = $derived(stats?.topTracks[0]?.plays ?? 1);
</script>

<section class="replay-view" aria-busy={loading}>
  <div class="replay-header">
    <div>
      <h3>Sela Replay</h3>
      <p>{t("Ringkasan statistik mendengarkan pribadi yang disimpan di perangkat ini.")}</p>
    </div>
    <div class="replay-header-controls">
      <div class="home-chips" role="group" aria-label={t("Rentang waktu")}>
        {#each RANGES as item (item.id)}
          <button
            type="button"
            aria-pressed={range === item.id}
            onclick={() => (range = item.id)}
          >
            {t(item.label)}
          </button>
        {/each}
      </div>
      {#if stats && stats.totalPlays > 0}
        <button
          type="button"
          class="secondary-action-btn"
          onclick={() => (shareOpen = true)}
        >
          ✦ {t("Bagikan Kartu Replay")}
        </button>
      {/if}
    </div>
  </div>

  {#if error}
    <p role="alert">{error}</p>
  {/if}

  {#if !loading && stats && stats.totalPlays === 0}
    <p>
      {t(
        "Belum ada statistik pada rentang ini. Putar beberapa lagu untuk melihat Replay-mu.",
      )}
    </p>
  {/if}

  {#if stats && stats.totalPlays > 0}
    <div class="replay-kpi-grid">
      <article class="replay-kpi">
        <span>{t("Total putar")}</span>
        <strong>{stats.totalPlays}</strong>
      </article>
      <article class="replay-kpi">
        <span>{t("Estimasi waktu")}</span>
        <strong>{formatMinutes(stats.estimatedMinutes)}</strong>
      </article>
      <article class="replay-kpi">
        <span>{t("Lagu unik")}</span>
        <strong>{stats.uniqueTracks}</strong>
      </article>
      <article class="replay-kpi">
        <span>{t("Artis unik")}</span>
        <strong>{stats.uniqueArtists}</strong>
      </article>
    </div>

    {#if stats.peakHour !== null}
      <p class="replay-peak-pill">
        {t("Jam paling aktif")}:
        <strong>{`${String(stats.peakHour).padStart(2, "0")}:00`}</strong>
      </p>
    {/if}

    {#if stats.topTracks.length > 0}
      <div class="replay-section">
        <h4>{t("Top Lagu")}</h4>
        <ol class="replay-track-list">
          {#each stats.topTracks as track, idx (track.videoId)}
            <li>
              <button
                type="button"
                class="replay-track-row"
                onclick={() =>
                  void playTrack({
                    id: track.videoId,
                    title: track.title,
                    channel: track.artist,
                  }).catch((e) => {
                    error = errorText(e);
                  })}
              >
                <span class="replay-rank">{idx + 1}</span>
                <img
                  src={`https://i.ytimg.com/vi/${encodeURIComponent(track.videoId)}/mqdefault.jpg`}
                  alt=""
                  loading="lazy"
                />
                <span class="replay-track-meta">
                  <strong>{track.title}</strong>
                  <span>{track.artist ?? "YouTube Music"}</span>
                  <span class="replay-bar">
                    <span
                      style={`width: ${Math.max(10, Math.round((track.plays / maxTrackPlays) * 100))}%`}
                    ></span>
                  </span>
                </span>
                <span class="replay-count">
                  {t("{count}×", { count: track.plays })}
                </span>
              </button>
            </li>
          {/each}
        </ol>
      </div>
    {/if}

    {#if stats.topArtists.length > 0}
      <div class="replay-section">
        <h4>{t("Top Artis")}</h4>
        <div class="replay-artist-grid">
          {#each stats.topArtists as artist, idx (artist.artist)}
            <article class="replay-artist-card">
              <img
                src={`https://i.ytimg.com/vi/${encodeURIComponent(artist.coverVideoId)}/mqdefault.jpg`}
                alt=""
                loading="lazy"
              />
              <span class="replay-artist-rank">#{idx + 1}</span>
              <strong>{artist.artist}</strong>
              <span>{t("{count} putaran", { count: artist.plays })}</span>
            </article>
          {/each}
        </div>
      </div>
    {/if}

    <ReplayCardDialog
      open={shareOpen}
      onClose={() => (shareOpen = false)}
      {stats}
      rangeLabel={t(RANGES.find((r) => r.id === range)?.label ?? "Bulan ini")}
    />
  {/if}
</section>
