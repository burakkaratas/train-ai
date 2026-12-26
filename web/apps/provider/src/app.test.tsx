import { createMemoryHistory } from "@tanstack/react-router";
import { render, screen } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import { setupServer } from "msw/node";
import { afterAll, afterEach, beforeAll, describe, expect, it } from "vitest";
import { queryClient } from "./api.ts";
import { App } from "./app.tsx";

const server = setupServer();

beforeAll(() => server.listen({ onUnhandledRequest: "error" }));
afterEach(() => {
  server.resetHandlers();
  queryClient.clear();
});
afterAll(() => server.close());

const origin = window.location.origin;
// Yol uygulamanın tabanı (vite base → BASE_URL): üretimde /provider/, testte Vite'in verdiği değer.
const history = () => createMemoryHistory({ initialEntries: [import.meta.env.BASE_URL] });

describe("sağlayıcı paneli", () => {
  it("sağlayıcı panelini görür", async () => {
    server.use(
      http.get(`${origin}/api/me`, () =>
        HttpResponse.json({ name: "Orhan Demir", roles: ["CUSTOMER", "PROVIDER"], locale: "tr" }),
      ),
    );

    render(<App history={history()} />);

    expect(await screen.findByText("Merhaba, Orhan Demir")).toBeInTheDocument();
    expect(screen.getByText("Roller: CUSTOMER, PROVIDER")).toBeInTheDocument();
  });

  it("müşteri 403 ekranı görür, müşteri uygulamasına bağlantı alır", async () => {
    server.use(
      http.get(`${origin}/api/me`, () => HttpResponse.json({ name: "Ayşe Yılmaz", roles: ["CUSTOMER"], locale: "tr" })),
    );

    render(<App history={history()} />);

    expect(await screen.findByRole("alert")).toHaveTextContent("Bu alan sağlayıcılar için");
    expect(screen.getByRole("link", { name: "Müşteri uygulamasına git" })).toHaveAttribute("href", "/");
  });

  it("yönetici de girer (hiyerarşi sunucuda açılmış)", async () => {
    server.use(
      http.get(`${origin}/api/me`, () =>
        HttpResponse.json({ name: "Ada Aydın", roles: ["ADMIN", "CUSTOMER", "PROVIDER"], locale: "en" }),
      ),
    );

    render(<App history={history()} />);

    expect(await screen.findByText("Hello, Ada Aydın")).toBeInTheDocument();
  });
});
