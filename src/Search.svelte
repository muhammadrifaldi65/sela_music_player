<script lang="ts">
  import { onMount } from "svelte";
  import { invoke } from "@tauri-apps/api/core";
  import { t, errorText } from "./i18n.svelte";
  import {
    playTrack,
    type Entry,
    type Track,
  } from "./playback.svelte";
  import { trackArtworkUrl } from "./artwork";
  import PlaylistPicker from "./PlaylistPicker.svelte";
  import { openChannel } from "./channelNav";
  import { showToast } from "./toast.svelte";
  import {
    discoveryStore,
    loadDiscoveryFeed,
    retryDiscovery,
  } from "./genreDiscovery.svelte";
  import {
    openPreferencesEditor,
    preferencesStore,
  } from "./preferences.svelte";
  import "./Search.css";

  const historyKey = "music-search-history";
  const moods = [
    { title: "Santai", query: "chill relaxing music" },
    { title: "Fokus", query: "instrumental focus study music" },
    { title: "Semangat", query: "feel good upbeat music" },
    { title: "Olahraga", query: "workout music" },
  ];

  function readHistory(): string[] {
    try {
      const value: unknown = JSON.parse(localStorage.getItem(historyKey) ?? "[]");
      return Array.isArray(value)
        ? [
            ...new Set(
              value
                .filter(
                  (item): item is string =>
                    typeof item === "string" && !!item.trim() && item.length <= 200,
                )
                .map((item) => item.trim()),
            ),
          ].slice(0, 8)
        : [];
    } catch {
      return [];
    }
  }

  let recent = $state(readHistory());
  let attempt = $state(0);
  let inputEl = $state<HTMLInputElement | null>(null);
  let query = $state("");
  let tracks = $state<Track[]>([]);
  let error = $state("");
  let busy = $state(false);
  let current = $state("");
  let adding = $state<Track | null>(null);
  let notice = $state("");
  let suggestions = $state<string[]>([]);
  let suggestOpen = $state(false);
  let suggestIdx = $state(-1);

  let revision = 0;
  let suggestRevision = 0;
  let playing = 0;

  function updateHistory(next: string[]) {
    recent = next;
    try {
      localStorage.setItem(historyKey, JSON.stringify(next));
    } catch {
      notice = t("Riwayat pencarian hanya tersedia selama sesi ini.");
    }
  }

  function remember(value: string) {
    const term = value.trim().replace(/\s+/g, " ").slice(0, 200);
    if (term) {
      updateHistory(
        [
          term,
          ...recent.filter(
            (item) => item.toLocaleLowerCase() !== term.toLocaleLowerCase(),
          ),
        ].slice(0, 8),
      );
    }
  }

  function search(value: string) {
    remember(value);
    suggestOpen = false;
    suggestions = [];
    suggestIdx = -1;
    query = value.trim();
    attempt += 1;
  }

  $effect(() => {
    const q = query.trim();
    const id = ++suggestRevision;
    if (q.length < 2) {
      suggestions = [];
      suggestIdx = -1;
      return;
    }
    const timer = setTimeout(() => {
      void invoke<string[]>("search_suggestions", { query: q })
        .then((list) => {
          if (id === suggestRevision) {
            suggestions = list;
            suggestIdx = -1;
          }
        })
        .catch(() => {
          if (id === suggestRevision) suggestions = [];
        });
    }, 180);
    return () => clearTimeout(timer);
  });

  onMount(() => {
    if (!discoveryStore.loadedOnce) {
      void loadDiscoveryFeed(false);
    }
    const onExternalQuery = (event: Event) => {
      const q = (event as CustomEvent<string>).detail;
      if (typeof q === "string" && q.trim()) {
        search(q.trim());
        requestAnimationFrame(() => inputEl?.focus());
      }
    };
    window.addEventListener("open-search-query", onExternalQuery);
    return () =>
      window.removeEventListener("open-search-query", onExternalQuery);
  });

  $effect(() => {
    const q = query.trim();
    const _a = attempt;
    const id = ++revision;
    if (!q) {
      tracks = [];
      busy = false;
      error = "";
      return;
    }
    busy = true;
    tracks = [];
    error = "";
    const timer = setTimeout(() => {
      void invoke<{ entries?: Track[] }>("search", { query: q })
        .then((r) => {
          if (id === revision) {
            tracks = r.entries ?? [];
          }
        })
        .catch((e) => {
          if (id === revision) error = errorText(e);
        })
        .finally(() => {
          if (id === revision) busy = false;
        });
    }, 380);
    return () => {
      clearTimeout(timer);
      revision++;
    };
  });

  async function play(track: Track) {
    remember(query);
    const request = ++playing;
    try {
      current = t("Memuat {title}", { title: track.title });
      await playTrack(track);
      if (request === playing) {
        current = track.title;
        error = "";
      }
    } catch (e) {
      if (request === playing) {
        current = "";
        error = errorText(e);
      }
    }
  }

  const selectedGenres = $derived(preferencesStore.selected ?? []);
