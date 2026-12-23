import { render, screen } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import { App } from "./App";

describe("FINWATCH frontend foundation", () => {
  it("renders the foundation landing view", () => {
    render(<App />);

    expect(screen.getByRole("heading", { name: "FINWATCH Foundation" })).toBeTruthy();
    expect(screen.getByText("Frontend foundation is ready.")).toBeTruthy();
  });
});
