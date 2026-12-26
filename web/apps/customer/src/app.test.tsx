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

describe("müşteri uygulaması", () => {
  it("girişten sonra kullanıcının adını kendi dilinde gösterir", async () => {
    server.use(
      http.get(`${origin}/api/me`, () => HttpResponse.json({ name: "Ayşe Yılmaz", roles: ["CUSTOMER"], locale: "tr" })),
    );

    render(<App history={createMemoryHistory({ initialEntries: ["/"] })} />);

    expect(await screen.findByText("Merhaba, Ayşe Yılmaz")).toBeInTheDocument();
    expect(screen.getByText("Roller: CUSTOMER")).toBeInTheDocument();
    expect(screen.getByTestId("user-name")).toHaveTextContent("Ayşe Yılmaz");
    expect(screen.getByRole("button", { name: "Çıkış" })).toBeInTheDocument();
  });

  it("dil Keycloak'taki locale'den: john İngilizce görür", async () => {
    server.use(
      http.get(`${origin}/api/me`, () => HttpResponse.json({ name: "John Smith", roles: ["CUSTOMER"], locale: "en" })),
    );

    render(<App history={createMemoryHistory({ initialEntries: ["/"] })} />);

    expect(await screen.findByText("Hello, John Smith")).toBeInTheDocument();
  });

  it("sunucu hatasında uyarı gösterir", async () => {
    server.use(
      http.get(`${origin}/api/me`, () =>
        HttpResponse.json({ status: 503, errorCode: "PLT-API-0004", detail: "Devre açık" }, { status: 503 }),
      ),
    );

    render(<App history={createMemoryHistory({ initialEntries: ["/"] })} />);

    expect(await screen.findByRole("alert")).toBeInTheDocument();
  });
});
