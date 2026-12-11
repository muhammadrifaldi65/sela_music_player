<script lang="ts">
  import { onMount } from "svelte";
  import HomeContent from "./HomeContent.svelte";

  let generation = $state(0);
  let busy = $state(true);
  let refreshing = true;

  function reportLoading(loading: boolean) {
    refreshing = loading;
    busy = loading;
  }

  function triggerRefresh() {
    if (refreshing) return;
    refreshing = true;
    busy = true;
    generation += 1;
  }

  onMount(() => {
    window.addEventListener("sela-refresh-home", triggerRefresh);
    return () => window.removeEventListener("sela-refresh-home", triggerRefresh);
  });
</script>

<div class="home-root">
  {#key generation}
    <HomeContent
      {busy}
      onLoadingChange={reportLoading}
      onRefresh={triggerRefresh}
    />
  {/key}
</div>
