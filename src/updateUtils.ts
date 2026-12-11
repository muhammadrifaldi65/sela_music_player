export type UpdateCheckResult = {
  currentVersion: string;
  latestVersion: string;
  updateAvailable: boolean;
  releaseName: string;
  releaseUrl: string;
  downloadUrl?: string | null;
  assetName?: string | null;
  assetSizeBytes?: number | null;
  notes?: string | null;
  publishedAt?: string | null;
};

const SKIPPED_KEY = "sela.update.skippedVersion";

export function isUpdateVersionSkipped(version: string): boolean {
  try {
    return localStorage.getItem(SKIPPED_KEY) === version;
  } catch {
    return false;
  }
}

export function skipUpdateVersion(version: string) {
  try {
    localStorage.setItem(SKIPPED_KEY, version);
  } catch {
    // ignore
  }
}