</script>

<section class="search-surface" aria-label={t("Cari musik")}>
  <h2>{t("Cari")}</h2>
  <div class="search-bar-wrap">
    <form
      class="search-form"
      role="search"
      onsubmit={(event) => {
        event.preventDefault();
        if (suggestOpen && suggestIdx >= 0 && suggestions[suggestIdx]) {
          search(suggestions[suggestIdx]);
        } else {
          search(query);
        }
      }}
    >
      <svg
        width="22"
        height="22"
        viewBox="0 0 24 24"
        fill="none"
        stroke="currentColor"
        stroke-width="1.5"
        aria-hidden="true"
      >
        <circle cx="10.5" cy="10.5" r="7.5" />
        <path d="m16 16 5 5" />
      </svg>
      <input
        bind:this={inputEl}
        id="search"
        type="search"
        aria-label={t("Cari musik di YouTube")}
        aria-keyshortcuts="Control+k Meta+k"
        autocomplete="off"
        maxlength={200}
        bind:value={query}
        onfocus={() => (suggestOpen = true)}
        oninput={() => (suggestOpen = true)}
        onblur={() => setTimeout(() => (suggestOpen = false), 140)}
        onkeydown={(e) => {
          if (!suggestOpen || !suggestions.length) return;
          if (e.key === "ArrowDown") {
            e.preventDefault();
            suggestIdx = (suggestIdx + 1) % suggestions.length;
          } else if (e.key === "ArrowUp") {
            e.preventDefault();
            suggestIdx = (suggestIdx - 1 + suggestions.length) % suggestions.length;
          } else if (e.key === "Escape") {
            suggestOpen = false;
            suggestIdx = -1;
          }
        }}
        placeholder={t("Judul lagu atau artis")}
      />
      <kbd>Ctrl+K</kbd>
      <button type="submit" disabled={!query.trim()}>{t("Cari")}</button>
    </form>

    {#if suggestOpen && suggestions.length > 0 && query.trim().length >= 2}
      <ul class="search-suggestions" role="listbox" aria-label={t("Saran pencarian")}>
        {#each suggestions as item, idx (item)}
          <li>
            <button
              type="button"
              role="option"
              aria-selected={idx === suggestIdx}
              class={idx === suggestIdx ? "is-active" : undefined}
              onmousedown={(e) => {
                e.preventDefault();
                search(item);
              }}
            >
              <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true">
                <circle cx="11" cy="11" r="7" />
                <path d="m20 20-4.35-4.35" />
              </svg>
              <span>{item}</span>
            </button>
          </li>
        {/each}
      </ul>
    {/if}
  </div>

  {#if recent.length > 0}
    <section class="search-recent" aria-labelledby="search-recent-heading">
      <div class="search-section-heading">
        <h3 id="search-recent-heading">{t("Pencarian terbaru")}</h3>
        <button onclick={() => updateHistory([])}>{t("Hapus semua")}</button>
      </div>
      <ul>
        {#each recent as term (term)}
          <li>
            <button onclick={() => search(term)}>{term}</button>
            <button
              aria-label={t("Hapus pencarian {query}", { query: term })}
              onclick={() =>
                updateHistory(recent.filter((item) => item !== term))}
            >
              ×
            </button>
          </li>
        {/each}
      </ul>
    </section>
  {/if}

  {#if busy}
    <p role="status">{t("Mencari…")}</p>
  {/if}
  {#if error}
    <p role="alert">{error}</p>
  {/if}
  {#if notice}
    <p role="status">{notice}</p>
  {/if}
  {#if current}
    <p role="status">{current}</p>
  {/if}
  {#if query.trim() && !busy && !error && !tracks.length}
    <p>{t("Tidak ada hasil. Coba judul atau artis lain.")}</p>
  {/if}

  {#if !query.trim()}
    <div class="search-discovery">
      <section aria-labelledby="search-for-you">
        <div class="search-section-heading">
          <h3 id="search-for-you">{t("Untuk kamu")}</h3>
          <button onclick={openPreferencesEditor}>{t("Selera musik")}</button>
        </div>
        <p class="search-description">
          {t("Pilihan berdasarkan genre favoritmu")}
        </p>
        {#if discoveryStore.loading}
          <p role="status">{t("Memuat rekomendasi…")}</p>
        {/if}
        {#if discoveryStore.errors.length > 0}
          <div role="alert">
            {#each discoveryStore.errors as message (message)}
              <p>{message}</p>
            {/each}
            <button onclick={retryDiscovery} disabled={discoveryStore.loading}>
              {t("Coba lagi")}
            </button>
          </div>
        {/if}
        <div class="search-tile-grid">
          {#each discoveryStore.items.slice(0, 8) as track (track.id)}
            <button
              class="search-art-tile"
              onclick={() => search(track.channel || track.title)}
            >
              <img
                src={`https://i.ytimg.com/vi/${encodeURIComponent(track.id)}/hqdefault.jpg`}
                alt=""
                loading="lazy"
              />
              <span>{track.channel || track.title}</span>
              <small>{track.title}</small>
            </button>
          {/each}
          {#if !discoveryStore.items.length}
            {#each preferencesStore.genres.filter((g) => selectedGenres.includes(g.id)) as genre (genre.id)}
              <button
                class="search-art-tile search-genre-tile"
                onclick={() => search(genre.query)}
              >
                <span>{genre.label}</span>
                <small>{t("Jelajahi genre")}</small>
              </button>
            {/each}
          {/if}
        </div>
      </section>

      <section aria-labelledby="search-moods">
        <div class="search-section-heading">
          <h3 id="search-moods">{t("Suasana & momen")}</h3>
        </div>
        <div class="search-tile-grid">
          {#each moods as mood (mood.title)}
            <button
              class="search-mood-tile"
              onclick={() => search(mood.query)}
            >
              <span>{t(mood.title)}</span>
              <svg
                width="42"
                height="42"
                viewBox="0 0 42 42"
                fill="none"
                stroke="currentColor"
                stroke-width="2"
                aria-hidden="true"
              >
                <path d="M7 16v10m7-17v24m7-20v16m7-24v32m7-20v8" />
              </svg>
            </button>
          {/each}
        </div>
      </section>
    </div>
  {/if}

  <div class="track-grid">
    {#each tracks as item (item.id)}
      <article>
        <div class="track-result-main">
          <button
            type="button"
            class="track-result-art"
            aria-label={t("Putar {title}", { title: item.title })}
            onclick={() => void play(item)}
          >
            <img
              width="96"
              alt=""
              src={trackArtworkUrl(item, "mqdefault")}
            />
            <span aria-hidden="true">▶</span>
          </button>
          <div class="track-result-meta">
            <strong title={item.title}>{item.title}</strong>
            {#if item.channel}
              <button
                type="button"
                class="card-channel-link"
                title={item.channel}
                onclick={() => openChannel(item.channel, item.id)}
              >
                {item.channel} ›
              </button>
            {:else}
              <p></p>
            {/if}
          </div>
        </div>
        <div class="track-result-actions">
          <button class="primary-button" onclick={() => void play(item)}>
            {t("Putar")}
          </button>
          <button
            onclick={async () => {
              remember(query);
              try {
                notice = t("Menyiapkan radio dari “{title}”…", {
                  title: item.title,
                });
                const entries = await invoke<Entry[]>("start_song_radio", {
                  track: { ...item, channel: item.channel ?? null },
                });
                window.dispatchEvent(new Event("queue-changed"));
                if (entries[0]) {
                  await playTrack(entries[0].track, entries[0].entry_id);
                }
                notice = t("Radio dimulai dari “{title}” ({count} lagu).", {
                  title: item.title,
                  count: entries.length,
                });
              } catch (e) {
                error = errorText(e);
              }
            }}
          >
            {t("Mulai radio")}
          </button>
          <button
            onclick={async () => {
              remember(query);
              try {
                await invoke("enqueue_next", {
                  track: { ...item, channel: item.channel ?? null },
                });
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
            onclick={async () => {
              remember(query);
              try {
                notice = t("Menyimpan {title} ke offline…", {
                  title: item.title,
                });
                await invoke("save_offline_track", {
                  track: { ...item, channel: item.channel ?? null },
                });
                window.dispatchEvent(new Event("offline-changed"));
                notice = t("Tersimpan offline: {title}", { title: item.title });
              } catch (e) {
                notice = "";
                error = errorText(e);
              }
            }}
          >
            {t("Simpan offline")}
          </button>
          <button
            onclick={() => {
              remember(query);
              adding = item;
            }}
          >
            {t("Tambah ke playlist")}
          </button>
          <button
            onclick={async () => {
              remember(query);
              try {
                await invoke("enqueue", {
                  track: { ...item, channel: item.channel ?? null },
                });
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
            onclick={async () => {
              try {
                await invoke("block_item", {
                  kind: "track",
                  key: item.id,
                  label: item.title,
                });
                tracks = tracks.filter((tr) => tr.id !== item.id);
                window.dispatchEvent(new Event("blocked-changed"));
                showToast(t("Lagu diblokir: {title}", { title: item.title }));
              } catch (e) {
                error = errorText(e);
              }
            }}
          >
            {t("Blokir lagu")}
          </button>
        </div>
      </article>
    {/each}
  </div>

  {#if adding}
    <PlaylistPicker
      track={adding}
      onClose={() => (adding = null)}
      onAdded={() => {
        if (adding) {
          notice = t("{title} ditambahkan ke playlist.", {
            title: adding.title,
          });
        }
      }}
    />
  {/if}
</section>
