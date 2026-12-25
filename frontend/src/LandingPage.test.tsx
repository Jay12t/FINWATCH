import { cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { LandingPage } from "./components/LandingPage";

const activity = {
  people: 2, accounts: 1, savingsGoals: 0,
  records: [0, 0, 3, 0, 1, 0, 10].map((count, index) => ({ date: `2026-03-${10 + index}`, count })),
};

function show(respond: () => Response) {
  const requested: string[] = [];
  vi.stubGlobal("fetch", vi.fn(async (input: string) => {
    requested.push(new URL(input, "http://localhost").pathname);
    return respond();
  }));
  const onNavigate = vi.fn();
  render(<LandingPage onNavigate={onNavigate} onThemeChange={vi.fn()} sessionNotice="" theme="system" />);
  return { onNavigate, requested };
}

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

describe("home page", () => {
  it("shows only the real, combined activity it was given", async () => {
    const { requested } = show(() => new Response(JSON.stringify(activity)));
    const card = within(await screen.findByRole("region", { name: "Activity on FINWATCH" }));

    expect(requested).toEqual(["/api/v1/activity"]);
    expect(card.getByText("14")).toBeTruthy();
    expect(card.getByText("Added by everyone in the last 7 days")).toBeTruthy();
    expect(card.getByText("Avg. 2 a day")).toBeTruthy();
    expect(card.getAllByRole("listitem").map((item) => item.textContent))
      .toEqual(["People2", "Accounts tracked1", "Savings goals0"]);
    fireEvent.click(card.getByRole("button", { name: "14 Mar 2026: 1 record" }));
    expect(card.getByText("Added by everyone on 14 Mar 2026")).toBeTruthy();
    expect(card.getByText("record")).toBeTruthy();
  });

  it.each([
    ["the server fails", () => new Response("", { status: 500 })],
    ["the answer is not usable", () => new Response("{}")],
  ])("shows no activity at all when %s", async (_reason, respond) => {
    const { requested } = show(respond);
    await waitFor(() => expect(requested).toHaveLength(1));
    await new Promise((resolve) => setTimeout(resolve, 20));
    expect(screen.queryByRole("region", { name: "Activity on FINWATCH" })).toBeNull();
    expect(document.body.textContent).not.toMatch(/\d/);
  });

  it.each([["a phone", true], ["a computer", false]])("offers each way in once on %s", (_device, matches) => {
    vi.stubGlobal("matchMedia", () => ({ matches, addEventListener: vi.fn(), removeEventListener: vi.fn() }));
    const { onNavigate } = show(() => new Response("", { status: 500 }));

    fireEvent.click(screen.getByRole("button", { name: /Create your account/ }));
    fireEvent.click(screen.getByRole("button", { name: "Sign in" }));
    expect(onNavigate.mock.calls).toEqual([["/register"], ["/login"]]);
    expect(document.querySelector(".landing-dock") !== null).toBe(matches);
  });

  it("switches the benefit card with its buttons and starts registration", () => {
    const { onNavigate } = show(() => new Response("", { status: 500 }));
    const card = within(screen.getByRole("region", { name: "What you can do" }));

    expect(card.getByRole("heading", { name: "Track" })).toBeTruthy();
    for (const benefit of ["Save", "Understand", "Track"]) {
      fireEvent.click(card.getByRole("button", { name: benefit }));
      expect(card.getByRole("heading", { name: benefit })).toBeTruthy();
      expect(card.getAllByRole("button", { pressed: true })).toHaveLength(1);
    }
    fireEvent.click(card.getByRole("button", { name: "Get started" }));
    expect(onNavigate).toHaveBeenCalledWith("/register");
  });
});
