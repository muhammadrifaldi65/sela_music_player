/**
 * Positions `<details class="track-menu">` dropdowns with `position: fixed`
 * clamped inside the viewport so horizontal shelves (`overflow-x: auto`) never clip them.
 */
export function floatingMenu(details: HTMLDetailsElement) {
  let closeOnScroll: (() => void) | null = null;

  const clearFixed = () => {
    const panel = details.querySelector<HTMLElement>(".track-menu-actions");
    if (panel) {
      panel.style.position = "";
      panel.style.top = "";
      panel.style.bottom = "";
      panel.style.left = "";
      panel.style.right = "";
      panel.style.maxHeight = "";
      panel.style.zIndex = "";
    }
    if (closeOnScroll) {
      window.removeEventListener("scroll", closeOnScroll, true);
      window.removeEventListener("resize", closeOnScroll);
      closeOnScroll = null;
    }
  };

  const positionPanel = () => {
    const summary = details.querySelector<HTMLElement>("summary");
    const panel = details.querySelector<HTMLElement>(".track-menu-actions");
    if (!summary || !panel) return;

    const trigger = summary.getBoundingClientRect();
    const vw = window.innerWidth;
    const vh = window.innerHeight;
    const margin = 10;
    const topSafe =
      document.documentElement.dataset.platform === "android" ? 12 : 64;
    const bottomSafe =
      document.documentElement.dataset.platform === "android" ? 84 : 12;

    panel.style.position = "fixed";
    panel.style.zIndex = "95";
    panel.style.bottom = "auto";
    panel.style.right = "auto";
    panel.style.maxHeight = `${Math.max(180, vh - topSafe - bottomSafe)}px`;

    // Measure actual rendered size
    const menuRect = panel.getBoundingClientRect();
    const menuW = menuRect.width || 200;
    const menuH = menuRect.height || 260;

    // Horizontal: align right edge with button, clamped inside viewport
    let left = trigger.right - menuW;
    if (left < margin) left = Math.min(trigger.left, vw - menuW - margin);
    left = Math.max(margin, Math.min(left, vw - menuW - margin));

    // Vertical: open downward if enough room, otherwise open upward, always clamped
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
      clearFixed();
      return;
    }
    // Close any other open track menus cleanly
    document
      .querySelectorAll<HTMLDetailsElement>("details.track-menu[open]")
      .forEach((other) => {
        if (other !== details) other.open = false;
      });
    requestAnimationFrame(() => {
      if (!details.open) return;
      positionPanel();
    });
    closeOnScroll = () => {
      if (details.open) details.open = false;
    };
    window.addEventListener("scroll", closeOnScroll, true);
    window.addEventListener("resize", closeOnScroll);
  };

  details.addEventListener("toggle", onToggle);

  return {
    destroy() {
      details.removeEventListener("toggle", onToggle);
      clearFixed();
    },
  };
}
