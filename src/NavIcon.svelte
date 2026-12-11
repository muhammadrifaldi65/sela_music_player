<script lang="ts">
  let { id }: { id: string } = $props();
</script>

{#if id === "home"}
  <svg viewBox="0 0 24 24" aria-hidden="true">
    <path
      d="M3.5 10.5 12 3.5l8.5 7V19a1.8 1.8 0 0 1-1.8 1.8h-4.4v-5.6a1.3 1.3 0 0 0-1.3-1.3h-2a1.3 1.3 0 0 0-1.3 1.3v5.6H5.3A1.8 1.8 0 0 1 3.5 19v-8.5Z"
    />
  </svg>
{:else if id === "search"}
  <svg viewBox="0 0 24 24" aria-hidden="true">
    <circle cx="10.75" cy="10.75" r="6.75" />
    <path d="m15.8 15.8 4.45 4.45" />
  </svg>
{:else if id === "community"}
  <svg viewBox="0 0 24 24" aria-hidden="true">
    <circle cx="9" cy="8" r="3.2" />
    <path d="M3.5 19.2c.5-3 2.8-4.7 5.5-4.7s5 1.7 5.5 4.7" />
    <circle cx="16.4" cy="9.2" r="2.4" />
    <path d="M16.2 14.7c2.1.2 3.9 1.5 4.3 4.1" />
  </svg>
{:else if id === "history"}
  <svg viewBox="0 0 24 24" aria-hidden="true">
    <circle cx="12" cy="12" r="8.25" />
    <path d="M12 7.5V12l3.2 2" />
  </svg>
{:else}
  <svg viewBox="0 0 24 24" aria-hidden="true">
    <rect x="4" y="5" width="16" height="14" rx="2.5" />
    <path d="M10.5 15V9.5l5-1.1V14" />
    <circle cx="9.2" cy="15.2" r="1.3" fill="currentColor" stroke="none" />
    <circle cx="14.2" cy="14.1" r="1.3" fill="currentColor" stroke="none" />
  </svg>
{/if}
