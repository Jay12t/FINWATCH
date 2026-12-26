import { afterEach } from "vitest";

/**
 * A closed form steps back in the browser's history a moment later. Waiting for that here keeps it from
 * landing in the next test and closing its form. Hooks run last to first, so the page is already gone.
 */
afterEach(async () => {
  if (typeof window === "undefined") return;
  const giveUp = Date.now() + 1000;
  while (window.history.state?.finwatchForm && Date.now() < giveUp) {
    await new Promise((resolve) => setTimeout(resolve, 5));
  }
  // Left over when a test stopped the clock.
  if (window.history.state?.finwatchForm) window.history.replaceState(null, "");
});
