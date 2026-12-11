import { invoke } from "@tauri-apps/api/core";

export const offlineStore = $state<{ ids: ReadonlySet<string> }>({
  ids: new Set(),
});

let initialized = false;

export async function refreshOfflineIds() {
  try {
    const data = await invoke<{ items: { id: string }[] }>("offline_tracks");
    offlineStore.ids = new Set(data.items.map((item) => item.id));
  } catch {
    // ignore
  }
}

export function initializeOfflineStore() {
  if (initialized) return;
  initialized = true;
  void refreshOfflineIds();
  window.addEventListener("offline-changed", () => {
    void refreshOfflineIds();
  });
}
