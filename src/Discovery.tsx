import { useTranslation, t as tr, errorText } from "./i18n";
import { Fragment, useCallback, useEffect, useRef, useState, type ReactNode } from "react";
import { invoke } from "@tauri-apps/api/core";
import { playTrack, type Entry, type Track } from "./playback";
import { PlaylistPicker } from "./PlaylistPicker";
import { useGenreDiscovery } from "./GenreDiscovery";
import { CommunityPlaylists } from "./CommunityPlaylists";
import { Replay } from "./Replay";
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
            {busy ? tr("Memuat…") : tr("Segarkan Home")}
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
  const recommendations = useGenreDiscovery();
  const [libraryLoading, setLibraryLoading] = useState(true);
  const [communityLoading, setCommunityLoading] = useState(true);
  const [feed, setFeed] = useState<HomeShelf[]>([]),
    [recent, setRecent] = useState<Track[]>([]),
    [lists, setLists] = useState<{ id: number; name: string }[]>([]),
    [error, setError] = useState(""),
    [loading, setLoading] = useState(true),
    [filter, setFilter] = useState("Semua"),
    [destination, setDestination] = useState<Track | null>(null),
    [notice, setNotice] = useState("");
  const busy = loading || libraryLoading || recommendations.loading ||
    (filter === "Semua" && communityLoading);
  useEffect(() => {
    onLoadingChange(busy);
  }, [busy, onLoadingChange]);
  async function load() {
    setLoading(true);
    setError("");
    try {
      setFeed(await invoke<HomeShelf[]>("music_home"));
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
        invoke<{ id: number; name: string }[]>("playlists"),
      ])
        .then(([history, playlists]) => {
          if (!active) return;
          const failures = [history, playlists].flatMap((result) =>
            result.status === "rejected" ? [errorText(result.reason)] : [],
          );
          if (failures.length) setError(failures.join(" "));
          const seen = new Set<string>();
          setRecent(
            (history.status === "fulfilled" ? history.value : [])
              .filter((r) => {
                if (seen.has(r.video_id)) return false;
                seen.add(r.video_id);
                return true;
              })
              .slice(0, 10)
              .map((r) => ({
                id: r.video_id,
                title: r.title,
                channel: r.artist,
              })),
          );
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
          <div className="home-chips">
            <button className="taste-button" onClick={recommendations.edit}>
              {tr("Selera musik")}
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
                  ? tr(
                      "Penemuan berbasis pencarian genre di YouTube: {genres}. Bukan klasifikasi genre terverifikasi.",
                      { genres: recommendations.labels },
                    )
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
              {recommendations.loading && (
                <p role="status">{tr("Mencari musik sesuai genre pilihan…")}</p>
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
                      <strong title={t.title}>{t.title}</strong>
                      <p title={t.channel ?? undefined}>{t.channel}</p>
                    </div>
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
                <span>{p.name.slice(0, 1)}</span>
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
  for (const row of rows) {
    const date = new Date(row.played_at * 1000).toLocaleDateString(
      locale === "id" ? "id-ID" : "en-US",
      { weekday: "long", day: "numeric", month: "long", year: "numeric" },
    );
    const group = groups.get(date) ?? [];
    group.push(row);
    groups.set(date, group);
  }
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
              {items.map((row) => (
                <article className="history-row" key={row.id}>
                  <img
                    src={`https://i.ytimg.com/vi/${row.video_id}/mqdefault.jpg`}
                    alt=""
                  />
                  <div>
                    <strong>{row.title}</strong>
                    <p>
                      {row.artist} ·{" "}
                      {new Date(row.played_at * 1000).toLocaleTimeString(
                        locale === "id" ? "id-ID" : "en-US",
                        { hour: "2-digit", minute: "2-digit" },
                      )}
                    </p>
                  </div>
                  <button
                    onClick={() =>
                      void playTrack({
                        id: row.video_id,
                        title: row.title,
                        channel: row.artist,
                      }).catch((e) => setError(errorText(e)))
                    }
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
