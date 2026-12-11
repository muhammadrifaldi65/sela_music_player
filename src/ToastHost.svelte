<script lang="ts">
  import { toastStore } from "./toast.svelte";
</script>

{#if toastStore.items.length > 0}
  <div class="sela-toast-stack" role="status" aria-live="polite">
    {#each toastStore.items as item (item.id)}
      <div
        class={item.tone === "error" ? "sela-toast sela-toast-error" : "sela-toast"}
      >
        {item.message}
      </div>
    {/each}
  </div>
{/if}
