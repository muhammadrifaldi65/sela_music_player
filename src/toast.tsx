import { useSyncExternalStore } from "react";

export type ToastItem = {
  id: number;
  message: string;
  tone?: "info" | "error";
};

let items: ToastItem[] = [];
let seq = 0;
const listeners = new Set<() => void>();

function emit() {
  for (const fn of listeners) fn();
}

export function showToast(message: string, tone: "info" | "error" = "info", durationMs = 2600) {
  const clean = message.trim();
  if (!clean) return;
  const id = ++seq;
  items = [...items.slice(-1), { id, message: clean, tone }];
  emit();
  setTimeout(() => {
    items = items.filter((t) => t.id !== id);
    emit();
  }, durationMs);
}

export function useToasts(): ToastItem[] {
  return useSyncExternalStore(
    (cb) => {
      listeners.add(cb);
      return () => listeners.delete(cb);
    },
    () => items,
  );
}

export function ToastHost() {
  const toasts = useToasts();
  if (!toasts.length) return null;
  return (
    <div className="sela-toast-stack" role="status" aria-live="polite">
      {toasts.map((item) => (
        <div
          key={item.id}
          className={
            item.tone === "error"
              ? "sela-toast sela-toast-error"
              : "sela-toast"
          }
        >
          {item.message}
        </div>
      ))}
    </div>
  );
}
