// From Uiverse.io by Shoh2008 - https://uiverse.io/Shoh2008/ugly-elephant-80
// MIT License, Copyright (c) Shoh2008 (c0der)

/** Shown for exactly as long as something is loading. Pages remove it once their data arrives or fails. */
export function Loading({ label }: { label: string }) {
  return (
    <div className="loading" role="status">
      <span aria-hidden="true" className="matrix-loader" />
      <span>{label}</span>
    </div>
  );
}
