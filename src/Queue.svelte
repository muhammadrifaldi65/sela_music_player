<script lang="ts">
  import { onMount } from "svelte";
  import { invoke } from "@tauri-apps/api/core";
  import { t, errorText } from "./i18n.svelte";
  import { playTrack, playback, type Entry } from "./playback.svelte";
  import { showToast } from "./toast.svelte";

  let entries = $state<Entry[]>([]);
  let error = $state("");
  let changing = $state(false);
  let savingOpen = $state(false);
  let saveName = $state("");
  let listEl = $state<HTMLOListElement | null>(null);
  let didQueueInitialScroll = false;
  let refreshRequest = 0;

  $effect(() => {
    const activeId = playback.state?.entryId;
    const list = listEl;
    const _len = entries.length;
    if (activeId == null || !list || _len === 0) return;
    const instant = !didQueueInitialScroll;
    const raf = requestAnimationFrame(() => {
      const currentItem = list.querySelector<HTMLLIElement>('li[aria-current="true"]');
      if (!currentItem) return;
      currentItem.scrollIntoView({
        block: "center",
        behavior:
          instant || document.documentElement.dataset.animations === "false"
            ? "auto"
            : "smooth",
      });
      didQueueInitialScroll = true;
    });
    return () => cancelAnimationFrame(raf);
  });

  async function refresh() {
    const request = ++refreshRequest;
    try {
      const next = await invoke<Entry[]>("queue_entries");
      if (request !== refreshRequest) return;
      entries = next;
      error = "";
    } catch (e) {
      if (request === refreshRequest) error = errorText(e);
    }
  }

  onMount(() => {
    void refresh();
    const changed = () => void refresh();
    window.addEventListener("queue-changed", changed);
    return () => {
      refreshRequest++;
      window.removeEventListener("queue-changed", changed);
    };
  });

  async function move(from: number, to: number) {
    if (from === to) return;
    const next = [...entries];
    const [entry] = next.splice(from, 1);
    next.splice(to, 0, entry);
    try {
      await invoke("reorder_queue", { ids: next.map((e) => e.entry_id) });
      window.dispatchEvent(new Event("queue-changed"));
    } catch (e) {
      error = errorText(e);
    }
  }
</script>

<section class="queue-panel" aria-label={t("Antrean")}>
  <div class="queue-panel-header">
    <h2>{t("Antrean")}</h2>
    <div class="queue-header-actions">
      <button
        type="button"
        class="queue-shuffle-btn"
        disabled={entries.length < 2}
        onclick={async () => {
          try {
            await invoke("shuffle_queue");
            window.dispatchEvent(new Event("queue-changed"));
            showToast(t("Antrean diacak."));
            error = "";
          } catch (e) {
            error = errorText(e);
          }
        }}
      >
        {t("Acak")}
      </button>
      <button
        type="button"
        class="queue-shuffle-btn"
        disabled={entries.length === 0}
        onclick={() => {
          saveName = t("Antrean Sela");
          savingOpen = !savingOpen;
        }}
      >
        {t("Simpan playlist")}
      </button>
      <button
        type="button"
        class="queue-shuffle-btn queue-clear-btn"
        disabled={entries.length < 2}
        onclick={async () => {
          try {
            const removed = await invoke<number>("clear_upcoming_queue");
            window.dispatchEvent(new Event("queue-changed"));
            if (removed > 0) {
              showToast(
                t("{count} lagu berikutnya dihapus dari antrean.", {
                  count: removed,
                }),
              );
            }
            error = "";
          } catch (e) {
            error = errorText(e);
          }
        }}
      >
        {t("Bersihkan")}
      </button>
    </div>
  </div>

  {#if savingOpen}
    <form
      class="queue-save-inline"
      onsubmit={async (event) => {
        event.preventDefault();
        const clean = saveName.trim();
        if (!clean) return;
        try {
          await invoke<number>("save_queue_as_playlist", { name: clean });
          window.dispatchEvent(new Event("library-changed"));
          showToast(t("Antrean disimpan ke playlist “{name}”.", { name: clean }));
          savingOpen = false;
          error = "";
        } catch (e) {
          error = errorText(e);
        }
      }}
    >
      <input
        type="text"
        bind:value={saveName}
        maxlength={120}
        required
        placeholder={t("Nama playlist baru")}
        aria-label={t("Nama playlist baru")}
      />
      <button type="submit" class="primary-button">
        {t("Simpan")}
      </button>
      <button
        type="button"
        class="secondary-action-btn"
        onclick={() => (savingOpen = false)}
      >
        {t("Batal")}
      </button>
    </form>
  {/if}

  <label class="queue-autoplay">
    {t("Putar otomatis")}
    <input
      type="checkbox"
      role="switch"
      checked={playback.state?.autoplay ?? false}
      disabled={!playback.state || changing}
      onchange={async (event) => {
        const autoplay = event.currentTarget.checked;
        changing = true;
        try {
          await invoke("set_playback_options", {
            repeat: playback.state?.repeat ?? "off",
            autoplay,
          });
          if (playback.state) {
            playback.state = { ...playback.state, autoplay };
          }
          error = "";
        } catch (err) {
          error = errorText(err);
        } finally {
          changing = false;
        }
      }}
    />
  </label>

  {#if entries.length === 0}
    <p>{t("Tambahkan lagu dari pencarian.")}</p>
  {/if}

  <ol bind:this={listEl}>
    {#each entries as e, index (e.entry_id)}
      <li
        class={playback.state?.entryId === e.entry_id ? "queue-song is-playing" : "queue-song"}
        aria-current={playback.state?.entryId === e.entry_id ? "true" : undefined}
        draggable="true"
        ondragstart={(event) =>
          event.dataTransfer?.setData("text/plain", String(e.entry_id))}
        ondragover={(event) => event.preventDefault()}
        ondrop={(event) => {
          event.preventDefault();
          const from = entries.findIndex(
            (item) =>
              item.entry_id === Number(event.dataTransfer?.getData("text/plain")),
          );
          if (from >= 0) void move(from, index);
        }}
      >
        <span class="queue-number">
          {#if playback.state?.entryId === e.entry_id}
            <span
              class="sela-eq-bars"
              class:is-paused={Boolean(playback.state?.paused)}
              aria-hidden="true"
            >
              <i></i><i></i><i></i>
            </span>
          {:else}
            {index + 1}
          {/if}
        </span>
        <img
          class="queue-artwork"
          src={`https://i.ytimg.com/vi/${encodeURIComponent(e.track.id)}/default.jpg`}
          alt=""
          loading="lazy"
        />
        <span class="queue-metadata">
          <strong>{e.track.title}</strong>
          <span>{e.track.channel}</span>
        </span>
        <div class="queue-song-actions">
          <button
            onclick={() =>
              void playTrack(e.track, e.entry_id).catch((err) => {
                error = errorText(err);
              })}
          >
            {t("Putar dari antrean")}
          </button>
          <button disabled={index === 0} onclick={() => void move(index, index - 1)}>
            {t("Naik")}
          </button>
          <button
            disabled={index === entries.length - 1}
            onclick={() => void move(index, index + 1)}
          >
            {t("Turun")}
          </button>
          <button
            onclick={async () => {
              try {
                await invoke("remove_queue_entry", { id: e.entry_id });
                window.dispatchEvent(new Event("queue-changed"));
              } catch (err) {
                error = errorText(err);
              }
            }}
          >
            {t("Hapus dari antrean")}
          </button>
        </div>
      </li>
    {/each}
  </ol>

  {#if error}
    <p role="alert">{error}</p>
  {/if}
</section>
