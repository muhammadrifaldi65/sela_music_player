export interface ConfirmOptions {
  title: string;
  message: string;
  confirmLabel?: string;
  cancelLabel?: string;
  danger?: boolean;
}

class ConfirmDialogStore {
  open = $state(false);
  title = $state("");
  message = $state("");
  confirmLabel = $state("");
  cancelLabel = $state("");
  danger = $state(false);

  private resolver: ((value: boolean) => void) | null = null;

  ask(options: ConfirmOptions): Promise<boolean> {
    if (this.resolver) {
      this.resolver(false);
      this.resolver = null;
    }
    this.title = options.title;
    this.message = options.message;
    this.confirmLabel = options.confirmLabel ?? "";
    this.cancelLabel = options.cancelLabel ?? "";
    this.danger = Boolean(options.danger);
    this.open = true;

    return new Promise<boolean>((resolve) => {
      this.resolver = resolve;
    });
  }

  close(result: boolean) {
    const resolve = this.resolver;
    this.resolver = null;
    this.open = false;
    resolve?.(result);
  }
}

export const confirmState = new ConfirmDialogStore();

export function askConfirm(options: ConfirmOptions): Promise<boolean> {
  return confirmState.ask(options);
}

export function closeConfirm(result: boolean) {
  confirmState.close(result);
}
