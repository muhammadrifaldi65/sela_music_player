<script lang="ts">
  import { onMount } from "svelte";
  import { invoke } from "@tauri-apps/api/core";
  import { listen } from "@tauri-apps/api/event";
  import { playback } from "./playback.svelte";
  import { i18n, t, errorText } from "./i18n.svelte";
  import { showToast } from "./toast.svelte";

  type CommentSort = {
    key: string;
    label: string;
    selected: boolean;
    token: string;
  };

  type CommentAuthor = {
    name: string;
    channelId: string | null;
    avatar: string | null;
    verified: boolean;
    isCreator: boolean;
    isArtist: boolean;
  };

  type CommentItem = {
    id: string;
    text: string;
    author: CommentAuthor;
    published: string | null;
    likeCount: string | null;
    replyCount: string | null;
    hearted: boolean;
    pinned: boolean;
    replyParams: string | null;
    replyPlaceholder: string | null;
  };

  type CommentThread = {
    comment: CommentItem;
    repliesToken: string | null;
    replies: CommentItem[];
  };

  type CommentsPage = {
    countText: string | null;
    sorts: CommentSort[];
    threads: CommentThread[];
    continuation: string | null;
    state: "ok" | "empty" | "disabled";
    endpoint: string;
    createParams: string | null;
    composerPlaceholder: string | null;
    signedIn: boolean;
  };

  type CommentRepliesPage = {
    replies: CommentItem[];
    continuation: string | null;
  };

  const sessionCache = new Map<string, CommentsPage>();

  const track = $derived(
    playback.selected ?? playback.current?.track ?? playback.state?.track ?? null,
  );
  const trackId = $derived(track?.id ?? null);
  const isLocal = $derived(
    Boolean(
      trackId && (trackId.startsWith("local:") || trackId.startsWith("content:")),
    ),
  );

  let loading = $state(false);
  let loadingMore = $state(false);
  let switchingSort = $state(false);
  let error = $state("");
  let page = $state<CommentsPage | null>(null);
  let expandedText = $state<Record<string, boolean>>({});
  let openReplies = $state<Record<string, boolean>>({});
  let loadingReplies = $state<Record<string, boolean>>({});
  let fetchedReplies = $state<Record<string, CommentItem[]>>({});
  let replyTokens = $state<Record<string, string | null>>({});

  // Composer & inline reply state
  let draftComment = $state("");
  let postingComment = $state(false);
  let postError = $state("");
  let activeReplyId = $state<string | null>(null);
  let draftReply = $state("");
  let postingReply = $state(false);
  let avatarStatus = $state<Record<string, "loaded" | "error">>({});

  const AVATAR_PALETTE = [
    "#3b82f6",
    "#8b5cf6",
    "#ec4899",
    "#10b981",
    "#f59e0b",
    "#06b6d4",
    "#ef4444",
    "#6366f1",
  ];

  function avatarBg(name: string) {
    let h = 0;
    for (let i = 0; i < name.length; i++) {
      h = (h * 31 + name.charCodeAt(i)) | 0;
    }
    return AVATAR_PALETTE[Math.abs(h) % AVATAR_PALETTE.length];
  }

  function cacheKey(id: string) {
    return `${id}:${i18n.locale}`;
  }

  async function loadInitial(id: string, force = false) {
    const key = cacheKey(id);
    if (!force && sessionCache.has(key)) {
      page = sessionCache.get(key) ?? null;
      error = "";
      loading = false;
      return;
    }
    loading = true;
    error = "";
    try {
      const res = await invoke<CommentsPage>("get_track_comments", {
        videoId: id,
        lang: i18n.locale === "en" ? "en" : "id",
      });
      if (trackId === id) {
        page = res;
        sessionCache.set(key, res);
      }
    } catch (e) {
      if (trackId === id) {
        error = errorText(e);
        page = null;
      }
    } finally {
      if (trackId === id) loading = false;
    }
  }

  onMount(() => {
    let alive = true;
    let unlisten: (() => void) | null = null;
    void listen("ytm-auth-changed", () => {
      if (!alive) return;
      sessionCache.clear();
      if (trackId && !isLocal) {
        void loadInitial(trackId, true);
      }
    }).then((fn) => {
      if (alive) unlisten = fn;
      else fn();
    });
    return () => {
      alive = false;
      unlisten?.();
    };
  });

  $effect(() => {
    const id = trackId;
    const local = isLocal;
    expandedText = {};
    openReplies = {};
    loadingReplies = {};
    fetchedReplies = {};
    replyTokens = {};
    draftComment = "";
    postError = "";
    activeReplyId = null;
    draftReply = "";
    error = "";
    if (!id || local) {
      page = null;
      loading = false;
      return;
    }
    void loadInitial(id, false);
  });

  async function submitComment(e: SubmitEvent) {
    e.preventDefault();
    const text = draftComment.trim();
    if (!text || !page?.createParams || postingComment) return;
    postingComment = true;
    postError = "";
    try {
      const created = await invoke<CommentItem>("post_track_comment", {
        text,
        params: page.createParams,
        endpoint: page.endpoint,
        lang: i18n.locale === "en" ? "en" : "id",
      });
      const newThread: CommentThread = {
        comment: created,
        repliesToken: null,
        replies: [],
      };
      const merged: CommentsPage = {
        ...page,
        state: "ok",
        threads: [newThread, ...page.threads],
      };
      page = merged;
      if (trackId) sessionCache.set(cacheKey(trackId), merged);
      draftComment = "";
      showToast(t("Komentar berhasil dikirim."));
    } catch (err) {
      postError = errorText(err);
    } finally {
      postingComment = false;
    }
  }

  async function submitReply(e: SubmitEvent, thread: CommentThread) {
    e.preventDefault();
    const text = draftReply.trim();
    const params = thread.comment.replyParams;
    if (!text || !params || !page || postingReply) return;
    postingReply = true;
    postError = "";
    try {
      const created = await invoke<CommentItem>("post_comment_reply", {
        text,
        params,
        endpoint: page.endpoint,
        lang: i18n.locale === "en" ? "en" : "id",
      });
      const cid = thread.comment.id;
      const prev = fetchedReplies[cid] ?? [];
      fetchedReplies = { ...fetchedReplies, [cid]: [created, ...prev] };
      openReplies = { ...openReplies, [cid]: true };
      draftReply = "";
      activeReplyId = null;
      showToast(t("Balasan berhasil dikirim."));
    } catch (err) {
      postError = errorText(err);
    } finally {
      postingReply = false;
    }
  }

  async function switchSort(sort: CommentSort) {
    if (!page || switchingSort || sort.selected) return;
    switchingSort = true;
    error = "";
    try {
      const res = await invoke<CommentsPage>("get_comments_page", {
        token: sort.token,
        endpoint: page.endpoint,
        lang: i18n.locale === "en" ? "en" : "id",
      });
      const updatedSorts = page.sorts.map((s) => ({
        ...s,
        selected: s.key === sort.key,
      }));
      const merged: CommentsPage = {
        ...res,
        countText: res.countText ?? page.countText,
        createParams: res.createParams ?? page.createParams,
        composerPlaceholder: res.composerPlaceholder ?? page.composerPlaceholder,
        sorts: res.sorts.length ? res.sorts : updatedSorts,
      };
      page = merged;
      if (trackId) sessionCache.set(cacheKey(trackId), merged);
    } catch (e) {
      error = errorText(e);
    } finally {
      switchingSort = false;
    }
  }

  async function loadMore() {
    if (!page?.continuation || loadingMore) return;
    loadingMore = true;
    try {
      const res = await invoke<CommentsPage>("get_comments_page", {
        token: page.continuation,
        endpoint: page.endpoint,
        lang: i18n.locale === "en" ? "en" : "id",
      });
      const seen = new Set(page.threads.map((th) => th.comment.id));
      const appended = res.threads.filter((th) => !seen.has(th.comment.id));
      const merged: CommentsPage = {
        ...page,
        threads: [...page.threads, ...appended],
        continuation: res.continuation,
      };
      page = merged;
      if (trackId) sessionCache.set(cacheKey(trackId), merged);
    } catch (e) {
      error = errorText(e);
    } finally {
      loadingMore = false;
    }
  }

  async function toggleReplies(thread: CommentThread) {
    const id = thread.comment.id;
    if (openReplies[id]) {
      openReplies = { ...openReplies, [id]: false };
      return;
    }
    openReplies = { ...openReplies, [id]: true };
    if (fetchedReplies[id] || !thread.repliesToken) return;
    await fetchMoreReplies(id, thread.repliesToken);
  }

  async function fetchMoreReplies(commentId: string, token: string) {
    if (!page || loadingReplies[commentId]) return;
    loadingReplies = { ...loadingReplies, [commentId]: true };
    try {
      const res = await invoke<CommentRepliesPage>("get_comment_replies", {
        token,
        endpoint: page.endpoint,
        lang: i18n.locale === "en" ? "en" : "id",
      });
      const prev = fetchedReplies[commentId] ?? [];
      const seen = new Set(prev.map((c) => c.id));
      const next = [...prev, ...res.replies.filter((c) => !seen.has(c.id))];
      fetchedReplies = { ...fetchedReplies, [commentId]: next };
      replyTokens = { ...replyTokens, [commentId]: res.continuation };
    } catch {
      // ignore reply load failure gracefully
    } finally {
      loadingReplies = { ...loadingReplies, [commentId]: false };
    }
  }

  function initials(name: string) {
    const cleaned = name.replace(/^@/, "").trim();
    return (cleaned[0] ?? "?").toUpperCase();
  }

  function sortLabel(sort: CommentSort) {
    if (sort.key === "top") return t("Teratas");
    if (sort.key === "newest") return t("Terbaru");
    return sort.label;
  }
