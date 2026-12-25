// From Uiverse.io by gharsh11032000 - https://uiverse.io/gharsh11032000/loud-chicken-53
// MIT License, Copyright (c) gharsh11032000 (Harsh Gupta)
import type { ButtonHTMLAttributes } from "react";

type ButtonVariant = "animated" | "primary" | "secondary" | "quiet" | "destructive";

interface ButtonProps extends ButtonHTMLAttributes<HTMLButtonElement> {
  variant?: ButtonVariant;
}

export function Button({
  className = "",
  variant = "animated",
  children,
  ...props
}: ButtonProps) {
  return (
    <button
      className={`button button-${variant}${className ? ` ${className}` : ""}`}
      {...props}
    >
      {variant === "animated" ? (
        <>
          <svg aria-hidden="true" className="button-animated-arrow-back" viewBox="0 0 24 24">
            <path d="M16.1716 10.9999 10.8076 5.63589 12.2218 4.22168 20 11.9999 12.2218 19.778 10.8076 18.3638 16.1716 12.9999H4v-2Z" />
          </svg>
          <span className="button-animated-text">{children}</span>
          <span aria-hidden="true" className="button-animated-circle" />
          <svg aria-hidden="true" className="button-animated-arrow-front" viewBox="0 0 24 24">
            <path d="M16.1716 10.9999 10.8076 5.63589 12.2218 4.22168 20 11.9999 12.2218 19.778 10.8076 18.3638 16.1716 12.9999H4v-2Z" />
          </svg>
        </>
      ) : children}
    </button>
  );
}
