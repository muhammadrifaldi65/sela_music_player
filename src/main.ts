import { mount } from "svelte";
import "./styles.css";
import Root from "./Root.svelte";
import { initializeLyrics } from "./lyricState.svelte";
import { initializeSleepTimer } from "./sleepTimer.svelte";
import { initializeCrossfade } from "./crossfade.svelte";
import { initializeLastSession } from "./lastSession";
import { initializeKeyboardShortcuts } from "./shortcuts";
import { initializeOfflineStore } from "./offlineStore.svelte";
import { initializeAbLoop } from "./abLoop.svelte";
import { initializeDiscoveryEvents } from "./genreDiscovery.svelte";

initializeLyrics();
initializeSleepTimer();
initializeCrossfade();
initializeLastSession();
initializeKeyboardShortcuts();
initializeOfflineStore();
initializeAbLoop();
initializeDiscoveryEvents();

mount(Root, { target: document.getElementById("root")! });
