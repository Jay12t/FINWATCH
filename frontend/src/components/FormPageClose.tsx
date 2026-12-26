import { useEffect, useRef } from "react";
import { useIsPhone } from "../utils/useIsPhone";
import { Button } from "./Button";
import { Icon } from "./Icon";

let leaving: number | undefined;

function onFormEntry(): boolean {
  return window.history.state?.finwatchForm === true;
}

/** Closes a long form, which fills the phone's screen. The browser's own Back closes it as well. */
export function FormPageClose({ label, busy, onClose }: { label: string; busy: boolean; onClose: () => void }) {
  const isPhone = useIsPhone();
  const latest = useRef({ busy, onClose });
  latest.current = { busy, onClose };

  useEffect(() => {
    const addEntry = () => window.history.pushState({ finwatchForm: true }, "");
    // The next step of the same form takes over the entry of the step before it.
    window.clearTimeout(leaving);
    if (!onFormEntry()) addEntry();

    function closeOnBack() {
      if (onFormEntry()) return;
      if (latest.current.busy) addEntry();
      else latest.current.onClose();
    }
    window.addEventListener("popstate", closeOnBack);
    return () => {
      window.removeEventListener("popstate", closeOnBack);
      leaving = window.setTimeout(() => {
        if (onFormEntry()) window.history.back();
      });
    };
  }, []);

  return (
    <Button aria-label={label} disabled={busy} onClick={onClose} type="button" variant="quiet">
      <Icon name={isPhone ? "arrow-left" : "x"} size={20} />
    </Button>
  );
}
