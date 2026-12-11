/**
 * Svelte 5 action: click-hold-and-drag horizontal scrolling with smooth inertia.
 * - Normal clicks (< 6px movement) pass straight through to song cards/buttons.
 * - Dragging (>= 6px) glides 1:1 with the cursor, disables ghost-image drag,
 *   and suppresses accidental clicks on release.
 */
export function dragScroll(node: HTMLElement) {
  let down = false;
  let dragging = false;
  let suppressClick = false;
  let startX = 0;
  let startScrollLeft = 0;
  let lastX = 0;
  let lastTime = 0;
  let velocity = 0;
  let rafId = 0;

  function stopMomentum() {
    if (rafId) {
      cancelAnimationFrame(rafId);
      rafId = 0;
    }
  }

  function startMomentum() {
    stopMomentum();
    if (Math.abs(velocity) < 0.25) {
      velocity = 0;
      return;
    }
    let lastTick = performance.now();
    const step = (now: number) => {
      const dt = Math.min(32, Math.max(4, now - lastTick));
      lastTick = now;
      node.scrollLeft -= velocity * dt;
      velocity *= Math.pow(0.92, dt / 16);
      if (Math.abs(velocity) < 0.08) {
        velocity = 0;
        rafId = 0;
        return;
      }
      rafId = requestAnimationFrame(step);
    };
    rafId = requestAnimationFrame(step);
  }

  function onMouseDown(e: MouseEvent) {
    // Left mouse button only; ignore interactive popups/inputs
    if (e.button !== 0) return;
    if (node.scrollWidth <= node.clientWidth + 2) return;
    const target = e.target as HTMLElement | null;
    if (target?.closest("input, select, textarea, details[open] .track-menu-actions")) {
      return;
    }
    stopMomentum();
    down = true;
    dragging = false;
    suppressClick = false;
    startX = e.clientX;
    lastX = e.clientX;
    lastTime = performance.now();
    startScrollLeft = node.scrollLeft;
    velocity = 0;
  }

  function onMouseMove(e: MouseEvent) {
    if (!down) return;
    const dx = e.clientX - startX;
    if (!dragging && Math.abs(dx) >= 6) {
      dragging = true;
      suppressClick = true;
      node.classList.add("is-dragging");
    }
    if (!dragging) return;
    e.preventDefault();
    const now = performance.now();
    const dt = Math.max(1, now - lastTime);
    const stepDx = e.clientX - lastX;
    velocity = velocity * 0.5 + (stepDx / dt) * 0.5;
    lastX = e.clientX;
    lastTime = now;
    node.scrollLeft = startScrollLeft - dx;
  }

  function endDrag() {
    if (!down) return;
    down = false;
    if (dragging) {
      dragging = false;
      node.classList.remove("is-dragging");
      startMomentum();
      // Reset click suppression on next tick in case mouseup occurred outside node
      setTimeout(() => {
        suppressClick = false;
      }, 60);
    }
  }

  function onClickCapture(e: MouseEvent) {
    if (!suppressClick) return;
    e.preventDefault();
    e.stopPropagation();
    suppressClick = false;
  }

  function onDragStart(e: DragEvent) {
    // Prevent native ghost-image dragging inside carousels
    e.preventDefault();
  }

  function onWheel(e: WheelEvent) {
    if (node.scrollWidth <= node.clientWidth + 2) return;
    // Only translate vertical wheel into horizontal scroll on horizontal-only strips
    if (node.scrollHeight > node.clientHeight + 4) return;
    if (Math.abs(e.deltaY) > Math.abs(e.deltaX)) {
      const next = node.scrollLeft + e.deltaY;
      const canMove =
        (e.deltaY > 0 && node.scrollLeft < node.scrollWidth - node.clientWidth - 1) ||
        (e.deltaY < 0 && node.scrollLeft > 1);
      if (canMove) {
        e.preventDefault();
        stopMomentum();
        node.scrollLeft = next;
      }
    }
  }

  node.addEventListener("mousedown", onMouseDown);
  window.addEventListener("mousemove", onMouseMove, { passive: false });
  window.addEventListener("mouseup", endDrag);
  window.addEventListener("blur", endDrag);
  node.addEventListener("click", onClickCapture, true);
  node.addEventListener("dragstart", onDragStart);
  node.addEventListener("wheel", onWheel, { passive: false });

  return {
    destroy() {
      stopMomentum();
      node.classList.remove("is-dragging");
      node.removeEventListener("mousedown", onMouseDown);
      window.removeEventListener("mousemove", onMouseMove);
      window.removeEventListener("mouseup", endDrag);
      window.removeEventListener("blur", endDrag);
      node.removeEventListener("click", onClickCapture, true);
      node.removeEventListener("dragstart", onDragStart);
      node.removeEventListener("wheel", onWheel);
    },
  };
}
