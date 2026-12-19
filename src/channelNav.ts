export type ChannelTarget = {
  name: string;
  videoId?: string | null;
  channelId?: string | null;
};

export function openChannel(
  name: string | null | undefined,
  videoId?: string | null,
  channelId?: string | null,
) {
  const clean = name?.trim();
  if (
    !clean ||
    clean === "Audio Lokal" ||
    clean === "Sela · By PGM Community"
  ) {
    return;
  }
  window.dispatchEvent(
    new CustomEvent<ChannelTarget>("open-channel", {
      detail: {
        name: clean,
        videoId: videoId ?? null,
        channelId: channelId ?? null,
      },
    }),
  );
}
