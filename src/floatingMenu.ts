/**
 * Portals `<details class="track-menu">` dropdowns directly to `document.body`
 * while open and clamps them inside the viewport so horizontal shelves
 * (`overflow-x: auto`) or transformed cards can NEVER clip or offset them.
 */
export function floatingMenu(details: HTMLDetailsElement) {
  let closeOnScroll: (() => void) | null = null;
  let closeOnOutside: ((event: PointerEvent) => void) | null = null;
  let closeOnKey: ((event: KeyboardEvent) => void) | null = null;
  let onPanelClick: ((event: MouseEvent) => void) | null = null;
  let portaledPanel: HTMLElement | null = null;
  let placeholder: Comment | null = null;

  const restorePanel = () => {
    const panel =
      portaledPanel ?? details.querySelector<HTMLElement>(".track-menu-actions");
    if (panel) {
      if (onPanelClick) {
        panel.removeEventListener("click", onPanelClick);
        onPanelClick = null;
      }
      panel.style.position = "";
      panel.style.top = "";
      panel.style.bottom = "";
      panel.style.left = "";
      panel.style.right = "";
      panel.style.maxHeight = "";
      panel.style.overflowY = "";
      panel.style.zIndex = "";
      delete panel.dataset.portaled;
      if (portaledPanel && placeholder && placeholder.parentNode) {
        placeholder.parentNode.replaceChild(portaledPanel, placeholder);
      } else if (portaledPanel && portaledPanel.parentNode === document.body) {
        details.appendChild(portaledPanel);
      }
    }
    portaledPanel = null;
    placeholder = null;

    if (closeOnScroll) {
      window.removeEventListener("scroll", closeOnScroll, true);
      window.removeEventListener("resize", closeOnScroll);
      closeOnScroll = null;
    }
    if (closeOnOutside) {
      document.removeEventListener("pointerdown", closeOnOutside, true);
      closeOnOutside = null;
    }
    if (closeOnKey) {
      document.removeEventListener("keydown", closeOnKey);
      closeOnKey = null;
    }
  };

  const positionPanel = () => {
    const summary = details.querySelector<HTMLElement>("summary");
    const panel =
      portaledPanel ?? details.querySelector<HTMLElement>(".track-menu-actions");
    if (!summary || !panel) return;

    if (!portaledPanel && panel.parentNode) {
      placeholder = document.createComment("sela-menu-slot");
      panel.parentNode.replaceChild(placeholder, panel);
      document.body.appendChild(panel);
      portaledPanel = panel;
      panel.dataset.portaled = "true";
      onPanelClick = (ev: MouseEvent) => {
        const target = ev.target as HTMLElement | null;
        if (target?.closest("button")) {
          queueMicrotask(() => {
            if (details.open) details.open = false;
          });
        }
      };
      panel.addEventListener("click", onPanelClick);
    }

    const trigger = summary.getBoundingClientRect();
    const vw = window.innerWidth;
    const vh = window.innerHeight;
    const margin = 10;
    const topSafe =
      document.documentElement.dataset.platform === "android" ? 12 : 66;
    const bottomSafe =
      document.documentElement.dataset.platform === "android" ? 84 : 12;

    panel.style.position = "fixed";
    panel.style.zIndex = "220";
    panel.style.bottom = "auto";
    panel.style.right = "auto";
    panel.style.left = "0px";
    panel.style.top = "0px";
    panel.style.maxHeight = `${Math.max(180, vh - topSafe - bottomSafe)}px`;
    panel.style.overflowY = "auto";

    const menuW = panel.offsetWidth || 200;
    const menuH = Math.min(
      panel.scrollHeight || panel.offsetHeight || 220,
      vh - topSafe - bottomSafe,
    );

    // Horizontal: align right edge with trigger button, clamped inside viewport
    let left = trigger.right - menuW;
    if (left < margin) left = Math.min(trigger.left, vw - menuW - margin);
    left = Math.max(margin, Math.min(left, vw - menuW - margin));

    // Vertical: open downward if room, otherwise upward, always clamped inside safe area
    const spaceBelow = vh - bottomSafe - trigger.bottom - 6;
    const spaceAbove = trigger.top - topSafe - 6;
    let top: number;
    if (spaceBelow >= menuH || spaceBelow >= spaceAbove) {
      top = Math.min(trigger.bottom + 6, vh - bottomSafe - menuH);
    } else {
      top = Math.max(topSafe, trigger.top - menuH - 6);
    }
    top = Math.max(topSafe, top);

    panel.style.left = `${Math.round(left)}px`;
    panel.style.top = `${Math.round(top)}px`;
  };

  const onToggle = () => {
    if (!details.open) {
      restorePanel();
      return;
    }
    document
      .querySelectorAll<HTMLDetailsElement>("details.track-menu[open]")
      .forEach((other) => {
        if (other !== details) other.open = false;
      });
    positionPanel();
    requestAnimationFrame(() => {
      if (!details.open) return;
      positionPanel();
    });
    closeOnScroll = () => {
      if (details.open) details.open = false;
    };
    closeOnOutside = (event: PointerEvent) => {
      const target = event.target as Node | null;
      if (
        details.open &&
        target &&
        !details.contains(target) &&
        !(portaledPanel && portaledPanel.contains(target))
      ) {
        details.open = false;
      }
    };
    closeOnKey = (event: KeyboardEvent) => {
      if (event.key === "Escape" && details.open) {
        details.open = false;
      }
    };
    window.addEventListener("scroll", closeOnScroll, true);
    window.addEventListener("resize", closeOnScroll);
    document.addEventListener("pointerdown", closeOnOutside, true);
    document.addEventListener("keydown", closeOnKey);
  };

  details.addEventListener("toggle", onToggle);

  return {
    destroy() {
      details.removeEventListener("toggle", onToggle);
      restorePanel();
    },
  };
}
