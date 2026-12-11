<script lang="ts">
  import { onMount } from "svelte";
  import { invoke } from "@tauri-apps/api/core";
  import { listen } from "@tauri-apps/api/event";
  import { i18n, t, errorText } from "./i18n.svelte";
  import { playTrack, type Entry, type Track } from "./playback.svelte";
  import PlaylistPicker from "./PlaylistPicker.svelte";
  import CommunityPlaylists from "./CommunityPlaylists.svelte";
  import {
    changeDiscoveryRegion,
    discoveryStore,
    loadDiscoveryFeed,
    resetDiscoveryHome,
    retryDiscovery,
    submitTrackFeedback,
  } from "./genreDiscovery.svelte";
  import { openPreferencesEditor, preferencesStore } from "./preferences.svelte";
  import { offlineStore } from "./offlineStore.svelte";
  import { openChannel } from "./channelNav";
  import { showToast } from "./toast.svelte";
  import { dragScroll } from "./dragScroll";
  import { floatingMenu } from "./floatingMenu";
  import { getYtmGreeting } from "./homeGreeting";

  type HomeShelf = { id: string; title: string; items: Track[]; error?: string };
  type Listen = {
    id: number;
    video_id: string;
    title: string;
    artist: string | null;
    played_at: number;
  };

  let {
    busy,
    onLoadingChange,
    onRefresh,
  }: {
    busy: boolean;
    onLoadingChange: (loading: boolean) => void;
    onRefresh: () => void;
  } = $props();

  const categories = [
    {
      id: "new-releases",
      title: "New releases",
      description: "Rilisan baru dari YouTube Music",
    },
    {
      id: "trending",
      title: "Trending",
      description: "Yang sedang ramai di YouTube Music",
    },
  ];

  function scrollShelf(id: string, direction: number) {
    const shelf = document.getElementById(`shelf-${id}`);
    shelf?.scrollBy({
      left: direction * shelf.clientWidth,
      behavior:
        document.documentElement.dataset.animations === "false" ||
        window.matchMedia("(prefers-reduced-motion: reduce)").matches
          ? "instant"
          : "smooth",
    });
  }

  let libraryLoading = $state(true);
  let communityLoading = $state(true);
  let feed = $state<HomeShelf[]>([]);
  let historyRows = $state<Listen[]>([]);
  let lists = $state<
    {
      id: number;
      name: string;
      cover_video_id?: string | null;
      track_count?: number;
    }[]
  >([]);
  let error = $state("");
  let loading = $state(true);
  let resetting = $state(false);
  let filter = $state("Semua");
  let destination = $state<Track | null>(null);
  let notice = $state("");
  let ytmAccountName = $state<string | null>(null);
  let ytmConnected = $state(false);
  let greetingSeed = $state(Math.floor(Math.random() * 100));
  let nowTick = $state(Date.now());

  const activeYtmName = $derived(
    ytmConnected ? (ytmAccountName ?? discoveryStore.ytmAccount ?? "You") : null,
  );
  const isYtmLoggedIn = $derived(
    ytmConnected || Boolean(discoveryStore.ytmAccount),
  );
  const ytmGreeting = $derived.by(() => {
    const name = activeYtmName ?? discoveryStore.ytmAccount;
    if (!isYtmLoggedIn || !name) return null;
    return getYtmGreeting(name, i18n.locale, greetingSeed, new Date(nowTick));
  });

  const isBusy = $derived(
    loading ||
      libraryLoading ||
      discoveryStore.loading ||
      (filter === "Semua" && communityLoading),
  );

  $effect(() => {
    onLoadingChange(isBusy);
  });

  async function load(regionOverride?: string) {
    loading = true;
    error = "";
    try {
      feed = await invoke<HomeShelf[]>("music_home", {
        region: regionOverride ?? null,
      });
    } catch (e) {
      error = errorText(e);
    } finally {
      loading = false;
    }
  }

  let prevSelectedKey = "";
  $effect(() => {
    const selKey = (preferencesStore.selected ?? []).join(",");
    if (prevSelectedKey && prevSelectedKey !== selKey) {
      void loadDiscoveryFeed(false);
    }
    prevSelectedKey = selKey;
  });

  onMount(() => {
    void loadDiscoveryFeed(true);
    void load();
    let active = true;
    let unlistenYtm: (() => void) | null = null;
    const refreshYtmStatus = () => {
      void invoke<{ connected: boolean; name: string | null }>("ytm_status")
        .then((st) => {
          if (!active) return;
          ytmConnected = Boolean(st.connected);
          ytmAccountName = st.connected ? (st.name ?? "YouTube Music") : null;
        })
        .catch(() => {});
    };
    refreshYtmStatus();
    void listen("ytm-auth-changed", () => {
      if (!active) return;
      refreshYtmStatus();
      greetingSeed += 1;
    })
      .then((fn) => {
        if (active) unlistenYtm = fn;
        else fn();
      })
      .catch(() => {});
    const clockTimer = setInterval(() => {
      nowTick = Date.now();
    }, 60_000);
    const update = () => {
      void Promise.allSettled([
        invoke<Listen[]>("listening_history"),
        invoke<
          {
            id: number;
            name: string;
            cover_video_id?: string | null;
            track_count?: number;
          }[]
        >("playlists"),
      ])
        .then(([history, playlists]) => {
          if (!active) return;
          const failures = [history, playlists].flatMap((result) =>
            result.status === "rejected" ? [errorText(result.reason)] : [],
          );
          if (failures.length) error = failures.join(" ");
          if (history.status === "fulfilled") historyRows = history.value;
          if (playlists.status === "fulfilled") lists = playlists.value;
        })
        .catch((e) => {
          if (active) error = errorText(e);
        })
        .finally(() => {
          if (active) libraryLoading = false;
        });
    };
    update();
    const onRefreshHome = () => {
      refreshYtmStatus();
      greetingSeed += 1;
      nowTick = Date.now();
      void loadDiscoveryFeed(true);
      void load();
    };
    window.addEventListener("history-changed", update);
    window.addEventListener("library-changed", update);
    window.addEventListener("sela-refresh-home", onRefreshHome);
    return () => {
      active = false;
      clearInterval(clockTimer);
      unlistenYtm?.();
      window.removeEventListener("history-changed", update);
      window.removeEventListener("library-changed", update);
      window.removeEventListener("sela-refresh-home", onRefreshHome);
    };
  });

  const recent = $derived.by(() => {
    const resetAt = discoveryStore.profile?.activityResetAt ?? 0;
    const seen = new Set<string>();
    return historyRows
      .filter((r) => {
        if (r.played_at < resetAt || seen.has(r.video_id)) return false;
        seen.add(r.video_id);
        return true;
      })
      .slice(0, 10)
      .map((r) => ({
        id: r.video_id,
        title: r.title,
        channel: r.artist,
      }));
  });

  const currentRegion = $derived(discoveryStore.profile?.region ?? "ID");
  const regionLabel = $derived.by(() => {
    const info = discoveryStore.profile?.regions.find(
      (r) => r.code === currentRegion,
    );
    return i18n.locale === "en"
      ? (info?.label_en ?? "Indonesia")
      : (info?.label ?? discoveryStore.profile?.regionLabel ?? "Indonesia");
  });

  const shelves = $derived.by<HomeShelf[]>(() => {
    const replay: HomeShelf = { id: "recent", title: "Putar lagi", items: recent };
    const publicShelves: HomeShelf[] = categories.map(
      (cat) => feed.find((s) => s.id === cat.id) ?? { ...cat, items: [] },
    );
    const personal: HomeShelf = {
      id: "for-you",
      title: "Untuk kamu",
      items: discoveryStore.items,
    };
    if (filter === "Untuk kamu") return [personal];
    if (filter === "Putar lagi") return [replay];
    if (filter === "Koleksi") return [];
    if (filter === "Semua") {
      const ytmShelves = feed.filter((s) => !categories.some((c) => c.id === s.id));
      return [
        personal,
        ...ytmShelves,
        ...publicShelves,
        ...(recent.length ? [replay] : []),
      ];
    }
    return publicShelves.filter((s) => s.title === filter);
  });
