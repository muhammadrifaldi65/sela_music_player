<script lang="ts">
  import { confirmState, closeConfirm } from "./confirmStore.svelte";
  import { t } from "./i18n.svelte";

  let dialogEl = $state<HTMLDialogElement | null>(null);
  let cancelBtn = $state<HTMLButtonElement | null>(null);

  $effect(() => {
    const el = dialogEl;
    if (!el) return;
    if (confirmState.open) {
      if (!el.open) {
        try {
          el.showModal();
        } catch {
          el.setAttribute("open", "");
        }
      }
      requestAnimationFrame(() => cancelBtn?.focus());
    } else if (el.open) {
      el.close();
    }
  });
</script>

<dialog
  bind:this={dialogEl}
  class="sela-confirm-dialog"
  class:is-danger={confirmState.danger}
  aria-modal="true"
  aria-labelledby="sela-confirm-title"
  aria-describedby="sela-confirm-desc"
  oncancel={(e) => {
    e.preventDefault();
    closeConfirm(false);
  }}
  onclick={(e) => {
    if (e.target === dialogEl) {
      closeConfirm(false);
    }
  }}
>
  {#if confirmState.open}
    <div class="sela-confirm-card">
      <div class="sela-confirm-head">
        <span class="sela-confirm-icon" class:danger={confirmState.danger} aria-hidden="true">
          {#if confirmState.danger}
            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
              <path d="M3 6h18" />
              <path d="M8 6V4a2 2 0 0 1 2-2h4a2 2 0 0 1 2 2v2" />
              <path d="M19 6l-1 14a2 2 0 0 1-2 2H8a2 2 0 0 1-2-2L5 6" />
              <path d="M10 11v6M14 11v6" />
            </svg>
          {:else}
            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
              <circle cx="12" cy="12" r="9" />
              <path d="M12 8v4" />
              <circle cx="12" cy="16" r="0.6" fill="currentColor" />
            </svg>
          {/if}
        </span>
        <div class="sela-confirm-copy">
          <h3 id="sela-confirm-title">{confirmState.title}</h3>
          <p id="sela-confirm-desc">{confirmState.message}</p>
        </div>
      </div>

      <div class="sela-confirm-actions">
        <button
          bind:this={cancelBtn}
          type="button"
          class="sela-confirm-cancel"
          onclick={() => closeConfirm(false)}
        >
          {confirmState.cancelLabel || t("Batal")}
        </button>
        <button
          type="button"
          class="sela-confirm-ok"
          class:danger={confirmState.danger}
          onclick={() => closeConfirm(true)}
        >
          {confirmState.confirmLabel || (confirmState.danger ? t("Hapus") : t("Lanjutkan"))}
        </button>
      </div>
    </div>
  {/if}
</dialog>

<style>
  dialog.sela-confirm-dialog {
    margin: auto;
    padding: 0;
    border: none;
    background: transparent;
    color: var(--text);
    max-width: min(410px, calc(100vw - 32px));
    width: 100%;
    overflow: visible;
  }

  dialog.sela-confirm-dialog::backdrop {
    background: rgba(5, 6, 10, 0.62);
    backdrop-filter: blur(8px);
    -webkit-backdrop-filter: blur(8px);
    animation: sela-confirm-backdrop 160ms ease-out;
  }

  :global(:root[data-lite-glass="true"]) dialog.sela-confirm-dialog::backdrop {
    backdrop-filter: none;
    -webkit-backdrop-filter: none;
    background: rgba(5, 6, 10, 0.72);
  }

  .sela-confirm-card {
    position: relative;
    padding: 22px 22px 18px;
    border-radius: 22px;
    background:
      radial-gradient(
        130% 90% at 15% 0%,
        color-mix(in srgb, var(--accent) 14%, transparent),
        transparent 58%
      ),
      color-mix(in srgb, var(--surface-solid, #18171c) 90%, rgba(16, 16, 22, 0.94));
    border: 1px solid rgba(255, 255, 255, 0.13);
    box-shadow:
      0 26px 64px rgba(0, 0, 0, 0.58),
      inset 0 1px 0 rgba(255, 255, 255, 0.09);
    backdrop-filter: blur(22px) saturate(140%);
    -webkit-backdrop-filter: blur(22px) saturate(140%);
    animation: sela-confirm-in 200ms cubic-bezier(0.22, 1, 0.36, 1);
  }

  dialog.sela-confirm-dialog.is-danger .sela-confirm-card {
    background:
      radial-gradient(
        130% 90% at 15% 0%,
        rgba(244, 63, 94, 0.16),
        transparent 58%
      ),
      color-mix(in srgb, var(--surface-solid, #18171c) 90%, rgba(16, 16, 22, 0.94));
    border-color: rgba(248, 113, 113, 0.22);
  }

  :global(:root[data-lite-glass="true"]) .sela-confirm-card {
    backdrop-filter: none;
    -webkit-backdrop-filter: none;
    background: var(--surface-solid, #18171c);
  }

  :global(:root[data-animations="false"]) .sela-confirm-card,
  :global(:root[data-animations="false"]) dialog.sela-confirm-dialog::backdrop {
    animation: none;
  }

  .sela-confirm-head {
    display: flex;
    align-items: flex-start;
    gap: 14px;
  }

  .sela-confirm-icon {
    flex: 0 0 42px;
    width: 42px;
    height: 42px;
    border-radius: 14px;
    display: grid;
    place-items: center;
    background: color-mix(in srgb, var(--accent) 16%, rgba(255, 255, 255, 0.05));
    border: 1px solid color-mix(in srgb, var(--accent) 34%, transparent);
    color: var(--accent);
  }

  .sela-confirm-icon.danger {
    background: rgba(244, 63, 94, 0.14);
    border-color: rgba(248, 113, 113, 0.32);
    color: #fb7185;
  }

  .sela-confirm-icon svg {
    width: 20px;
    height: 20px;
  }

  .sela-confirm-copy {
    flex: 1;
    min-width: 0;
  }

  .sela-confirm-copy h3 {
    margin: 2px 0 6px;
    font-family: var(--font-headline, inherit);
    font-size: 16px;
    font-weight: 700;
    letter-spacing: -0.015em;
    color: var(--text);
    line-height: 1.3;
  }

  .sela-confirm-copy p {
    margin: 0;
    font-size: 13.5px;
    line-height: 1.5;
    color: var(--text-muted);
    word-break: break-word;
  }

  .sela-confirm-actions {
    margin-top: 20px;
    display: flex;
    justify-content: flex-end;
    gap: 10px;
  }

  .sela-confirm-cancel,
  .sela-confirm-ok {
    min-height: 38px;
    padding: 0 18px;
    border-radius: 9999px;
    font-size: 13px;
    font-weight: 600;
    letter-spacing: 0.01em;
    cursor: pointer;
    transition:
      transform 140ms cubic-bezier(0.22, 1, 0.36, 1),
      background 160ms ease,
      border-color 160ms ease,
      box-shadow 160ms ease,
      filter 160ms ease;
    -webkit-tap-highlight-color: transparent;
    touch-action: manipulation;
  }

  .sela-confirm-cancel {
    background: rgba(255, 255, 255, 0.07);
    border: 1px solid rgba(255, 255, 255, 0.12);
    color: var(--text);
  }

  .sela-confirm-cancel:hover {
    background: rgba(255, 255, 255, 0.12);
    border-color: rgba(255, 255, 255, 0.22);
  }

  .sela-confirm-ok {
    border: 1px solid color-mix(in srgb, var(--accent) 45%, rgba(255, 255, 255, 0.22));
    background: linear-gradient(
      180deg,
      color-mix(in srgb, var(--accent) 92%, #ffffff 12%),
      var(--accent)
    );
    color: var(--on-accent, #111114);
    box-shadow:
      0 6px 18px color-mix(in srgb, var(--accent) 32%, transparent),
      inset 0 1px 0 rgba(255, 255, 255, 0.28);
  }

  .sela-confirm-ok:hover {
    filter: brightness(1.07);
    transform: translateY(-1px);
  }

  .sela-confirm-ok.danger {
    border-color: rgba(254, 202, 202, 0.28);
    background: linear-gradient(180deg, #f43f5e, #e11d48);
    color: #fff;
    box-shadow:
      0 8px 22px rgba(225, 29, 72, 0.34),
      inset 0 1px 0 rgba(255, 255, 255, 0.24);
  }

  .sela-confirm-cancel:active,
  .sela-confirm-ok:active {
    transform: scale(0.96);
  }

  @keyframes sela-confirm-in {
    from {
      opacity: 0;
      transform: translateY(8px) scale(0.96);
    }
    to {
      opacity: 1;
      transform: translateY(0) scale(1);
    }
  }

  @keyframes sela-confirm-backdrop {
    from {
      opacity: 0;
    }
    to {
      opacity: 1;
    }
  }

  @media (max-width: 580px) {
    .sela-confirm-card {
      padding: 20px 18px 16px;
      border-radius: 20px;
    }

    .sela-confirm-actions {
      display: grid;
      grid-template-columns: 1fr 1fr;
    }

    .sela-confirm-cancel,
    .sela-confirm-ok {
      min-height: 42px;
      width: 100%;
    }
  }
</style>
