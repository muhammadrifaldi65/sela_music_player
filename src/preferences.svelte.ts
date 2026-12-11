import { invoke } from "@tauri-apps/api/core";
import { t, errorText } from "./i18n.svelte";

export type Genre = { id: string; label: string; query: string };

export const preferencesStore = $state<{
  genres: Genre[];
  selected: string[] | null | undefined;
  error: string;
  editing: boolean;
}>({
  genres: [],
  selected: undefined,
  error: "",
  editing: false,
});

export async function loadPreferences() {
  preferencesStore.error = "";
  try {
    const [genres, selected] = await Promise.all([
      invoke<Genre[]>("music_genres"),
      invoke<string[] | null>("music_preferences"),
    ]);
    preferencesStore.genres = genres;
    preferencesStore.selected = selected;
  } catch (error) {
    preferencesStore.error =
      t("Selera musik tidak dapat dibaca.") + " " + errorText(error);
  }
}

export function openPreferencesEditor() {
  preferencesStore.editing = true;
}

export function closePreferencesEditor() {
  preferencesStore.editing = false;
}

export function setSelectedGenres(next: string[]) {
  preferencesStore.selected = next;
}
