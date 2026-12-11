<script lang="ts">
  import { invoke } from "@tauri-apps/api/core";
  import { t, errorText } from "./i18n.svelte";

  let {
    id,
    name,
    onSaved,
  }: {
    id: number;
    name: string;
    onSaved: () => Promise<void>;
  } = $props();

  let editing = $state(false);
  let value = $state("");
  let error = $state("");
</script>

{#if editing}
  <form
    onsubmit={async (e) => {
      e.preventDefault();
      try {
        await invoke("rename_playlist", { id, name: value });
        await onSaved();
        window.dispatchEvent(new Event("library-changed"));
        editing = false;
        error = "";
      } catch (err) {
        error = errorText(err);
      }
    }}
  >
    <label>
      {t("Nama baru")}
      <input bind:value required maxlength={120} />
    </label>
    <button>{t("Simpan nama")}</button>
    <button type="button" onclick={() => (editing = false)}>
      {t("Batal")}
    </button>
    {#if error}
      <p role="alert">{error}</p>
    {/if}
  </form>
{:else}
  <button
    onclick={() => {
      value = name;
      editing = true;
    }}
  >
    {t("Ubah nama")}
  </button>
{/if}