</script>

<div class="yt-comments-panel">
  {#if !track}
    <div class="yt-comments-empty">
      <p>{t("Putar lagu untuk melihat komentar YouTube.")}</p>
    </div>
  {:else if isLocal}
    <div class="yt-comments-empty">
      <p>{t("Komentar YouTube hanya tersedia untuk lagu streaming.")}</p>
    </div>
  {:else if loading}
    <div class="yt-comments-header">
      <span class="yt-comments-count">{t("Memuat komentar…")}</span>
    </div>
    <div class="yt-comments-skeleton" aria-hidden="true">
      {#each [0, 1, 2, 3] as idx (idx)}
        <div class="yt-skel-row">
          <span class="yt-skel-avatar"></span>
          <div class="yt-skel-lines">
            <span style="width: 38%"></span>
            <span style="width: 92%"></span>
            <span style="width: 68%"></span>
          </div>
        </div>
      {/each}
    </div>
  {:else if error}
    <div class="yt-comments-empty">
      <p>{error}</p>
      <button
        type="button"
        class="yt-comments-pill-btn"
        onclick={() => trackId && void loadInitial(trackId, true)}
      >
        {t("Coba lagi")}
      </button>
    </div>
  {:else if !page || page.state === "disabled"}
    <div class="yt-comments-empty">
      <p>{t("Komentar tidak tersedia atau dinonaktifkan untuk lagu ini.")}</p>
    </div>
  {:else}
    <div class="yt-comments-header">
      <span class="yt-comments-count">
        {page.countText
          ? t("{count} komentar", { count: page.countText })
          : t("Komentar YouTube")}
      </span>
      {#if page.sorts.length > 1}
        <div class="yt-comments-sorts" role="group" aria-label={t("Urutkan komentar")}>
          {#each page.sorts as s (s.key)}
            <button
              type="button"
              class={`yt-sort-chip ${s.selected ? "is-active" : ""}`}
              disabled={switchingSort}
              onclick={() => void switchSort(s)}
            >
              {sortLabel(s)}
            </button>
          {/each}
        </div>
      {/if}
    </div>

    <!-- Aesthetic Comment Composer -->
    {#if page.createParams}
      <form class="yt-composer" onsubmit={(e) => void submitComment(e)}>
        <input
          type="text"
          class="yt-composer-input"
          bind:value={draftComment}
          maxlength={2000}
          disabled={postingComment}
          placeholder={page.composerPlaceholder || t("Tambahkan komentar…")}
          aria-label={t("Tambahkan komentar…")}
        />
        <button
          type="submit"
          class="yt-composer-send"
          disabled={!draftComment.trim() || postingComment}
          aria-label={t("Kirim komentar")}
          title={t("Kirim komentar")}
        >
          {#if postingComment}
            <span class="yt-send-dot">…</span>
          {:else}
            <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
              <path d="m22 2-7 20-4-9-9-4Z" />
              <path d="M22 2 11 13" />
            </svg>
          {/if}
        </button>
      </form>
    {:else if !page.signedIn}
      <div class="yt-signin-bar">
        <span>{t("Masuk akun YouTube Music untuk ikut berkomentar")}</span>
        <button
          type="button"
          class="yt-signin-btn"
          onclick={() => void invoke("ytm_open_login").catch(() => {})}
        >
          {t("Masuk")}
        </button>
      </div>
    {/if}

    {#if postError}
      <p class="yt-post-error" role="alert">{postError}</p>
    {/if}

    {#if page.threads.length === 0}
      <div class="yt-comments-empty">
        <p>{t("Belum ada komentar untuk lagu ini.")}</p>
      </div>
    {:else}
      <div class="yt-comments-scroll">
        {#each page.threads as thread (thread.comment.id)}
          {@const c = thread.comment}
          {@const isLong = c.text.length > 260}
          {@const isExp = Boolean(expandedText[c.id])}
          {@const repliesList = [
            ...(fetchedReplies[c.id] ?? []),
            ...thread.replies,
          ]}
          {@const nextReplyToken =
            c.id in replyTokens ? replyTokens[c.id] : thread.repliesToken}
          {@const avKey = `c:${c.id}`}
          {@const avState = avatarStatus[avKey]}

          <article class="yt-comment-card">
            <div
              class={`yt-comment-avatar ${c.author.avatar && !avState ? "is-loading" : ""}`}
              style={!c.author.avatar || avState === "error"
                ? `background: ${avatarBg(c.author.name)}`
                : undefined}
              aria-hidden="true"
            >
              {#if c.author.avatar && avState !== "error"}
                <img
                  src={c.author.avatar}
                  alt=""
                  loading="lazy"
                  referrerpolicy="no-referrer"
                  class={avState === "loaded" ? "is-loaded" : ""}
                  onload={() => {
                    avatarStatus = { ...avatarStatus, [avKey]: "loaded" };
                  }}
                  onerror={() => {
                    avatarStatus = { ...avatarStatus, [avKey]: "error" };
                  }}
                />
              {:else}
                <span>{initials(c.author.name)}</span>
              {/if}
            </div>

            <div class="yt-comment-body">
              <div class="yt-comment-meta">
                <strong
                  class={c.author.isCreator || c.author.isArtist
                    ? "is-creator"
                    : undefined}
                >
                  {c.author.name}
                </strong>
                {#if c.author.isArtist}
                  <span class="yt-badge yt-badge-artist">{t("Artis")}</span>
                {:else if c.author.isCreator}
                  <span class="yt-badge yt-badge-artist">{t("Kreator")}</span>
                {:else if c.author.verified}
                  <span class="yt-verified" title="Verified" aria-hidden="true">✓</span>
                {/if}
                {#if c.pinned}
                  <span class="yt-badge yt-badge-pin">{t("Dipin")}</span>
                {/if}
                {#if c.published}
                  <span class="yt-comment-time">{c.published}</span>
                {/if}
              </div>

              <p class={`yt-comment-text ${isLong && !isExp ? "is-clamped" : ""}`}>
                {c.text}
              </p>

              {#if isLong}
                <button
                  type="button"
                  class="yt-text-link"
                  onclick={() =>
                    (expandedText = { ...expandedText, [c.id]: !isExp })}
                >
                  {isExp ? t("Tampilkan lebih sedikit") : t("Baca selengkapnya")}
                </button>
              {/if}

              <div class="yt-comment-foot">
                {#if c.likeCount}
                  <span class="yt-stat">
                    <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true">
                      <path d="M7 10v12M15 5.88 14 10h5.83a2 2 0 0 1 1.92 2.56l-2.33 8A2 2 0 0 1 17.5 22H4a2 2 0 0 1-2-2v-8a2 2 0 0 1 2-2h2.76a2 2 0 0 0 1.79-1.11L12 2a3.13 3.13 0 0 1 3 3.88Z" />
                    </svg>
                    {c.likeCount}
                  </span>
                {/if}
                {#if c.hearted}
                  <span class="yt-heart-pill" title={t("Disukai kreator")}>
                    ♥ {t("Kreator")}
                  </span>
                {/if}
                {#if c.replyParams}
                  <button
                    type="button"
                    class="yt-reply-btn"
                    onclick={() => {
                      if (activeReplyId === c.id) {
                        activeReplyId = null;
                        draftReply = "";
                      } else {
                        activeReplyId = c.id;
                        draftReply = "";
                      }
                    }}
                  >
                    {activeReplyId === c.id ? t("Batal") : t("Balas")}
                  </button>
                {/if}
                {#if c.replyCount || thread.repliesToken || repliesList.length > 0}
                  <button
                    type="button"
                    class="yt-replies-toggle"
                    onclick={() => void toggleReplies(thread)}
                  >
                    {openReplies[c.id]
                      ? t("Sembunyikan balasan")
                      : c.replyCount
                        ? t("{count} balasan", { count: c.replyCount })
                        : t("Lihat balasan")}
                  </button>
                {/if}
              </div>

              {#if activeReplyId === c.id && c.replyParams}
                <form
                  class="yt-composer yt-composer-reply"
                  onsubmit={(e) => void submitReply(e, thread)}
                >
                  <input
                    type="text"
                    class="yt-composer-input"
                    bind:value={draftReply}
                    maxlength={2000}
                    disabled={postingReply}
                    placeholder={c.replyPlaceholder || t("Tulis balasan…")}
                    aria-label={t("Tulis balasan…")}
                  />
                  <button
                    type="submit"
                    class="yt-composer-send"
                    disabled={!draftReply.trim() || postingReply}
                    aria-label={t("Kirim balasan")}
                  >
                    {#if postingReply}
                      <span class="yt-send-dot">…</span>
                    {:else}
                      <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                        <path d="m22 2-7 20-4-9-9-4Z" />
                        <path d="M22 2 11 13" />
                      </svg>
                    {/if}
                  </button>
                </form>
              {/if}

              {#if openReplies[c.id]}
                <div class="yt-replies-list">
                  {#each repliesList as rep (rep.id)}
                    {@const rKey = `r:${rep.id}`}
                    {@const rState = avatarStatus[rKey]}
                    <div class="yt-reply-row">
                      <div
                        class={`yt-reply-avatar ${rep.author.avatar && !rState ? "is-loading" : ""}`}
                        style={!rep.author.avatar || rState === "error"
                          ? `background: ${avatarBg(rep.author.name)}`
                          : undefined}
                        aria-hidden="true"
                      >
                        {#if rep.author.avatar && rState !== "error"}
                          <img
                            src={rep.author.avatar}
                            alt=""
                            loading="lazy"
                            referrerpolicy="no-referrer"
                            class={rState === "loaded" ? "is-loaded" : ""}
                            onload={() => {
                              avatarStatus = { ...avatarStatus, [rKey]: "loaded" };
                            }}
                            onerror={() => {
                              avatarStatus = { ...avatarStatus, [rKey]: "error" };
                            }}
                          />
                        {:else}
                          <span>{initials(rep.author.name)}</span>
                        {/if}
                      </div>
                      <div class="yt-reply-copy">
                        <div class="yt-comment-meta">
                          <strong>{rep.author.name}</strong>
                          {#if rep.published}
                            <span class="yt-comment-time">{rep.published}</span>
                          {/if}
                        </div>
                        <p class="yt-comment-text">{rep.text}</p>
                      </div>
                    </div>
                  {/each}
                  {#if loadingReplies[c.id]}
                    <p class="yt-replies-loading">{t("Memuat balasan…")}</p>
                  {:else if nextReplyToken}
                    <button
                      type="button"
                      class="yt-text-link"
                      onclick={() => void fetchMoreReplies(c.id, nextReplyToken)}
                    >
                      {t("Muat balasan lainnya")}
                    </button>
                  {/if}
                </div>
              {/if}
            </div>
          </article>
        {/each}

        {#if page.continuation}
          <button
            type="button"
            class="yt-comments-more"
            disabled={loadingMore}
            onclick={() => void loadMore()}
          >
            {loadingMore ? t("Memuat…") : t("Muat komentar lainnya")}
          </button>
        {/if}
      </div>
    {/if}
  {/if}
</div>

<style>
  .yt-comments-panel {
    display: flex;
    flex-direction: column;
    height: 100%;
    min-height: 0;
    gap: 10px;
    color: rgba(255, 255, 255, 0.92);
  }

  .yt-comments-header {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 10px;
    flex-shrink: 0;
    padding: 0 2px;
  }

  .yt-comments-count {
    font-size: 12.5px;
    font-weight: 600;
    color: rgba(255, 255, 255, 0.64);
    letter-spacing: 0.01em;
  }

  .yt-comments-sorts {
    display: inline-flex;
    gap: 4px;
    padding: 3px;
    border-radius: 9999px;
    background: rgba(255, 255, 255, 0.07);
    backdrop-filter: blur(12px);
  }

  .yt-sort-chip {
    border: 0;
    padding: 4px 11px;
    min-height: 26px;
    border-radius: 9999px;
    background: transparent;
    color: rgba(255, 255, 255, 0.65);
    font-size: 11.5px;
    font-weight: 600;
    cursor: pointer;
    transition: background 150ms ease, color 150ms ease;
  }

  .yt-sort-chip.is-active {
    background: rgba(255, 255, 255, 0.16);
    color: #ffffff;
  }

  /* Sleek Glass Composer */
  .yt-composer {
    display: flex;
    align-items: center;
    gap: 8px;
    padding: 5px 6px 5px 14px;
    border-radius: 9999px;
    background: rgba(255, 255, 255, 0.07);
    border: 1px solid rgba(255, 255, 255, 0.1);
    backdrop-filter: blur(16px);
    flex-shrink: 0;
    transition: border-color 160ms ease, background 160ms ease;
  }

  .yt-composer:focus-within {
    border-color: color-mix(in srgb, var(--accent, #a8c9f5) 60%, transparent);
    background: rgba(255, 255, 255, 0.1);
  }

  .yt-composer-reply {
    margin-top: 8px;
    padding: 4px 5px 4px 12px;
  }

  .yt-composer-input {
    flex: 1;
    min-width: 0;
    border: 0 !important;
    background: transparent !important;
    color: #ffffff;
    font-size: 13px;
    padding: 4px 0 !important;
    min-height: 28px !important;
    outline: none;
    box-shadow: none !important;
  }

  .yt-composer-input::placeholder {
    color: rgba(255, 255, 255, 0.45);
  }

  .yt-composer-send {
    width: 32px;
    height: 32px;
    min-width: 32px;
    min-height: 32px;
    padding: 0;
    border: 0;
    border-radius: 50%;
    background: var(--accent, #a8c9f5);
    color: var(--on-accent, #083256);
    display: grid;
    place-items: center;
    flex-shrink: 0;
    cursor: pointer;
    transition: transform 150ms cubic-bezier(0.22, 1, 0.36, 1), opacity 150ms ease;
  }

  .yt-composer-send:disabled {
    opacity: 0.35;
    cursor: default;
  }

  .yt-composer-send:not(:disabled):active {
    transform: scale(0.9);
  }

  .yt-send-dot {
    font-size: 14px;
    font-weight: 700;
    line-height: 1;
  }

  .yt-signin-bar {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 10px;
    padding: 8px 10px 8px 14px;
    border-radius: 14px;
    background: rgba(255, 255, 255, 0.05);
    border: 1px solid rgba(255, 255, 255, 0.07);
    font-size: 12px;
    color: rgba(255, 255, 255, 0.68);
    flex-shrink: 0;
  }

  .yt-signin-btn {
    padding: 5px 12px;
    min-height: 28px;
    border: 0;
    border-radius: 9999px;
    background: rgba(255, 255, 255, 0.14);
    color: #ffffff;
    font-size: 11.5px;
    font-weight: 600;
    cursor: pointer;
    flex-shrink: 0;
  }

  .yt-post-error {
    margin: 0;
    font-size: 12px;
    color: #fca5a5;
    padding: 0 4px;
  }

  .yt-comments-scroll {
    flex: 1;
    min-height: 0;
    overflow-y: auto;
    display: flex;
    flex-direction: column;
    gap: 10px;
    padding: 4px 4px 28px 2px;
    mask-image: linear-gradient(
      to bottom,
      transparent 0%,
      #000 3%,
      #000 94%,
      transparent 100%
    );
    -webkit-mask-image: linear-gradient(
      to bottom,
      transparent 0%,
      #000 3%,
      #000 94%,
      transparent 100%
    );
  }

  .yt-comment-card {
    display: flex;
    align-items: flex-start;
    gap: 11px;
    padding: 11px 13px;
    border-radius: 16px;
    background: rgba(255, 255, 255, 0.045);
    border: 1px solid rgba(255, 255, 255, 0.05);
    transition: background 160ms ease;
  }

  .yt-comment-card:hover {
    background: rgba(255, 255, 255, 0.07);
  }

  .yt-comment-avatar,
  .yt-reply-avatar {
    position: relative;
    width: 32px;
    height: 32px;
    border-radius: 50%;
    overflow: hidden;
    flex-shrink: 0;
    background: rgba(255, 255, 255, 0.1);
    display: grid;
    place-items: center;
    font-size: 12px;
    font-weight: 700;
    color: #ffffff;
  }

  .yt-comment-avatar.is-loading,
  .yt-reply-avatar.is-loading {
    background: linear-gradient(
      110deg,
      rgba(255, 255, 255, 0.08) 20%,
      rgba(255, 255, 255, 0.22) 50%,
      rgba(255, 255, 255, 0.08) 80%
    );
    background-size: 220% 100%;
    animation: yt-avatar-shimmer 1.15s linear infinite;
  }

  .yt-reply-avatar {
    width: 24px;
    height: 24px;
    font-size: 10.5px;
  }

  .yt-comment-avatar img,
  .yt-reply-avatar img {
    width: 100%;
    height: 100%;
    object-fit: cover;
    opacity: 0;
    transition: opacity 220ms ease;
  }

  .yt-comment-avatar img.is-loaded,
  .yt-reply-avatar img.is-loaded {
    opacity: 1;
  }

  @keyframes yt-avatar-shimmer {
    from {
      background-position: 120% 0;
    }
    to {
      background-position: -120% 0;
    }
  }

  .yt-comment-body,
  .yt-reply-copy {
    flex: 1;
    min-width: 0;
    display: flex;
    flex-direction: column;
    gap: 4px;
  }

  .yt-comment-meta {
    display: flex;
    align-items: center;
    flex-wrap: wrap;
    gap: 6px;
    font-size: 12px;
  }

  .yt-comment-meta strong {
    font-weight: 600;
    color: rgba(255, 255, 255, 0.92);
    max-width: 200px;
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
  }

  .yt-comment-meta strong.is-creator {
    color: var(--accent, #a8c9f5);
  }

  .yt-comment-time {
    font-size: 11px;
    color: rgba(255, 255, 255, 0.45);
  }

  .yt-badge {
    font-size: 10px;
    font-weight: 700;
    padding: 1px 6px;
    border-radius: 9999px;
    letter-spacing: 0.02em;
  }

  .yt-badge-artist {
    background: color-mix(in srgb, var(--accent, #a8c9f5) 22%, transparent);
    color: var(--accent, #a8c9f5);
  }

  .yt-badge-pin {
    background: rgba(255, 255, 255, 0.12);
    color: rgba(255, 255, 255, 0.8);
  }

  .yt-verified {
    font-size: 10px;
    width: 14px;
    height: 14px;
    border-radius: 50%;
    background: rgba(255, 255, 255, 0.18);
    color: #ffffff;
    display: inline-grid;
    place-items: center;
  }

  .yt-comment-text {
    margin: 0;
    font-size: 13.5px;
    line-height: 1.5;
    color: rgba(255, 255, 255, 0.84);
    white-space: pre-line;
    word-break: break-word;
  }

  .yt-comment-text.is-clamped {
    display: -webkit-box;
    -webkit-line-clamp: 4;
    line-clamp: 4;
    -webkit-box-orient: vertical;
    overflow: hidden;
  }

  .yt-text-link {
    align-self: flex-start;
    padding: 0;
    min-height: 0;
    border: 0;
    background: transparent;
    color: var(--accent, #a8c9f5);
    font-size: 12px;
    font-weight: 600;
    cursor: pointer;
  }

  .yt-comment-foot {
    display: flex;
    align-items: center;
    flex-wrap: wrap;
    gap: 10px;
    margin-top: 3px;
  }

  .yt-stat {
    display: inline-flex;
    align-items: center;
    gap: 4px;
    font-size: 11.5px;
    color: rgba(255, 255, 255, 0.56);
  }

  .yt-heart-pill {
    font-size: 11px;
    font-weight: 600;
    color: #ff6b8b;
  }

  .yt-reply-btn {
    padding: 2px 8px;
    min-height: 24px;
    border: 0;
    border-radius: 9999px;
    background: transparent;
    color: rgba(255, 255, 255, 0.7);
    font-size: 11.5px;
    font-weight: 600;
    cursor: pointer;
  }

  .yt-reply-btn:hover {
    background: rgba(255, 255, 255, 0.08);
    color: #ffffff;
  }

  .yt-replies-toggle {
    padding: 2px 9px;
    min-height: 24px;
    border: 0;
    border-radius: 9999px;
    background: rgba(255, 255, 255, 0.08);
    color: var(--accent, #a8c9f5);
    font-size: 11.5px;
    font-weight: 600;
    cursor: pointer;
  }

  .yt-replies-list {
    margin-top: 8px;
    padding-left: 10px;
    border-left: 2px solid rgba(255, 255, 255, 0.1);
    display: flex;
    flex-direction: column;
    gap: 10px;
  }

  .yt-reply-row {
    display: flex;
    align-items: flex-start;
    gap: 8px;
  }

  .yt-replies-loading {
    margin: 0;
    font-size: 12px;
    color: rgba(255, 255, 255, 0.55);
  }

  .yt-comments-more,
  .yt-comments-pill-btn {
    align-self: center;
    margin-top: 6px;
    padding: 8px 18px;
    min-height: 36px;
    border: 1px solid rgba(255, 255, 255, 0.12);
    border-radius: 9999px;
    background: rgba(255, 255, 255, 0.08);
    color: #ffffff;
    font-size: 12.5px;
    font-weight: 600;
    cursor: pointer;
  }

  .yt-comments-empty {
    flex: 1;
    display: flex;
    flex-direction: column;
    align-items: center;
    justify-content: center;
    text-align: center;
    gap: 10px;
    padding: 28px 16px;
    color: rgba(255, 255, 255, 0.56);
    font-size: 13.5px;
  }

  .yt-comments-skeleton {
    display: flex;
    flex-direction: column;
    gap: 12px;
  }

  .yt-skel-row {
    display: flex;
    gap: 11px;
    padding: 12px;
    border-radius: 16px;
    background: rgba(255, 255, 255, 0.04);
  }

  .yt-skel-avatar {
    width: 32px;
    height: 32px;
    border-radius: 50%;
    background: rgba(255, 255, 255, 0.1);
    flex-shrink: 0;
  }

  .yt-skel-lines {
    flex: 1;
    display: flex;
    flex-direction: column;
    gap: 7px;
  }

  .yt-skel-lines span {
    display: block;
    height: 10px;
    border-radius: 9999px;
    background: rgba(255, 255, 255, 0.09);
    animation: yt-skel-pulse 1.3s ease-in-out infinite;
  }

  @keyframes yt-skel-pulse {
    0%, 100% {
      opacity: 0.45;
    }
    50% {
      opacity: 0.9;
    }
  }
</style>
