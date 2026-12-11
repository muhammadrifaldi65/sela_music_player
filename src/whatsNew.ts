export const WHATS_NEW_VERSION = "0.4.0";
const SEEN_KEY = "sela.whatsNew.seen";

export function shouldShowWhatsNew(): boolean {
  try {
    return localStorage.getItem(SEEN_KEY) !== WHATS_NEW_VERSION;
  } catch {
    return false;
  }
}

export function markWhatsNewSeen() {
  try {
    localStorage.setItem(SEEN_KEY, WHATS_NEW_VERSION);
  } catch {
    // ignore
  }
}
