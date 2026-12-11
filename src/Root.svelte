<script lang="ts">
  import PreferenceGate from "./PreferenceGate.svelte";
  import App from "./App.svelte";
  import NowPlaying from "./NowPlaying.svelte";
</script>

<PreferenceGate>
  <App />
  <NowPlaying />
</PreferenceGate>
