<script lang="ts">
  import { onMount, untrack } from "svelte";
  import { invoke } from "@tauri-apps/api/core";
  import { t, errorText } from "./i18n.svelte";
  import type { Genre } from "./preferences.svelte";

  let {
    genres,
    initial,
    onSaved,
    onCancel,
  }: {
    genres: Genre[];
    initial: string[];
    onSaved: (value: string[]) => void;
    onCancel?: () => void;
  } = $props();

  let selected = $state<string[]>(untrack(() => [...initial]));
  let busy = $state(false);
  let error = $state("");
  let headingEl = $state<HTMLHeadingElement | null>(null);

  onMount(() => {
    headingEl?.focus();
  });

  async function save(event: SubmitEvent) {
    event.preventDefault();
    if (busy || !selected.length) return;
    busy = true;
    error = "";
    try {
      const saved = await invoke<string[]>("save_music_preferences", {
        genres: selected,
      });
      onSaved(saved);
    } catch (err) {
      error = t("Selera musik belum tersimpan.") + " " + errorText(err);
      busy = false;
    }
  }
</script>

<form class="genre-form" onsubmit={(event) => void save(event)} aria-busy={busy}>
  <h2 id="genre-heading" bind:this={headingEl} tabindex="-1">
    {onCancel ? t("Selera musik") : t("Musik apa yang kamu suka?")}
  </h2>
  <p id="genre-help">
    {t(
      "Pilih satu atau lebih genre. Kamu bisa mengubahnya kapan saja lewat Selera musik.",
    )}
  </p>
  <fieldset disabled={busy} aria-describedby="genre-help">
    <legend>{t("Genre favorit")}</legend>
    <div class="genre-options">
      {#each genres as genre (genre.id)}
        <label>
          <input
            type="checkbox"
            checked={selected.includes(genre.id)}
            onchange={(event) => {
              selected = event.currentTarget.checked
                ? [...selected, genre.id]
                : selected.filter((id) => id !== genre.id);
            }}
          />
          <span>{genre.label}</span>
        </label>
      {/each}
    </div>
  </fieldset>
  <p class="genre-selection" role="status">
    {selected.length
      ? t("{count} genre dipilih", { count: selected.length })
      : t("Pilih minimal satu genre untuk melanjutkan.")}
  </p>
  {#if error}
    <p role="alert">{error}</p>
  {/if}
  <div class="genre-actions">
    {#if onCancel}
      <button type="button" disabled={busy} onclick={onCancel}>
        {t("Batal")}
      </button>
    {/if}
    <button type="submit" disabled={busy || !selected.length}>
      {busy
        ? t("Menyimpan…")
        : onCancel
          ? t("Simpan selera")
          : t("Mulai mendengarkan")}
    </button>
  </div>
</form>
