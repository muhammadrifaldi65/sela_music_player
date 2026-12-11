import { mount } from "svelte";
import "./styles.css";

const isIsland =
  typeof window !== "undefined" &&
  new URLSearchParams(window.location.search).get("view") === "island";

if (isIsland) {
  document.documentElement.classList.add("island-mode");
  document.body.classList.add("island-mode");
  void import("./DynamicIsland.svelte").then(({ default: DynamicIsland }) => {
    mount(DynamicIsland, { target: document.getElementById("root")! });
  });
} else {
  void Promise.all([
    import("./Root.svelte"),
    import("./lyricState.svelte"),
    import("./sleepTimer.svelte"),
    import("./crossfade.svelte"),
    import("./lastSession"),
    import("./shortcuts"),
    import("./offlineStore.svelte"),
    import("./abLoop.svelte"),
    import("./genreDiscovery.svelte"),
  ]).then(
    ([
      { default: Root },
      { initializeLyrics },
      { initializeSleepTimer },
      { initializeCrossfade },
      { initializeLastSession },
      { initializeKeyboardShortcuts },
      { initializeOfflineStore },
      { initializeAbLoop },
      { initializeDiscoveryEvents },
    ]) => {
      initializeLyrics();
      initializeSleepTimer();
      initializeCrossfade();
      initializeLastSession();
      initializeKeyboardShortcuts();
      initializeOfflineStore();
      initializeAbLoop();
      initializeDiscoveryEvents();
      if (localStorage.getItem("sela.notchPinned") === "1") {
        void import("@tauri-apps/api/core").then(({ invoke }) =>
          invoke("set_island_pinned", { pinned: true }).catch(() => {}),
        );
      }
      mount(Root, { target: document.getElementById("root")! });
    },
  );
}
