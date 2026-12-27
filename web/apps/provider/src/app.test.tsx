import { screen } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import { installServer, inventoryHandlers, me, ORHAN, renderAt, reportHandlers, server } from "./test-utils.tsx";

installServer();

describe("sağlayıcı paneli", () => {
  it("sağlayıcı raporları ve menüyü görür", async () => {
    server.use(ORHAN, ...inventoryHandlers(), ...reportHandlers());
    renderAt("/");

    expect(await screen.findByText("Merhaba, Orhan Demir")).toBeInTheDocument();
    expect(screen.getByRole("heading", { name: "Raporlar" })).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Etkinlikler" })).toBeInTheDocument();
    expect(await screen.findByText("Bu dönemde ödeme yok.")).toBeInTheDocument();
  });

  // Yalnızca kimlik işleyicisi var: başka bir istek gitseydi msw (onUnhandledRequest: error) hata verirdi.
  it("müşteri her sayfada 403 ekranı görür, müşteri uygulamasına bağlantı alır", async () => {
    server.use(me("Ayşe Yılmaz", ["CUSTOMER"]));
    renderAt("/events");

    expect(await screen.findByRole("alert")).toHaveTextContent("Bu alan sağlayıcılar için");
    expect(screen.getByRole("link", { name: "Müşteri uygulamasına git" })).toHaveAttribute("href", "/");
    expect(screen.queryByRole("link", { name: "Etkinlikler" })).not.toBeInTheDocument();
  });

  it("yönetici de girer (hiyerarşi sunucuda açılmış)", async () => {
    server.use(me("Ada Aydın", ["ADMIN", "CUSTOMER", "PROVIDER"], "en"), ...inventoryHandlers(), ...reportHandlers());
    renderAt("/");

    expect(await screen.findByText("Hello, Ada Aydın")).toBeInTheDocument();
  });
});
