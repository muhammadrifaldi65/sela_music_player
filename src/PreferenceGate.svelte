<script lang="ts">
  import { onMount, type Snippet } from "svelte";
  import { t } from "./i18n.svelte";
  import { initializeSettings } from "./settings.svelte";
  import {
    closePreferencesEditor,
    loadPreferences,
    preferencesStore,
    setSelectedGenres,
  } from "./preferences.svelte";
  import SelaIcon from "./SelaIcon.svelte";
  import GenreForm from "./GenreForm.svelte";

  let { children }: { children: Snippet } = $props();

  let dialogEl = $state<HTMLDialogElement | null>(null);

  onMount(() => {
    initializeSettings();
    void loadPreferences();
  });

  $effect(() => {
    if (!dialogEl) return;
    if (preferencesStore.editing && !dialogEl.open) {
      dialogEl.showModal();
    } else if (!preferencesStore.editing && dialogEl.open) {
      dialogEl.close();
    }
  });
</script>

{#if preferencesStore.selected === undefined}
  <main class="genre-start">
    <section>
      {#if preferencesStore.error}
        <h2>{t("Preferensi belum tersedia")}</h2>
        <p role="alert">{preferencesStore.error}</p>
        <button onclick={() => void loadPreferences()}>
          {t("Coba lagi")}
        </button>
      {:else}
        <p role="status">{t("Memuat selera musik…")}</p>
      {/if}
    </section>
  </main>
{:else if preferencesStore.selected === null}
  <main class="genre-start">
    <section>
      <p class="genre-brand">
        <SelaIcon size={32} />
        <span>Sela</span>
      </p>
      <GenreForm
        genres={preferencesStore.genres}
        initial={[]}
        onSaved={(val) => setSelectedGenres(val)}
      />
    </section>
  </main>
{:else}
  {@render children()}
  {#if preferencesStore.editing}
    <dialog
      bind:this={dialogEl}
      class="genre-dialog"
      aria-labelledby="genre-heading"
      oncancel={(event) => {
        event.preventDefault();
        if (!dialogEl?.querySelector('form[aria-busy="true"]')) {
          closePreferencesEditor();
        }
      }}
    >
      <GenreForm
        genres={preferencesStore.genres}
        initial={preferencesStore.selected}
        onSaved={(val) => {
          setSelectedGenres(val);
          closePreferencesEditor();
        }}
        onCancel={closePreferencesEditor}
      />
    </dialog>
  {/if}
{/if}
