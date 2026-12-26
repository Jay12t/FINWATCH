import { useSyncExternalStore } from "react";

const storageKey = "finwatch.hiddenBalances";
const listeners = new Set<() => void>();

function read(): string {
  try {
    return window.localStorage.getItem(storageKey) ?? "";
  } catch {
    return "";
  }
}

function subscribe(listener: () => void): () => void {
  listeners.add(listener);
  window.addEventListener("storage", listener);
  return () => {
    listeners.delete(listener);
    window.removeEventListener("storage", listener);
  };
}

/** Remembers on this device which accounts show a covered balance, on every card for that account. */
export function useHiddenBalance(accountId: string): [boolean, () => void] {
  const hiddenIds = useSyncExternalStore(subscribe, read).split(",").filter(Boolean);
  const hidden = hiddenIds.includes(accountId);

  function toggle() {
    const next = hidden ? hiddenIds.filter((id) => id !== accountId) : [...hiddenIds, accountId];
    try {
      window.localStorage.setItem(storageKey, next.join(","));
    } catch {
      return;
    }
    listeners.forEach((listener) => listener());
  }

  return [hidden, toggle];
}
