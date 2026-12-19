<script lang="ts">
  import { onMount } from "svelte";
  import { invoke } from "@tauri-apps/api/core";
  import { i18n, t, errorText } from "./i18n.svelte";
  import { playTrack, playback } from "./playback.svelte";
  import Replay from "./Replay.svelte";

  type Listen = {
    id: number;
    video_id: string;
    title: string;
    artist: string | null;
    played_at: number;
  };

  let tab = $state<"history" | "replay">("history");
  let rows = $state<Listen[]>([]);
  let error = $state("");

  onMount(() => {
    let active = true;
    const update = () => {
      void invoke<Listen[]>("listening_history")
        .then((r) => {
          if (active) rows = r;
        })
        .catch((e) => {
          if (active) error = errorText(e);
        });
    };
    update();
    window.addEventListener("history-changed", update);
    return () => {
      active = false;
      window.removeEventListener("history-changed", update);
    };
  });

  const groups = $derived.by(() => {
    const map = new Map<string, Listen[]>();
    const nowDate = new Date();
    const todayKey = nowDate.toDateString();
    const yesterdayKey = new Date(nowDate.getTime() - 86400000).toDateString();
    for (const row of rows) {
      const rowDate = new Date(row.played_at * 1000);
      const key = rowDate.toDateString();
      const date =
        key === todayKey
          ? t("Hari ini")
          : key === yesterdayKey
            ? t("Kemarin")
            : rowDate.toLocaleDateString(
                i18n.locale === "id" ? "id-ID" : "en-US",
                {
                  weekday: "long",
                  day: "numeric",
                  month: "long",
                  year: "numeric",
                },
              );
      const group = map.get(date) ?? [];
      group.push(row);
      map.set(date, group);
    }
    return [...map.entries()];
  });

  function formatRelative(playedAt: number, isFirstToday: boolean) {
    const diffMins = Math.max(
      0,
      Math.floor((Date.now() / 1000 - playedAt) / 60),
    );
    if (isFirstToday && diffMins < 5) return t("Sekarang");
    if (diffMins < 60) return `${diffMins}m`;
    if (diffMins < 24 * 60) return `${Math.floor(diffMins / 60)}j`;
    return new Date(playedAt * 1000).toLocaleTimeString(
      i18n.locale === "id" ? "id-ID" : "en-US",
      { hour: "2-digit", minute: "2-digit" },
    );
  }
</script>

<section class="history-view">
  <div class="history-header-row">
    <div>
      <h2>{tab === "replay" ? "Sela Replay" : t("Riwayat putar")}</h2>
      <p>
        {tab === "replay"
          ? t("Statistik mendengarkan pribadimu di perangkat ini.")
          : t("Lagu yang benar-benar mulai diputar di perangkat ini.")}
      </p>
    </div>
    <div class="home-chips" role="group" aria-label={t("Tampilan riwayat")}>
      <button
        type="button"
        aria-pressed={tab === "history"}
        onclick={() => (tab = "history")}
      >
        {t("Riwayat putar")}
      </button>
      <button
        type="button"
        aria-pressed={tab === "replay"}
        onclick={() => (tab = "replay")}
      >
        Sela Replay
      </button>
    </div>
  </div>

  {#if tab === "replay"}
    <Replay />
  {:else}
    {#if error}
      <p role="alert">{error}</p>
    {/if}
    {#if !rows.length}
      <p>{t("Belum ada riwayat. Putar lagu dari Home atau pencarian.")}</p>
    {/if}
    {#each groups as [date, items] (date)}
      <section class="history-group">
        <h3>{date}</h3>
        {#each items as row, idx (row.id)}
          {@const isPlaying = (playback.current?.track.id ?? playback.state?.track?.id) === row.video_id}
          <!-- svelte-ignore a11y_click_events_have_key_events, a11y_no_noninteractive_element_interactions -->
          <article
            class="history-row"
            class:is-playing={isPlaying}
            onclick={() =>
              void playTrack({
                id: row.video_id,
                title: row.title,
                channel: row.artist,
              }).catch((e) => {
                error = errorText(e);
              })}
          >
            <img
              src={`https://i.ytimg.com/vi/${row.video_id}/mqdefault.jpg`}
              alt=""
            />
            <div>
              <strong class="history-title-line">
                {#if isPlaying}
                  <span
                    class="sela-eq-bars"
                    class:is-paused={Boolean(playback.state?.paused)}
                    aria-hidden="true"
                  >
                    <i></i><i></i><i></i>
                  </span>
                {/if}
                <span>{row.title}</span>
              </strong>
              <p>
                {row.artist}
                <span class="history-desktop-time">
                  {" · "}
                  {new Date(row.played_at * 1000).toLocaleTimeString(
                    i18n.locale === "id" ? "id-ID" : "en-US",
                    { hour: "2-digit", minute: "2-digit" },
                  )}
                </span>
              </p>
            </div>
            <span class="history-mobile-time">
              {formatRelative(row.played_at, date === t("Hari ini") && idx === 0)}
            </span>
            <button
              onclick={(event) => {
                event.stopPropagation();
                void playTrack({
                  id: row.video_id,
                  title: row.title,
                  channel: row.artist,
                }).catch((e) => {
                  error = errorText(e);
                });
              }}
            >
              {t("Putar ulang")}
            </button>
          </article>
        {/each}
      </section>
    {/each}
  {/if}
</section>
