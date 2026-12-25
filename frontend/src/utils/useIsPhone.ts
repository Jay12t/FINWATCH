import { useSyncExternalStore } from "react";

// Matches the phone breakpoint in styles.css.
const query = () => window.matchMedia?.("(max-width: 720px)");

function subscribe(onChange: () => void) {
  const media = query();
  media?.addEventListener?.("change", onChange);
  return () => media?.removeEventListener?.("change", onChange);
}

/** For the few places where a phone gets different content, not only a different arrangement. */
export function useIsPhone(): boolean {
  return useSyncExternalStore(subscribe, () => query()?.matches ?? false);
}
