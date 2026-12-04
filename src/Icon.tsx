export function Icon({
  name,
}: {
  name: "play" | "pause" | "next" | "previous" | "volume" | "queue";
}) {
  if (name === "play") {
    return (
      <svg width="20" height="20" viewBox="0 0 24 24" aria-hidden="true">
        <path
          d="M7.5 5.25c0-1.08 1.18-1.74 2.1-1.18l10.2 6.15a1.38 1.38 0 0 1 0 2.36L9.6 18.73c-.92.56-2.1-.1-2.1-1.18V5.25Z"
          fill="currentColor"
        />
      </svg>
    );
  }
  if (name === "pause") {
    return (
      <svg width="20" height="20" viewBox="0 0 24 24" aria-hidden="true">
        <rect x="6" y="4.5" width="4.2" height="15" rx="1.6" fill="currentColor" />
        <rect x="13.8" y="4.5" width="4.2" height="15" rx="1.6" fill="currentColor" />
      </svg>
    );
  }
  if (name === "previous") {
    return (
      <svg width="19" height="19" viewBox="0 0 24 24" aria-hidden="true">
        <path
          d="M11.6 7.45c0-.9-.98-1.45-1.76-.98l-6.9 4.2a1.15 1.15 0 0 0 0 1.96l6.9 4.2c.78.47 1.76-.08 1.76-.98v-8.4Zm9.6 0c0-.9-.98-1.45-1.76-.98l-6.9 4.2a1.15 1.15 0 0 0 0 1.96l6.9 4.2c.78.47 1.76-.08 1.76-.98v-8.4Z"
          fill="currentColor"
        />
      </svg>
    );
  }
  if (name === "next") {
    return (
      <svg width="19" height="19" viewBox="0 0 24 24" aria-hidden="true">
        <path
          d="M2.8 7.45c0-.9.98-1.45 1.76-.98l6.9 4.2a1.15 1.15 0 0 1 0 1.96l-6.9 4.2c-.78.47-1.76-.08-1.76-.98v-8.4Zm9.6 0c0-.9.98-1.45 1.76-.98l6.9 4.2a1.15 1.15 0 0 1 0 1.96l-6.9 4.2c-.78.47-1.76-.08-1.76-.98v-8.4Z"
          fill="currentColor"
        />
      </svg>
    );
  }
  if (name === "volume") {
    return (
      <svg width="17" height="17" viewBox="0 0 24 24" aria-hidden="true">
        <path
          d="M4.5 9.2h3.4l4.6-3.8c.6-.5 1.5-.07 1.5.72v11.76c0 .79-.9 1.22-1.5.72l-4.6-3.8H4.5A1.5 1.5 0 0 1 3 13.3v-2.6a1.5 1.5 0 0 1 1.5-1.5Z"
          fill="currentColor"
        />
        <path
          d="M16.8 9.1a4.2 4.2 0 0 1 0 5.8M19.3 6.7a7.6 7.6 0 0 1 0 10.6"
          fill="none"
          stroke="currentColor"
          strokeWidth="1.9"
          strokeLinecap="round"
        />
      </svg>
    );
  }
  return (
    <svg width="18" height="18" viewBox="0 0 24 24" aria-hidden="true">
      <circle cx="4.5" cy="6.5" r="1.4" fill="currentColor" />
      <circle cx="4.5" cy="12" r="1.4" fill="currentColor" />
      <circle cx="4.5" cy="17.5" r="1.4" fill="currentColor" />
      <path
        d="M8.5 6.5h11.5M8.5 12h11.5M8.5 17.5h11.5"
        fill="none"
        stroke="currentColor"
        strokeWidth="2"
        strokeLinecap="round"
      />
    </svg>
  );
}
