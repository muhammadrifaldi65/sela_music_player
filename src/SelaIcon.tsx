export function SelaIcon({
  size = 28,
  className,
}: {
  size?: number;
  className?: string;
}) {
  return (
    <svg
      xmlns="http://www.w3.org/2000/svg"
      width={size}
      height={size}
      viewBox="0 0 256 256"
      className={className}
      aria-hidden="true"
    >
      <rect width="256" height="256" rx="56" fill="#17243c" />
      <path
        d="M174 65c-58-25-112 18-71 49l44 25c35 28-12 61-64 37"
        fill="none"
        stroke="#a6c9ef"
        strokeWidth="24"
        strokeLinecap="round"
      />
    </svg>
  );
}
