import { useTranslation, t as tr, errorText } from "./i18n";
import { Fragment, useCallback, useEffect, useRef, useState, type ReactNode } from "react";
import { invoke } from "@tauri-apps/api/core";
import { playTrack, type Entry, type Track } from "./playback";
import { PlaylistPicker } from "./PlaylistPicker";
import { useGenreDiscovery } from "./GenreDiscovery";
import { CommunityPlaylists } from "./CommunityPlaylists";
import { Replay } from "./Replay";
import { useOfflineIds } from "./offlineStore";
import { openChannel } from "./ChannelView";
import { showToast } from "./toast";
type HomeShelf = { id: string; title: string; items: Track[]; error?: string };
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
export function Home() {
  const { t: tr } = useTranslation();
  const [generation, setGeneration] = useState(0);
  const [busy, setBusy] = useState(true);
  const refreshing = useRef(true);
  const reportLoading = useCallback((loading: boolean) => {
    refreshing.current = loading;
    setBusy(loading);
  }, []);
  useEffect(() => {
    const onRefresh = () => {
      if (refreshing.current) return;
      refreshing.current = true;
      setBusy(true);
      setGeneration((value) => value + 1);
    };
    window.addEventListener("sela-refresh-home", onRefresh);
    return () => window.removeEventListener("sela-refresh-home", onRefresh);
  }, []);
  return (
    <div className="home-root">
      <HomeContent
        key={generation}
        onLoadingChange={reportLoading}
        refreshControl={
          <button
            type="button"
            className="home-refresh-btn"
            disabled={busy}
            aria-label={tr("Segarkan Home")}
            aria-busy={busy}
            onClick={() => {
              if (refreshing.current) return;
              refreshing.current = true;
              setBusy(true);
              setGeneration((value) => value + 1);
            }}
          >
            {busy ? (
              tr("Memuat…")
            ) : (
              <>
                <svg
                  width="15"
                  height="15"
                  viewBox="0 0 24 24"
                  fill="none"
                  stroke="currentColor"
                  strokeWidth="2"
                  strokeLinecap="round"
                  strokeLinejoin="round"
                  aria-hidden="true"
                >
                  <path d="M21 12a9 9 0 1 1-2.64-6.36" />
                  <path d="M21 3v6h-6" />
                </svg>
                <span>{tr("Segarkan Home")}</span>
              </>
            )}
          </button>
        }
      />
    </div>
  );
}
function HomeContent({
  onLoadingChange,
  refreshControl,
}: {
  onLoadingChange: (loading: boolean) => void;
  refreshControl: ReactNode;
}) {
  const { t: tr, locale } = useTranslation();
  const offlineIds = useOfflineIds();
  const recommendations = useGenreDiscovery();
  const [libraryLoading, setLibraryLoading] = useState(true);
  const [communityLoading, setCommunityLoading] = useState(true);
  const [feed, setFeed] = useState<HomeShelf[]>([]),
    [historyRows, setHistoryRows] = useState<Listen[]>([]),
    [lists, setLists] = useState<
      { id: number; name: string; cover_video_id?: string | null; track_count?: number }[]
    >([]),
    [error, setError] = useState(""),
    [loading, setLoading] = useState(true),
    [resetting, setResetting] = useState(false),
    [filter, setFilter] = useState("Semua"),
    [destination, setDestination] = useState<Track | null>(null),
    [notice, setNotice] = useState("");
  const busy = loading || libraryLoading || recommendations.loading ||
    (filter === "Semua" && communityLoading);
  useEffect(() => {
    onLoadingChange(busy);
  }, [busy, onLoadingChange]);
  async function load(regionOverride?: string) {
    setLoading(true);
    setError("");
    try {
      setFeed(
        await invoke<HomeShelf[]>("music_home", {
          region: regionOverride ?? null,
        }),
      );
    } catch (e) {
      setError(errorText(e));
    } finally {
      setLoading(false);
    }
  }
  useEffect(() => {
    void load();
    let active = true;
    const update = () => {
      void Promise.allSettled([
        invoke<Listen[]>("listening_history"),
        invoke<
          { id: number; name: string; cover_video_id?: string | null; track_count?: number }[]
        >("playlists"),
      ])
        .then(([history, playlists]) => {
          if (!active) return;
          const failures = [history, playlists].flatMap((result) =>
            result.status === "rejected" ? [errorText(result.reason)] : [],
          );
          if (failures.length) setError(failures.join(" "));
          if (history.status === "fulfilled") setHistoryRows(history.value);
          if (playlists.status === "fulfilled") setLists(playlists.value);
        })
        .catch((e) => {
          if (active) setError(errorText(e));
        })
        .finally(() => {
          if (active) setLibraryLoading(false);
        });
    };
    update();
    window.addEventListener("history-changed", update);
    window.addEventListener("library-changed", update);
    return () => {
      active = false;
      window.removeEventListener("history-changed", update);
      window.removeEventListener("library-changed", update);
    };
  }, []);
  const resetAt = recommendations.profile?.activityResetAt ?? 0;
  const seenRecent = new Set<string>();
  const recent: Track[] = historyRows
    .filter((r) => {
      if (r.played_at < resetAt || seenRecent.has(r.video_id)) return false;
      seenRecent.add(r.video_id);
      return true;
    })
    .slice(0, 10)
    .map((r) => ({
      id: r.video_id,
      title: r.title,
      channel: r.artist,
    }));
  const currentRegion = recommendations.profile?.region ?? "ID";
  const currentRegionInfo = recommendations.profile?.regions.find(
    (r) => r.code === currentRegion,
  );
  const regionLabel =
    locale === "en"
      ? (currentRegionInfo?.label_en ?? "Indonesia")
      : (currentRegionInfo?.label ?? recommendations.profile?.regionLabel ?? "Indonesia");
  const replay: HomeShelf = {
    id: "recent",
    title: "Putar lagi",
    items: recent,
  };
  const publicShelves = categories.map(
    (category) =>
      feed.find((shelf) => shelf.id === category.id) ?? {
        ...category,
        items: [],
      },
  );
  const personal: HomeShelf = {
    id: "for-you",
    title: "Untuk kamu",
    items: recommendations.items,
  };
  const shelves =
    filter === "Untuk kamu"
      ? [personal]
      : filter === "Putar lagi"
        ? [replay]
        : filter === "Koleksi"
          ? []
          : filter === "Semua"
            ? [
                personal,
                ...publicShelves,
                ...(recent.length ? [replay] : []),
                ...feed.filter(
                  (shelf) =>
                    !categories.some((category) => category.id === shelf.id),
                ),
              ]
            : publicShelves.filter((shelf) => shelf.title === filter);
  return (
    <section className="music-home" aria-busy={busy}>
      <div className="discovery-heading">
        <div className="discovery-heading-row">
          <div>
            <h2>{tr("Musik untuk harimu")}</h2>
            <p>
              {tr(
                "Temukan rilisan terbaru, dengarkan yang sedang ramai, atau putar favoritmu lagi.",
              )}
            </p>
          </div>
          <div className="home-action-bar">
            <label className="home-region-picker">
              <span className="home-region-label">{tr("Negara server")}</span>
              <select
                aria-label={tr("Negara server")}
                value={currentRegion}
                disabled={busy || resetting}
                onChange={(event) => {
                  const code = event.target.value;
                  setNotice("");
                  const chosen = recommendations.profile?.regions.find(
                    (r) => r.code === code,
                  );
                  if (chosen) {
                    window.dispatchEvent(
                      new CustomEvent("region-changed", {
                        detail: locale === "en" ? chosen.label_en : chosen.label,
                      }),
                    );
                  }
                  void recommendations
                    .changeRegion(code)
                    .then(() => load(code))
                    .catch((e) => setError(errorText(e)));
                }}
              >
                {(recommendations.profile?.regions ?? [
                  { code: "ID", label: "Indonesia", label_en: "Indonesia" },
                ]).map((r) => (
                  <option key={r.code} value={r.code}>
                    {locale === "en" ? r.label_en : r.label}
                  </option>
                ))}
              </select>
            </label>
            <button className="taste-button" onClick={recommendations.edit}>
              {tr("Selera musik")}
            </button>
            <button
              type="button"
              className="home-reset-btn"
              disabled={busy || resetting}
              onClick={() => {
                setResetting(true);
                setNotice("");
                setError("");
                setFilter("Semua");
                void recommendations
                  .resetHome()
                  .then(() => load("ID"))
                  .then(() =>
                    setNotice(
                      tr("Home & aktivitas berhasil direset ke default."),
                    ),
                  )
                  .catch((e) => setError(errorText(e)))
                  .finally(() => setResetting(false));
              }}
            >
              {tr("Reset Home")}
            </button>
            {refreshControl}
          </div>
        </div>
      </div>
      <div className="home-topbar">
        <div className="home-chips" aria-label={tr("Filter Home")}>
          {[
            "Semua",
            "Untuk kamu",
            "New releases",
            "Trending",
            "Putar lagi",
            "Koleksi",
          ].map((label) => (
            <button
              key={label}
              aria-pressed={filter === label}
              onClick={() => setFilter(label)}
            >
              {tr(label)}
            </button>
          ))}
        </div>
      </div>
      {error && (
        <p role="alert">
          {error}{" "}
          <button disabled={loading} onClick={() => void load()}>
            {tr("Coba lagi")}
          </button>
        </p>
      )}
      <p className="home-notice" role="status">
        {notice}
      </p>
      {shelves.map((shelf) => (
        <Fragment key={shelf.id}>
        <section
          className="music-shelf"
          key={shelf.id}
          aria-labelledby={`heading-${shelf.id}`}
        >
          <div className="shelf-heading">
            <div>
              <h3 id={`heading-${shelf.id}`}>{tr(shelf.title)}</h3>
              <p>
                {shelf.id === "for-you"
                  ? recommendations.profile?.personalized
                    ? tr(
                        "Adaptif dari aktivitasmu · Dominan {core} + sentuhan {explore} · Server {region}",
                        {
                          core: recommendations.coreLabel || tr("Musik"),
                          explore: recommendations.exploreLabel || tr("Eksplorasi"),
                          region: regionLabel,
                        },
                      )
                    : tr(
                        "Mode default server {region} · Putar atau sukai lagu agar Home membaca seleramu.",
                        { region: regionLabel },
                      )
                  : shelf.id === "trending"
                    ? tr("Yang sedang ramai di {region}", {
                        region: regionLabel,
                      })
                    : tr(
                        categories.find((category) => category.id === shelf.id)
                          ?.description ??
                          (shelf.id === "recent"
                            ? tr("Dari riwayat dengarmu")
                            : tr("Pilihan dari YouTube Music")),
                      )}
              </p>
            </div>
            {shelf.items.length > 0 &&
              shelf.id !== "trending" &&
              shelf.id !== "recent" && (
                <div className="shelf-controls">
                  <button
                    aria-label={tr("Geser {title} ke kiri", {
                      title: tr(shelf.title),
                    })}
                    aria-controls={`shelf-${shelf.id}`}
                    onClick={() => scrollShelf(shelf.id, -1)}
                  >
                    <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2.3" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
                      <path d="m15 18-6-6 6-6" />
                    </svg>
                  </button>
                  <button
                    aria-label={tr("Geser {title} ke kanan", {
                      title: tr(shelf.title),
                    })}
                    aria-controls={`shelf-${shelf.id}`}
                    onClick={() => scrollShelf(shelf.id, 1)}
                  >
                    <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2.3" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
                      <path d="m9 18 6-6-6-6" />
                    </svg>
                  </button>
                </div>
              )}
          </div>
          {shelf.id === "for-you" && (
            <>
              {recommendations.profile?.personalized &&
                (recommendations.profile.topVibes.length > 0 ||
                  recommendations.profile.likedCount > 0) && (
                  <div className="fyp-insight-bar" aria-label={tr("Profil aktivitas")}>
                    {recommendations.profile.topVibes.map((v) => (
                      <span key={v.id} className="fyp-vibe-pill">
                        {v.label} · {v.share}%
                      </span>
                    ))}
                    {recommendations.profile.likedCount > 0 && (
                      <span className="fyp-vibe-pill fyp-liked-pill">
                        ♥ {tr("{count} disukai", { count: recommendations.profile.likedCount })}
                      </span>
                    )}
                  </div>
                )}
              {recommendations.loading && (
                <p role="status">{tr("Menyesuaikan rekomendasi dengan aktivitasmu…")}</p>
              )}
              {recommendations.errors.length > 0 && (
                <div role="alert">
                  {recommendations.errors.map((error) => (
                    <p key={error}>{error}</p>
                  ))}
                  <button
                    disabled={recommendations.loading}
                    onClick={recommendations.retry}
                  >
                    {tr("Coba lagi")}
                  </button>
                </div>
              )}
            </>
          )}
          {(shelf.id === "for-you" ? recommendations.loading : loading) &&
          shelf.id !== "recent" &&
          !shelf.items.length ? (
            <div
              className="home-skeleton"
              role="status"
              aria-label={tr("Memuat {title}", { title: tr(shelf.title) })}
            >
              {Array.from({ length: 6 }, (_, i) => (
                <div key={i} />
              ))}
            </div>
          ) : (
            <>
              {shelf.error && (
                <p role="alert">
                  {errorText(shelf.error)}{" "}
                  <button disabled={loading} onClick={() => void load()}>
                    {tr("Coba lagi")}
                  </button>
                </p>
              )}
              {!shelf.items.length && !shelf.error && (
                <p>
                  {shelf.id === "for-you"
                    ? tr(
                        "Belum ada hasil untuk genre pilihan. Coba lagi atau ubah Selera musik.",
                      )
                    : shelf.id === "recent"
                      ? tr(
                          "Belum ada riwayat. Putar lagu untuk menemukannya lagi di sini.",
                        )
                      : tr("Kategori ini belum tersedia dari YouTube Music.")}
                </p>
              )}
              <div
                className={
                  shelf.id === "trending" || shelf.id === "recent"
                    ? "home-song-list"
                    : "shelf-tracks"
                }
                id={`shelf-${shelf.id}`}
              >
                {shelf.items.map((t) => (
                  <article key={t.id}>
                    <button
                      className="art-play"
                      aria-label={tr("Putar {title}", { title: t.title })}
                      onClick={() =>
                        void playTrack(t).catch((e) => setError(errorText(e)))
                      }
                    >
                      <img
                        src={`https://i.ytimg.com/vi/${t.id}/hqdefault.jpg`}
                        alt=""
                        loading="lazy"
                      />
                      <span aria-hidden="true">
                        <svg width="14" height="14" viewBox="0 0 24 24" fill="currentColor">
                          <path d="M7.5 5.25c0-1.08 1.18-1.74 2.1-1.18l10.2 6.15a1.38 1.38 0 0 1 0 2.36L9.6 18.73c-.92.56-2.1-.1-2.1-1.18V5.25Z" />
                        </svg>
                      </span>
                    </button>
                    <div className="home-track-copy">
                      <strong title={t.title}>
                        {t.title}
                        {offlineIds.has(t.id) && (
                          <span className="offline-dot-badge" title={tr("Tersedia offline")}>
                            ↓
                          </span>
                        )}
                      </strong>
                      {t.channel ? (
                        <button
                          type="button"
                          className="card-channel-link"
                          title={t.channel}
                          onClick={() => openChannel(t.channel, t.id)}
                        >
                          {t.channel}
                        </button>
                      ) : (
                        <p />
                      )}
                    </div>
                    <div className="home-track-actions">
                      <button
                        type="button"
                        className="card-like-btn"
                        aria-pressed={
                          recommendations.profile?.feedback[t.id] === 1
                        }
                        aria-label={
                          recommendations.profile?.feedback[t.id] === 1
                            ? tr("Hapus suka")
                            : tr("Sukai lagu ini")
                        }
                        title={
                          recommendations.profile?.feedback[t.id] === 1
                            ? tr("Hapus suka")
                            : tr("Sukai lagu ini")
                        }
                        onClick={async () => {
                          const nextSignal =
                            recommendations.profile?.feedback[t.id] === 1
                              ? 0
                              : 1;
                          try {
                            await recommendations.sendFeedback(t, nextSignal);
                            setNotice(
                              nextSignal === 1
                                ? tr(
                                    "Disukai! FYP akan lebih sering merekomendasikan vibe seperti “{title}”.",
                                    { title: t.title },
                                  )
                                : tr("Suka dihapus untuk “{title}”.", {
                                    title: t.title,
                                  }),
                            );
                          } catch (e) {
                            setError(errorText(e));
                          }
                        }}
                      >
                        <svg
                          width="15"
                          height="15"
                          viewBox="0 0 24 24"
                          fill={
                            recommendations.profile?.feedback[t.id] === 1
                              ? "currentColor"
                              : "none"
                          }
                          stroke="currentColor"
                          strokeWidth="2"
                          strokeLinecap="round"
                          strokeLinejoin="round"
                          aria-hidden="true"
                        >
                          <path d="M19 14c1.49-1.46 3-3.21 3-5.5A5.5 5.5 0 0 0 16.5 3c-1.76 0-3 .5-4.5 2-1.5-1.5-2.74-2-4.5-2A5.5 5.5 0 0 0 2 8.5c0 2.3 1.5 4.05 3 5.5l7 7Z" />
                        </svg>
                      </button>
                      <details
                        className="track-menu"
                      onKeyDown={(event) => {
                        if (event.key === "Escape") {
                          event.currentTarget.open = false;
                          event.currentTarget.querySelector("summary")?.focus();
                        }
                      }}
                      onBlur={(event) => {
                        if (!event.currentTarget.contains(event.relatedTarget))
                          event.currentTarget.open = false;
                      }}
                    >
                      <summary
                        aria-label={tr("Tindakan untuk {title}", {
                          title: t.title,
                        })}
                      >
                        <svg width="16" height="16" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true">
                          <circle cx="6" cy="12" r="1.7" />
                          <circle cx="12" cy="12" r="1.7" />
                          <circle cx="18" cy="12" r="1.7" />
                        </svg>
                      </summary>
                      <div className="track-menu-actions">
                        <button
                          aria-pressed={
                            recommendations.profile?.feedback[t.id] === 1
                          }
                          onClick={async (event) => {
                            const menu = event.currentTarget.closest("details");
                            if (menu) {
                              menu.open = false;
                              menu.querySelector("summary")?.focus();
                            }
                            const nextSignal =
                              recommendations.profile?.feedback[t.id] === 1
                                ? 0
                                : 1;
                            try {
                              await recommendations.sendFeedback(t, nextSignal);
                              setNotice(
                                nextSignal === 1
                                  ? tr(
                                      "Disukai! FYP akan lebih sering merekomendasikan vibe seperti “{title}”.",
                                      { title: t.title },
                                    )
                                  : tr("Suka dihapus untuk “{title}”.", {
                                      title: t.title,
                                    }),
                              );
                            } catch (e) {
                              setError(errorText(e));
                            }
                          }}
                        >
                          {recommendations.profile?.feedback[t.id] === 1
                            ? tr("Hapus suka")
                            : tr("Sukai vibe seperti ini")}
                        </button>
                        <button
                          onClick={async (event) => {
                            const menu = event.currentTarget.closest("details");
                            if (menu) {
                              menu.open = false;
                              menu.querySelector("summary")?.focus();
                            }
                            try {
                              await recommendations.sendFeedback(t, -1);
                              setNotice(
                                tr(
                                  "Dikurangi: rekomendasi mirip “{title}” akan dikurangi.",
                                  { title: t.title },
                                ),
                              );
                            } catch (e) {
                              setError(errorText(e));
                            }
                          }}
                        >
                          {tr("Kurangi lagu seperti ini")}
                        </button>
                        {t.channel && (
                          <button
                            onClick={(event) => {
                              const menu = event.currentTarget.closest("details");
                              if (menu) menu.open = false;
                              openChannel(t.channel, t.id);
                            }}
                          >
                            {tr("Lihat channel uploader")}
                          </button>
                        )}
                        <button
                          onClick={async (event) => {
                            const menu = event.currentTarget.closest("details");
                            if (menu) {
                              menu.open = false;
                              menu.querySelector("summary")?.focus();
                            }
                            try {
                              setNotice(
                                tr("Menyimpan {title} ke offline…", {
                                  title: t.title,
                                }),
                              );
                              await invoke("save_offline_track", {
                                track: { ...t, channel: t.channel ?? null },
                              });
                              window.dispatchEvent(new Event("offline-changed"));
                              showToast(
                                tr("Tersimpan offline: {title}", {
                                  title: t.title,
                                }),
                              );
                              setNotice("");
                            } catch (e) {
                              setNotice("");
                              setError(errorText(e));
                            }
                          }}
                        >
                          {tr("Simpan offline")}
                        </button>
                        <button
                          onClick={async (event) => {
                            const menu = event.currentTarget.closest("details");
                            if (menu) {
                              menu.open = false;
                              menu.querySelector("summary")?.focus();
                            }
                            try {
                              setNotice(tr("Menyiapkan radio dari “{title}”…", { title: t.title }));
                              const entries = await invoke<Entry[]>("start_song_radio", { track: t });
                              window.dispatchEvent(new Event("queue-changed"));
                              if (entries[0]) {
                                await playTrack(entries[0].track, entries[0].entry_id);
                              }
                              setNotice(
                                tr("Radio dimulai dari “{title}” ({count} lagu).", {
                                  title: t.title,
                                  count: entries.length,
                                }),
                              );
                            } catch (e) {
                              setError(errorText(e));
                            }
                          }}
                        >
                          {tr("Mulai radio dari lagu ini")}
                        </button>
                        <button
                          onClick={async (event) => {
                            const menu = event.currentTarget.closest("details");
                            if (menu) {
                              menu.open = false;
                              menu.querySelector("summary")?.focus();
                            }
                            try {
                              await invoke("enqueue_next", { track: t });
                              window.dispatchEvent(new Event("queue-changed"));
                              setNotice(
                                tr("{title} akan diputar berikutnya.", {
                                  title: t.title,
                                }),
                              );
                            } catch (e) {
                              setError(errorText(e));
                            }
                          }}
                        >
                          {tr("Putar berikutnya")}
                        </button>
                        <button
                          onClick={async (event) => {
                            const menu = event.currentTarget.closest("details");
                            if (menu) {
                              menu.open = false;
                              menu.querySelector("summary")?.focus();
                            }
                            try {
                              await invoke("enqueue", { track: t });
                              window.dispatchEvent(new Event("queue-changed"));
                              setNotice(
                                tr("{title} ditambahkan ke antrean.", {
                                  title: t.title,
                                }),
                              );
                            } catch (e) {
                              setError(errorText(e));
                            }
                          }}
                        >
                          {tr("Tambah ke antrean")}
                        </button>
                        <button
                          onClick={(event) => {
                            const menu = event.currentTarget.closest("details");
                            if (menu) {
                              menu.open = false;
                              menu.querySelector("summary")?.focus();
                            }
                            setDestination(t);
                          }}
                        >
                          {tr("Tambah ke playlist")}
                        </button>
                      </div>
                    </details>
                    </div>
                  </article>
                ))}
              </div>
            </>
          )}
        </section>
        {filter === "Semua" && shelf.id === "for-you" && <CommunityPlaylists onLoadingChange={setCommunityLoading} />}
        </Fragment>
      ))}
      {filter === "Koleksi" && (
        <section className="music-shelf">
          <h3>{tr("Playlist pribadi")}</h3>
          {!lists.length && (
            <p>{tr("Buat playlist melalui navigasi Playlist saya.")}</p>
          )}
          <div className="home-collections">
            {lists.map((p) => (
              <button
                key={p.id}
                onClick={() =>
                  window.dispatchEvent(
                    new CustomEvent("open-playlist", { detail: p.id }),
                  )
                }
              >
                <span className="collection-cover" aria-hidden="true">
                  {p.cover_video_id ? (
                    <img
                      src={`https://i.ytimg.com/vi/${p.cover_video_id}/hqdefault.jpg`}
                      alt=""
                      loading="lazy"
                    />
                  ) : (
                    p.name.slice(0, 1)
                  )}
                </span>
                <strong>{p.name}</strong>
              </button>
            ))}
          </div>
        </section>
      )}
      {destination && (
        <PlaylistPicker
          track={destination}
          onClose={() => setDestination(null)}
          onAdded={() =>
            setNotice(
              tr("{title} ditambahkan ke playlist.", {
                title: destination.title,
              }),
            )
          }
        />
      )}
    </section>
  );
}
type Listen = {
  id: number;
  video_id: string;
  title: string;
  artist: string | null;
  played_at: number;
};
export function History() {
  const { t: tr, locale } = useTranslation();
  const offlineIds = useOfflineIds();
  const [tab, setTab] = useState<"history" | "replay">("history");
  const [rows, setRows] = useState<Listen[]>([]),
    [error, setError] = useState("");
  useEffect(() => {
    let active = true;
    const update = () => {
      void invoke<Listen[]>("listening_history")
        .then((r) => {
          if (active) setRows(r);
        })
        .catch((e) => {
          if (active) setError(errorText(e));
        });
    };
    update();
    window.addEventListener("history-changed", update);
    return () => {
      active = false;
      window.removeEventListener("history-changed", update);
    };
  }, []);
  const groups = new Map<string, Listen[]>();
  const nowDate = new Date();
  const todayKey = nowDate.toDateString();
  const yesterdayKey = new Date(nowDate.getTime() - 86400000).toDateString();
  for (const row of rows) {
    const rowDate = new Date(row.played_at * 1000);
    const key = rowDate.toDateString();
    const date =
      key === todayKey
        ? tr("Hari ini")
        : key === yesterdayKey
          ? tr("Kemarin")
          : rowDate.toLocaleDateString(
              locale === "id" ? "id-ID" : "en-US",
              { weekday: "long", day: "numeric", month: "long", year: "numeric" },
            );
    const group = groups.get(date) ?? [];
    group.push(row);
    groups.set(date, group);
  }
  const formatRelative = (playedAt: number, isFirstToday: boolean) => {
    const diffMins = Math.max(0, Math.floor((Date.now() / 1000 - playedAt) / 60));
    if (isFirstToday && diffMins < 5) return tr("Sekarang");
    if (diffMins < 60) return `${diffMins}m`;
    if (diffMins < 24 * 60) return `${Math.floor(diffMins / 60)}j`;
    return new Date(playedAt * 1000).toLocaleTimeString(
      locale === "id" ? "id-ID" : "en-US",
      { hour: "2-digit", minute: "2-digit" },
    );
  };
  return (
    <section className="history-view">
      <div className="history-header-row">
        <div>
          <h2>{tab === "replay" ? "Sela Replay" : tr("Riwayat putar")}</h2>
          <p>
            {tab === "replay"
              ? tr("Statistik mendengarkan pribadimu di perangkat ini.")
              : tr("Lagu yang benar-benar mulai diputar di perangkat ini.")}
          </p>
        </div>
        <div className="home-chips" role="group" aria-label={tr("Tampilan riwayat")}>
          <button
            type="button"
            aria-pressed={tab === "history"}
            onClick={() => setTab("history")}
          >
            {tr("Riwayat putar")}
          </button>
          <button
            type="button"
            aria-pressed={tab === "replay"}
            onClick={() => setTab("replay")}
          >
            Sela Replay
          </button>
        </div>
      </div>
      {tab === "replay" ? (
        <Replay />
      ) : (
        <>
          {error && <p role="alert">{error}</p>}
          {!rows.length && (
            <p>{tr("Belum ada riwayat. Putar lagu dari Home atau pencarian.")}</p>
          )}
          {[...groups].map(([date, items]) => (
            <section className="history-group" key={date}>
              <h3>{date}</h3>
              {items.map((row, idx) => (
                <article
                  className="history-row"
                  key={row.id}
                  onClick={() =>
                    void playTrack({
                      id: row.video_id,
                      title: row.title,
                      channel: row.artist,
                    }).catch((e) => setError(errorText(e)))
                  }
                >
                  <img
                    src={`https://i.ytimg.com/vi/${row.video_id}/mqdefault.jpg`}
                    alt=""
                  />
                  <div>
                    <strong>{row.title}</strong>
                    <p>
                      {row.artist}
                      <span className="history-desktop-time">
                        {" · "}
                        {new Date(row.played_at * 1000).toLocaleTimeString(
                          locale === "id" ? "id-ID" : "en-US",
                          { hour: "2-digit", minute: "2-digit" },
                        )}
                      </span>
                    </p>
                  </div>
                  <span className="history-mobile-time">
                    {formatRelative(row.played_at, date === tr("Hari ini") && idx === 0)}
                  </span>
                  <button
                    onClick={(event) => {
                      event.stopPropagation();
                      void playTrack({
                        id: row.video_id,
                        title: row.title,
                        channel: row.artist,
                      }).catch((e) => setError(errorText(e)));
                    }}
                  >
                    {tr("Putar ulang")}
                  </button>
                </article>
              ))}
            </section>
          ))}
        </>
      )}
    </section>
  );
}
