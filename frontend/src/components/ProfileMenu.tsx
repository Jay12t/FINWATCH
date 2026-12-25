import { useEffect, useRef, useState } from "react";
import type { CurrentUser } from "../api/authApi";
import { Button } from "./Button";
import { Icon } from "./Icon";

interface ProfileMenuProps {
  user: CurrentUser;
  signOutPending: boolean;
  signOutError: string;
  onNavigateSettings: () => void;
  onSignOut: () => void;
}

export function ProfileMenu({
  user,
  signOutPending,
  signOutError,
  onNavigateSettings,
  onSignOut,
}: ProfileMenuProps) {
  const [open, setOpen] = useState(false);
  const controlRef = useRef<HTMLDivElement>(null);

  useEffect(() => {
    function closeOnEscape(event: KeyboardEvent) {
      if (event.key === "Escape") setOpen(false);
    }
    function closeOnOutsideClick(event: PointerEvent) {
      if (event.target instanceof Node && !controlRef.current?.contains(event.target)) {
        setOpen(false);
      }
    }
    window.addEventListener("keydown", closeOnEscape);
    window.addEventListener("pointerdown", closeOnOutsideClick);
    return () => {
      window.removeEventListener("keydown", closeOnEscape);
      window.removeEventListener("pointerdown", closeOnOutsideClick);
    };
  }, []);

  const initials = user.displayName.trim().split(/\s+/).slice(0, 2)
    .map((part) => part.charAt(0).toUpperCase()).join("");

  return (
    <div className="profile-control" ref={controlRef}>
      <button
        aria-expanded={open}
        aria-label="Open profile menu"
        className="profile-trigger"
        onClick={() => setOpen((value) => !value)}
        type="button"
      >
        <span className="profile-avatar" aria-hidden="true">{initials || "U"}</span>
        <span className="profile-name">{user.displayName}</span>
        <Icon name="chevron-down" size={15} />
      </button>
      {open && (
        <div className="profile-popover" role="group" aria-label="Profile options">
          <div className="profile-menu-heading">
            <span className="profile-avatar" aria-hidden="true">{initials || "U"}</span>
            <span>
              <strong>{user.displayName}</strong>
              <small>{user.email}</small>
            </span>
          </div>
          <Button
            className="profile-menu-action"
            onClick={() => {
              setOpen(false);
              onNavigateSettings();
            }}
            type="button"
            variant="quiet"
          >
            <Icon name="settings" size={16} /> Settings
          </Button>
          {signOutError && <p className="profile-menu-error" role="alert">{signOutError}</p>}
          <Button
            className="profile-menu-action"
            disabled={signOutPending}
            onClick={onSignOut}
            type="button"
            variant="quiet"
          >
            <Icon name="arrow-left" size={16} />
            {signOutPending ? "Signing out…" : "Sign out"}
          </Button>
        </div>
      )}
    </div>
  );
}
