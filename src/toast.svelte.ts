export type ToastItem = {
  id: number;
  message: string;
  tone?: "info" | "error";
};

let seq = 0;

export const toastStore = $state<{ items: ToastItem[] }>({
  items: [],
});

export function showToast(
  message: string,
  tone: "info" | "error" = "info",
  durationMs = 2600,
) {
  const clean = message.trim();
  if (!clean) return;
  const id = ++seq;
  toastStore.items = [...toastStore.items.slice(-1), { id, message: clean, tone }];
  setTimeout(() => {
    toastStore.items = toastStore.items.filter((t) => t.id !== id);
  }, durationMs);
}
