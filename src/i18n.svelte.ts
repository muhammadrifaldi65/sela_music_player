import { resolveLocale, translate, type Locale } from "./translations";

export const i18n = $state<{ locale: Locale }>({
  locale: resolveLocale("system", navigator.language),
});

export function t(key: string, values?: Record<string, string | number>): string {
  return translate(i18n.locale, key, values);
}

export function setLanguage(language: string) {
  const next = resolveLocale(language, navigator.language);
  i18n.locale = next;
  document.documentElement.lang = next;
  window.dispatchEvent(new Event("language-changed"));
}

export function errorText(error: unknown): string {
  const detail = error instanceof Error ? error.message : String(error);
  const code = detail.match(
    /^(SETTINGS_[A-Z_]+|(?:lastfm|data)\.[a-z_.0-9]+)/,
  )?.[0];
  if (code?.startsWith("lastfm.api.") && t(code) === code) {
    return t("Permintaan Last.fm ditolak (kode {code}).", {
      code: code.slice(11),
    });
  }
  const player = detail.match(/^Pemutar menolak perintah \(([^)]+)\)$/);
  if (player) {
    return t("Pemutar menolak perintah ({code})", { code: player[1] });
  }
  if (detail.startsWith("Preferensi tidak dapat dibaca:")) {
    return t("Preferensi tidak dapat dibaca") + detail.slice(26);
  }
  if (code) {
    return (
      t(code) +
      (detail.length > code.length ? " " + detail.slice(code.length) : "")
    );
  }
  return `${t("Gagal menjalankan tindakan.")} ${t(detail)}`;
}
