import { fireEvent, screen, waitFor, within } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import { describe, expect, it } from "vitest";
import {
  discoverHandlers,
  EVENT,
  EVENT_TOMORROW,
  installServer,
  origin,
  ROOM,
  renderAt,
  server,
} from "../test-utils.tsx";

installServer();

describe("keşfet", () => {
  it("yayımlanmış etkinlikleri ve kiralık kaynakları türleriyle listeler, selamlama kalır", async () => {
    server.use(...discoverHandlers());
    renderAt("/");

    expect(await screen.findByText("Merhaba, Ayşe Yılmaz")).toBeInTheDocument();
    const cards = await screen.findAllByTestId("event-card");
    expect(cards.map((card) => within(card).getByRole("heading").textContent)).toEqual([
      EVENT.name,
      EVENT_TOMORROW.name,
    ]);
    // Kaynağın bölüm türleri rozet olarak gelir (A yer seçimli, S adetli).
    const first = within(cards[0] as HTMLElement);
    await first.findByText("Yer seçimli");
    expect(first.getByText("Adetli")).toBeInTheDocument();
    expect(first.getByText(/300,00'den/)).toBeInTheDocument();
    const resource = screen.getByTestId("resource-card");
    expect(within(resource).getByRole("heading")).toHaveTextContent(ROOM.name);
    expect(within(resource).getByText("Zaman aralığı")).toBeInTheDocument();
  });

  it("iki liste birlikte görünür: etkinlikler gelmeden kaynaklar çizilmez (CLS)", async () => {
    let releaseEvents = () => {};
    const events = new Promise<void>((resolve) => {
      releaseEvents = resolve;
    });
    let resourcesAnswered = false;
    server.events.on("response:mocked", ({ request }) => {
      resourcesAnswered ||= new URL(request.url).pathname === "/api/v1/resources";
    });
    server.use(
      http.get(`${origin}/api/v1/events`, async () => {
        await events;
        return HttpResponse.json({ items: [EVENT], next: null });
      }),
      ...discoverHandlers(),
    );
    renderAt("/");

    await waitFor(() => expect(resourcesAnswered).toBe(true));
    await new Promise((resolve) => setTimeout(resolve, 50));
    expect(screen.queryByTestId("resource-card")).not.toBeInTheDocument();

    releaseEvents();
    expect(await screen.findByTestId("resource-card")).toBeInTheDocument();
    expect(screen.getByTestId("event-card")).toBeInTheDocument();
    server.events.removeAllListeners();
  });

  it("süzgeçler: metin, tarih ve tür; zaman aralığı türü yalnızca kaynakları bırakır", async () => {
    server.use(...discoverHandlers());
    renderAt("/");
    await screen.findAllByTestId("event-card");

    fireEvent.change(screen.getByLabelText("Ara"), { target: { value: "rock" } });
    await waitFor(() => expect(screen.getAllByTestId("event-card")).toHaveLength(1));
    expect(screen.getByText(EVENT_TOMORROW.name)).toBeInTheDocument();
    expect(screen.queryByTestId("resource-card")).not.toBeInTheDocument();

    fireEvent.click(screen.getByRole("button", { name: "Süzgeçleri temizle" }));
    await waitFor(() => expect(screen.getAllByTestId("event-card")).toHaveLength(2));

    fireEvent.change(screen.getByLabelText("Tür"), { target: { value: "range" } });
    await waitFor(() => expect(screen.queryAllByTestId("event-card")).toHaveLength(0));
    expect(screen.getByTestId("resource-card")).toBeInTheDocument();

    fireEvent.change(screen.getByLabelText("Tür"), { target: { value: "quantity" } });
    await waitFor(() => expect(screen.getAllByTestId("event-card")).toHaveLength(2));
    expect(screen.queryByTestId("resource-card")).not.toBeInTheDocument();
  });

  it("URL'den gelen süzgeç uygulanır; uymayan sonuç yoksa boş durum", async () => {
    server.use(...discoverHandlers());
    renderAt("/?q=yok%20böyle&kind=slot");

    expect(await screen.findByTestId("discover-empty")).toHaveTextContent("Bu süzgeçlere uyan bir şey yok.");
    expect(screen.getByLabelText("Ara")).toHaveValue("yok böyle");
    expect(screen.getByLabelText("Tür")).toHaveValue("slot");
  });

  it("iptal edilen etkinlik rozetle görünür, taslak görünmez", async () => {
    server.use(
      ...discoverHandlers([
        { ...EVENT, status: "CANCELLED" },
        { ...EVENT_TOMORROW, status: "DRAFT" },
      ]),
    );
    renderAt("/");

    const cards = await screen.findAllByTestId("event-card");
    expect(cards).toHaveLength(1);
    expect(within(cards[0] as HTMLElement).getByText("İptal edildi")).toBeInTheDocument();
  });
});
