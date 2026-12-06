import { useSyncExternalStore } from "react";
import { invoke } from "@tauri-apps/api/core";

let offlineSet: ReadonlySet<string> = new Set();
const listeners = new Set<() => void>();
let initialized = false;

function emit() {
  for (const fn of listeners) fn();
}

export async function refreshOfflineIds() {
  try {
    const data = await invoke<{ items: { id: string }[] }>("offline_tracks");
    offlineSet = new Set(data.items.map((item) => item.id));
    emit();
  } catch {
    // ignore if offline store isn't ready yet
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

export function useOfflineIds(): ReadonlySet<string> {
  if (!initialized) initializeOfflineStore();
  return useSyncExternalStore(
    (cb) => {
      listeners.add(cb);
      return () => listeners.delete(cb);
    },
    () => offlineSet,
  );
}
