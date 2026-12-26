import { Icon } from "./Icon";

export type ThemePreference = "dark" | "light" | "system";

interface ThemeOptionsProps {
  value: ThemePreference;
  onChange: (theme: ThemePreference) => void;
}

const themeOptions: { value: ThemePreference; label: string }[] = [
  { value: "light", label: "Light" },
  { value: "dark", label: "Dark" },
  { value: "system", label: "System" },
];

export function ThemeOptions({ value, onChange }: ThemeOptionsProps) {
  return (
    <div className="theme-options" role="group" aria-label="Appearance theme">
      {themeOptions.map((option) => (
        <button
          aria-pressed={value === option.value}
          className={`theme-option${value === option.value ? " theme-option-active" : ""}`}
          key={option.value}
          onClick={() => onChange(option.value)}
          type="button"
        >
          {option.label}
        </button>
      ))}
    </div>
  );
}

export function ThemeControl({
  theme,
  onThemeChange,
}: {
  theme: ThemePreference;
  onThemeChange: (theme: ThemePreference) => void;
}) {
  return (
    <details className="theme-control">
      <summary className="icon-button theme-control-trigger" aria-label="Appearance options">
        <Icon name="sun" size={18} />
        <span className="theme-control-label">Appearance</span>
      </summary>
      <div className="theme-popover">
        <p className="theme-popover-title">Appearance</p>
        <ThemeOptions value={theme} onChange={onThemeChange} />
      </div>
    </details>
  );
}