</script>

<section class="music-home" aria-busy={isBusy}>
  <div class="discovery-heading">
    <div class="discovery-heading-row">
      <div>
        {#if ytmGreeting}
          <h2>{ytmGreeting.title}</h2>
          <p>{ytmGreeting.subtitle}</p>
        {:else}
          <h2>{t("Musik untuk harimu")}</h2>
          <p>
            {t(
              "Temukan rilisan terbaru, dengarkan yang sedang ramai, atau putar favoritmu lagi.",
            )}
          </p>
        {/if}
      </div>
      <div class="home-action-bar">
        {#if !isYtmLoggedIn}
          <label class="home-region-picker">
            <span class="home-region-label">{t("Negara server")}</span>
            <select
              aria-label={t("Negara server")}
              value={currentRegion}
              disabled={isBusy || resetting}
              onchange={(event) => {
                const code = event.currentTarget.value;
                notice = "";
                const chosen = discoveryStore.profile?.regions.find(
                  (r) => r.code === code,
                );
                if (chosen) {
                  window.dispatchEvent(
                    new CustomEvent("region-changed", {
                      detail: i18n.locale === "en" ? chosen.label_en : chosen.label,
                    }),
                  );
                }
                void changeDiscoveryRegion(code)
                  .then(() => load(code))
                  .catch((e) => {
                    error = errorText(e);
                  });
              }}
            >
              {#each discoveryStore.profile?.regions ?? [{ code: "ID", label: "Indonesia", label_en: "Indonesia" }] as r (r.code)}
                <option value={r.code}>
                  {i18n.locale === "en" ? r.label_en : r.label}
                </option>
              {/each}
            </select>
          </label>

          <button class="taste-button" onclick={openPreferencesEditor}>
            {t("Selera musik")}
          </button>

          <button
            type="button"
            class="home-reset-btn"
            disabled={isBusy || resetting}
            onclick={() => {
              resetting = true;
              notice = "";
              error = "";
              filter = "Semua";
              void resetDiscoveryHome()
                .then(() => load("ID"))
                .then(() => {
                  notice = t("Home & aktivitas berhasil direset ke default.");
                })
                .catch((e) => {
                  error = errorText(e);
                })
                .finally(() => {
                  resetting = false;
                });
            }}
          >
            {t("Reset Home")}
          </button>
        {/if}

        <button
          type="button"
          class="home-refresh-btn"
          disabled={busy}
          aria-label={t("Segarkan Home")}
          aria-busy={busy}
          onclick={() => {
            greetingSeed += 1;
            nowTick = Date.now();
            onRefresh();
          }}
        >
          {#if busy}
            {t("Memuat…")}
          {:else}
            <svg
              width="15"
              height="15"
              viewBox="0 0 24 24"
              fill="none"
              stroke="currentColor"
              stroke-width="2"
              stroke-linecap="round"
              stroke-linejoin="round"
              aria-hidden="true"
            >
              <path d="M21 12a9 9 0 1 1-2.64-6.36" />
              <path d="M21 3v6h-6" />
            </svg>
            <span>{t("Segarkan Home")}</span>
          {/if}
        </button>
      </div>
    </div>
  </div>

  <div class="home-topbar">
    <div class="home-chips" aria-label={t("Filter Home")} use:dragScroll>
      {#each ["Semua", "Untuk kamu", "New releases", "Trending", "Putar lagi", "Koleksi"] as label (label)}
        <button aria-pressed={filter === label} onclick={() => (filter = label)}>
          {t(label)}
        </button>
      {/each}
    </div>
  </div>

  {#if error}
    <p role="alert">
      {error}{" "}
      <button disabled={loading} onclick={() => void load()}>
        {t("Coba lagi")}
      </button>
    </p>
  {/if}

  <p class="home-notice" role="status">{notice}</p>

  {#each shelves as shelf (shelf.id)}
    <section class="music-shelf" aria-labelledby={`heading-${shelf.id}`}>
      <div class="shelf-heading">
        <div>
          <h3 id={`heading-${shelf.id}`}>{t(shelf.title)}</h3>
          <p>
            {#if shelf.id === "for-you"}
              {isYtmLoggedIn
                ? t("Pilihan khusus dari akun YouTube Music-mu")
                : discoveryStore.profile?.personalized
                  ? t(
                      "Adaptif dari aktivitasmu · Dominan {core} + sentuhan {explore} · Server {region}",
                      {
                        core: discoveryStore.coreLabel || t("Musik"),
                        explore: discoveryStore.exploreLabel || t("Eksplorasi"),
                        region: regionLabel,
                      },
                    )
                  : t(
                      "Mode default server {region} · Putar atau sukai lagu agar Home membaca seleramu.",
                      { region: regionLabel },
                    )}
            {:else if shelf.id === "trending"}
              {t("Yang sedang ramai di {region}", { region: regionLabel })}
            {:else}
              {t(
                categories.find((c) => c.id === shelf.id)?.description ??
                  (shelf.id === "recent"
                    ? "Dari riwayat dengarmu"
                    : "Pilihan dari YouTube Music"),
              )}
            {/if}
          </p>
        </div>

        {#if shelf.items.length > 0 && shelf.id !== "trending" && shelf.id !== "recent"}
          <div class="shelf-controls">
            <button
              aria-label={t("Geser {title} ke kiri", { title: t(shelf.title) })}
              aria-controls={`shelf-${shelf.id}`}
              onclick={() => scrollShelf(shelf.id, -1)}
            >
              <svg
                width="14"
                height="14"
                viewBox="0 0 24 24"
                fill="none"
                stroke="currentColor"
                stroke-width="2.3"
                stroke-linecap="round"
                stroke-linejoin="round"
                aria-hidden="true"
              >
                <path d="m15 18-6-6 6-6" />
              </svg>
            </button>
            <button
              aria-label={t("Geser {title} ke kanan", { title: t(shelf.title) })}
              aria-controls={`shelf-${shelf.id}`}
              onclick={() => scrollShelf(shelf.id, 1)}
            >
              <svg
                width="14"
                height="14"
                viewBox="0 0 24 24"
                fill="none"
                stroke="currentColor"
                stroke-width="2.3"
                stroke-linecap="round"
                stroke-linejoin="round"
                aria-hidden="true"
              >
                <path d="m9 18 6-6-6-6" />
              </svg>
            </button>
          </div>
        {/if}
      </div>

      {#if shelf.id === "for-you"}
        {#if !isYtmLoggedIn && discoveryStore.profile?.personalized && (discoveryStore.profile.topVibes.length > 0 || discoveryStore.profile.likedCount > 0)}
          <div class="fyp-insight-bar" aria-label={t("Profil aktivitas")}>
            {#each discoveryStore.profile.topVibes as v (v.id)}
              <span class="fyp-vibe-pill">{v.label} · {v.share}%</span>
            {/each}
            {#if discoveryStore.profile.likedCount > 0}
              <span class="fyp-vibe-pill fyp-liked-pill">
                ♥ {t("{count} disukai", { count: discoveryStore.profile.likedCount })}
              </span>
            {/if}
          </div>
        {/if}
        {#if discoveryStore.loading}
          <p role="status">
            {t("Menyesuaikan rekomendasi dengan aktivitasmu…")}
          </p>
        {/if}
        {#if discoveryStore.errors.length > 0}
          <div role="alert">
            {#each discoveryStore.errors as err (err)}
              <p>{err}</p>
            {/each}
            <button disabled={discoveryStore.loading} onclick={retryDiscovery}>
              {t("Coba lagi")}
            </button>
          </div>
        {/if}
      {/if}

      {#if (shelf.id === "for-you" ? discoveryStore.loading : loading) && shelf.id !== "recent" && !shelf.items.length}
        <div
          class="home-skeleton"
          role="status"
          aria-label={t("Memuat {title}", { title: t(shelf.title) })}
        >
          {#each Array(6) as _, i (i)}
            <div></div>
          {/each}
        </div>
      {:else}
        {#if shelf.error}
          <p role="alert">
            {errorText(shelf.error)}{" "}
            <button disabled={loading} onclick={() => void load()}>
              {t("Coba lagi")}
            </button>
          </p>
        {/if}
        {#if !shelf.items.length && !shelf.error}
          <p>
            {shelf.id === "for-you"
              ? t(
                  "Belum ada hasil untuk genre pilihan. Coba lagi atau ubah Selera musik.",
                )
              : shelf.id === "recent"
                ? t(
                    "Belum ada riwayat. Putar lagu untuk menemukannya lagi di sini.",
                  )
                : t("Kategori ini belum tersedia dari YouTube Music.")}
          </p>
        {/if}

        <div
          class={shelf.id === "trending" || shelf.id === "recent"
            ? "home-song-list"
            : "shelf-tracks"}
          id={`shelf-${shelf.id}`}
          use:dragScroll
        >
          {#each shelf.items as item (item.id)}
            {@const isLiked = discoveryStore.profile?.feedback[item.id] === 1}
            <article>
              <button
                class="art-play"
                aria-label={t("Putar {title}", { title: item.title })}
                onclick={() =>
                  void playTrack(item).catch((e) => {
                    error = errorText(e);
                  })}
              >
                <img
                  src={`https://i.ytimg.com/vi/${item.id}/hqdefault.jpg`}
                  alt=""
                  loading="lazy"
                  draggable="false"
                />
                <span aria-hidden="true">
                  <svg
                    width="14"
                    height="14"
                    viewBox="0 0 24 24"
                    fill="currentColor"
                  >
                    <path
                      d="M7.5 5.25c0-1.08 1.18-1.74 2.1-1.18l10.2 6.15a1.38 1.38 0 0 1 0 2.36L9.6 18.73c-.92.56-2.1-.1-2.1-1.18V5.25Z"
                    />
                  </svg>
                </span>
              </button>

              <div class="home-track-copy">
                <strong title={item.title}>
                  {item.title}
                  {#if offlineStore.ids.has(item.id)}
                    <span class="offline-dot-badge" title={t("Tersedia offline")}>
                      ↓
                    </span>
                  {/if}
                </strong>
                {#if item.channel}
                  <button
                    type="button"
                    class="card-channel-link"
                    title={item.channel}
                    onclick={() => openChannel(item.channel, item.id)}
                  >
                    {item.channel}
                  </button>
                {:else}
                  <p></p>
                {/if}
              </div>

              <div class="home-track-actions">
                <button
                  type="button"
                  class="card-like-btn"
                  aria-pressed={isLiked}
                  aria-label={isLiked ? t("Hapus suka") : t("Sukai lagu ini")}
                  title={isLiked ? t("Hapus suka") : t("Sukai lagu ini")}
                  onclick={async () => {
                    const nextSignal = isLiked ? 0 : 1;
                    try {
                      await submitTrackFeedback(item, nextSignal);
                      notice =
                        nextSignal === 1
                          ? t(
                              "Disukai! FYP akan lebih sering merekomendasikan vibe seperti “{title}”.",
                              { title: item.title },
                            )
                          : t("Suka dihapus untuk “{title}”.", {
                              title: item.title,
                            });
                    } catch (e) {
                      error = errorText(e);
                    }
                  }}
                >
                  <svg
                    width="15"
                    height="15"
                    viewBox="0 0 24 24"
                    fill={isLiked ? "currentColor" : "none"}
                    stroke="currentColor"
                    stroke-width="2"
                    stroke-linecap="round"
                    stroke-linejoin="round"
                    aria-hidden="true"
                  >
                    <path
                      d="M19 14c1.49-1.46 3-3.21 3-5.5A5.5 5.5 0 0 0 16.5 3c-1.76 0-3 .5-4.5 2-1.5-1.5-2.74-2-4.5-2A5.5 5.5 0 0 0 2 8.5c0 2.3 1.5 4.05 3 5.5l7 7Z"
                    />
                  </svg>
                </button>

                <!-- svelte-ignore a11y_no_noninteractive_element_interactions -->
                <details
                  class="track-menu"
                  use:floatingMenu
                  onkeydown={(event) => {
                    if (event.key === "Escape") {
                      event.currentTarget.open = false;
                      event.currentTarget.querySelector("summary")?.focus();
                    }
                  }}
                  onfocusout={(event) => {
                    if (
                      !event.currentTarget.contains(
                        event.relatedTarget as Node | null,
                      )
                    ) {
                      event.currentTarget.open = false;
                    }
                  }}
                >
                  <summary
                    aria-label={t("Tindakan untuk {title}", {
                      title: item.title,
                    })}
                  >
                    <svg
                      width="16"
                      height="16"
                      viewBox="0 0 24 24"
                      fill="currentColor"
                      aria-hidden="true"
                    >
                      <circle cx="6" cy="12" r="1.7" />
                      <circle cx="12" cy="12" r="1.7" />
                      <circle cx="18" cy="12" r="1.7" />
                    </svg>
                  </summary>
                  <div class="track-menu-actions">
                    <button
                      aria-pressed={isLiked}
                      onclick={async (event) => {
                        const menu = event.currentTarget.closest("details");
                        if (menu) {
                          menu.open = false;
                          menu.querySelector("summary")?.focus();
                        }
                        const nextSignal = isLiked ? 0 : 1;
                        try {
                          await submitTrackFeedback(item, nextSignal);
                          notice =
                            nextSignal === 1
                              ? t(
                                  "Disukai! FYP akan lebih sering merekomendasikan vibe seperti “{title}”.",
                                  { title: item.title },
                                )
                              : t("Suka dihapus untuk “{title}”.", {
                                  title: item.title,
                                });
                        } catch (e) {
                          error = errorText(e);
                        }
                      }}
                    >
                      {isLiked ? t("Hapus suka") : t("Sukai vibe seperti ini")}
                    </button>
                    <button
                      onclick={async (event) => {
                        const menu = event.currentTarget.closest("details");
                        if (menu) {
                          menu.open = false;
                          menu.querySelector("summary")?.focus();
                        }
                        try {
                          await submitTrackFeedback(item, -1);
                          notice = t(
                            "Dikurangi: rekomendasi mirip “{title}” akan dikurangi.",
                            { title: item.title },
                          );
                        } catch (e) {
                          error = errorText(e);
                        }
                      }}
                    >
                      {t("Kurangi lagu seperti ini")}
                    </button>
                    {#if item.channel}
                      <button
                        onclick={(event) => {
                          const menu = event.currentTarget.closest("details");
                          if (menu) menu.open = false;
                          openChannel(item.channel, item.id);
                        }}
                      >
                        {t("Lihat channel uploader")}
                      </button>
                    {/if}
                    <button
                      onclick={async (event) => {
                        const menu = event.currentTarget.closest("details");
                        if (menu) {
                          menu.open = false;
                          menu.querySelector("summary")?.focus();
                        }
                        try {
                          notice = t("Menyimpan {title} ke offline…", {
                            title: item.title,
                          });
                          await invoke("save_offline_track", {
                            track: { ...item, channel: item.channel ?? null },
                          });
                          window.dispatchEvent(new Event("offline-changed"));
                          showToast(
                            t("Tersimpan offline: {title}", {
                              title: item.title,
                            }),
                          );
                          notice = "";
                        } catch (e) {
                          notice = "";
                          error = errorText(e);
                        }
                      }}
                    >
                      {t("Simpan offline")}
                    </button>
                    <button
                      onclick={async (event) => {
                        const menu = event.currentTarget.closest("details");
                        if (menu) {
                          menu.open = false;
                          menu.querySelector("summary")?.focus();
                        }
                        try {
                          notice = t("Menyiapkan radio dari “{title}”…", {
                            title: item.title,
                          });
                          const entries = await invoke<Entry[]>(
                            "start_song_radio",
                            { track: item },
                          );
                          window.dispatchEvent(new Event("queue-changed"));
                          if (entries[0]) {
                            await playTrack(
                              entries[0].track,
                              entries[0].entry_id,
                            );
                          }
                          notice = t(
                            "Radio dimulai dari “{title}” ({count} lagu).",
                            { title: item.title, count: entries.length },
                          );
                        } catch (e) {
                          error = errorText(e);
                        }
                      }}
                    >
                      {t("Mulai radio dari lagu ini")}
                    </button>
                    <button
                      onclick={async (event) => {
                        const menu = event.currentTarget.closest("details");
                        if (menu) {
                          menu.open = false;
                          menu.querySelector("summary")?.focus();
                        }
                        try {
                          await invoke("enqueue_next", { track: item });
                          window.dispatchEvent(new Event("queue-changed"));
                          notice = t("{title} akan diputar berikutnya.", {
                            title: item.title,
                          });
                        } catch (e) {
                          error = errorText(e);
                        }
                      }}
                    >
                      {t("Putar berikutnya")}
                    </button>
                    <button
                      onclick={async (event) => {
                        const menu = event.currentTarget.closest("details");
                        if (menu) {
                          menu.open = false;
                          menu.querySelector("summary")?.focus();
                        }
                        try {
                          await invoke("enqueue", { track: item });
                          window.dispatchEvent(new Event("queue-changed"));
                          notice = t("{title} ditambahkan ke antrean.", {
                            title: item.title,
                          });
                        } catch (e) {
                          error = errorText(e);
                        }
                      }}
                    >
                      {t("Tambah ke antrean")}
                    </button>
                    <button
                      onclick={(event) => {
                        const menu = event.currentTarget.closest("details");
                        if (menu) {
                          menu.open = false;
                          menu.querySelector("summary")?.focus();
                        }
                        destination = item;
                      }}
                    >
                      {t("Tambah ke playlist")}
                    </button>
                    <button
                      onclick={async (event) => {
                        const menu = event.currentTarget.closest("details");
                        if (menu) {
                          menu.open = false;
                          menu.querySelector("summary")?.focus();
                        }
                        try {
                          await invoke("block_item", {
                            kind: "track",
                            key: item.id,
                            label: item.title,
                          });
                          window.dispatchEvent(new Event("blocked-changed"));
                          showToast(t("Lagu diblokir: {title}", { title: item.title }));
                          void loadDiscoveryFeed(false);
                        } catch (e) {
                          error = errorText(e);
                        }
                      }}
                    >
                      {t("Blokir lagu ini")}
                    </button>
                    {#if item.channel}
                      <button
                        onclick={async (event) => {
                          const menu = event.currentTarget.closest("details");
                          if (menu) {
                            menu.open = false;
                            menu.querySelector("summary")?.focus();
                          }
                          if (!item.channel) return;
                          try {
                            await invoke("block_item", {
                              kind: "artist",
                              key: item.channel,
                              label: item.channel,
                            });
                            window.dispatchEvent(new Event("blocked-changed"));
                            showToast(t("Artis diblokir: {artist}", { artist: item.channel }));
                            void loadDiscoveryFeed(false);
                          } catch (e) {
                            error = errorText(e);
                          }
                        }}
                      >
                        {t("Blokir artis ini")}
                      </button>
                    {/if}
                  </div>
                </details>
              </div>
            </article>
          {/each}
        </div>
      {/if}
    </section>

    {#if filter === "Semua" && shelf.id === "for-you"}
      <CommunityPlaylists onLoadingChange={(v) => (communityLoading = v)} />
    {/if}
  {/each}

  {#if filter === "Koleksi"}
    <section class="music-shelf">
      <h3>{t("Playlist pribadi")}</h3>
      {#if !lists.length}
        <p>{t("Buat playlist melalui navigasi Playlist saya.")}</p>
      {/if}
      <div class="home-collections">
        {#each lists as p (p.id)}
          <button
            onclick={() =>
              window.dispatchEvent(
                new CustomEvent("open-playlist", { detail: p.id }),
              )}
          >
            <span class="collection-cover" aria-hidden="true">
              {#if p.cover_video_id}
                <img
                  src={`https://i.ytimg.com/vi/${p.cover_video_id}/hqdefault.jpg`}
                  alt=""
                  loading="lazy"
                />
              {:else}
                {p.name.slice(0, 1)}
              {/if}
            </span>
            <strong>{p.name}</strong>
          </button>
        {/each}
      </div>
    </section>
  {/if}

  {#if destination}
    <PlaylistPicker
      track={destination}
      onClose={() => (destination = null)}
      onAdded={() => {
        if (destination) {
          notice = t("{title} ditambahkan ke playlist.", {
            title: destination.title,
          });
        }
      }}
    />
  {/if}
</section>
