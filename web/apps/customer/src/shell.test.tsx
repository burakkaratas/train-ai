import { fireEvent, screen, waitFor } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import { describe, expect, it } from "vitest";
import { discoverHandlers, installServer, origin, renderAt, server } from "./test-utils.tsx";

installServer();

describe("sayfa kabuğu: başlık, dil, odak (ADR-0100)", () => {
  it("sayfa değişince başlık değişir, odak içeriğe geçer; süzgeç odağı kaydırmaz", async () => {
    server.use(
      ...discoverHandlers(),
      http.get(`${origin}/api/v1/bookings`, () => HttpResponse.json({ items: [], next: null })),
    );
    renderAt("/");
    const search = await screen.findByLabelText("Ara");
    expect(document.title).toBe("Keşfet · Rezervasyon");
    expect(screen.getByRole("main"), "ilk açılışta odak tarayıcının").not.toHaveFocus();

    search.focus();
    fireEvent.change(search, { target: { value: "caz" } });
    await waitFor(() => expect(screen.getAllByTestId("event-card")).toHaveLength(1));
    expect(search).toHaveFocus();

    fireEvent.click(screen.getByRole("link", { name: "Rezervasyonlarım" }));
    await waitFor(() => expect(document.title).toBe("Rezervasyonlarım · Rezervasyon"));
    expect(screen.getByRole("main")).toHaveFocus();
  });

  it("belgenin dili arayüzün dili", async () => {
    server.use(
      http.get(`${origin}/api/me`, () => HttpResponse.json({ name: "John Smith", roles: ["CUSTOMER"], locale: "en" })),
      ...discoverHandlers(),
    );
    renderAt("/");
    await screen.findByText("Hello, John Smith");
    expect(document.documentElement).toHaveAttribute("lang", "en");
    fireEvent.change(screen.getByLabelText("Language"), { target: { value: "tr" } });
    await waitFor(() => expect(document.documentElement).toHaveAttribute("lang", "tr"));
  });
});
