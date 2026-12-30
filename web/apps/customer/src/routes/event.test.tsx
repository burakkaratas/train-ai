import { fireEvent, screen, waitFor, within } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import { describe, expect, it } from "vitest";
import {
  discoverHandlers,
  EVENT,
  EVENT_ID,
  installServer,
  origin,
  problem,
  renderAt,
  sectionA,
  server,
  slot,
} from "../test-utils.tsx";

installServer();

function eventHandlers(slots = sectionA()) {
  return [
    ...discoverHandlers(),
    http.get(`${origin}/api/v1/events/${EVENT_ID}`, () => HttpResponse.json(EVENT)),
    http.get(`${origin}/api/v1/events/${EVENT_ID}/sections/A/slots`, () => HttpResponse.json(slots)),
    http.get(`${origin}/api/v1/events/${EVENT_ID}/sections/S/availability`, () =>
      HttpResponse.json({ section: "S", capacity: 100, available: 3 }),
    ),
  ];
}

const seat = (name: RegExp) => screen.getByRole("button", { name });

describe("etkinlik: yer seçimli bölüm", () => {
  it("harita sıra ve yerleri adı, durumu ve fiyatıyla sunar; dolu yerler seçilemez", async () => {
    server.use(...eventHandlers(sectionA([slot("A", 1), slot("A", 2, "HELD"), slot("A", 3, "SOLD")])));
    renderAt(`/events/${EVENT_ID}`);

    const table = await screen.findByRole("table", { name: "A bölümünün yer haritası" });
    expect(within(table).getByRole("rowheader")).toHaveTextContent("Sıra A");
    expect(seat(/Sıra A, yer 1, boş, .*750,00/)).not.toHaveAttribute("aria-disabled");
    expect(seat(/Sıra A, yer 2, tutulmuş/)).toHaveAttribute("aria-disabled", "true");
    expect(seat(/Sıra A, yer 3, satılmış/)).toHaveAttribute("aria-disabled", "true");

    fireEvent.click(seat(/yer 2, tutulmuş/));
    expect(screen.getByTestId("selection")).toHaveTextContent("Henüz yer seçmedin.");
    fireEvent.click(seat(/yer 1, boş/));
    expect(seat(/yer 1, boş/)).toHaveAttribute("aria-pressed", "true");
    expect(screen.getByTestId("selection")).toHaveTextContent("Seçilen yerler: 1 / 10");
  });

  it("klavye: ok tuşları yerler arasında dolaşır, tek sekme durağı vardır", async () => {
    server.use(...eventHandlers());
    renderAt(`/events/${EVENT_ID}`);
    const table = await screen.findByRole("table", { name: "A bölümünün yer haritası" });

    const buttons = within(table).getAllByRole("button");
    expect(buttons.filter((button) => button.tabIndex === 0)).toHaveLength(1);
    buttons[0]?.focus();
    fireEvent.keyDown(table, { key: "ArrowRight" });
    expect(document.activeElement).toBe(seat(/Sıra A, yer 2/));
    fireEvent.keyDown(table, { key: "ArrowDown" });
    expect(document.activeElement).toBe(seat(/Sıra B, yer 2/));
    fireEvent.keyDown(table, { key: "End" });
    expect(document.activeElement).toBe(seat(/Sıra B, yer 3/));
    fireEvent.keyDown(table, { key: "Home" });
    expect(document.activeElement).toBe(seat(/Sıra B, yer 1/));
    fireEvent.keyDown(table, { key: "ArrowUp" });
    expect(document.activeElement).toBe(seat(/Sıra A, yer 1/));
  });

  it("tutma başarılı: özet, süre ve toplam; bırakınca harita tazelenir", async () => {
    let released = false;
    server.use(
      ...eventHandlers(),
      http.post(`${origin}/api/v1/events/${EVENT_ID}/holds`, async ({ request }) => {
        const body = (await request.json()) as { slotIds: string[] };
        expect(body.slotIds).toEqual(["A-1", "A-2"]);
        return HttpResponse.json(
          {
            id: "hold-1",
            eventId: EVENT_ID,
            slotIds: body.slotIds,
            expiresAt: new Date(Date.now() + 10 * 60_000).toISOString(),
          },
          { status: 201 },
        );
      }),
      http.delete(`${origin}/api/v1/events/${EVENT_ID}/holds/hold-1`, () => {
        released = true;
        return new HttpResponse(null, { status: 204 });
      }),
    );
    renderAt(`/events/${EVENT_ID}`);
    await screen.findByRole("table", { name: "A bölümünün yer haritası" });

    fireEvent.click(seat(/Sıra A, yer 1/));
    fireEvent.click(seat(/Sıra A, yer 2/));
    fireEvent.click(screen.getByRole("button", { name: "Tut" }));

    const summary = await screen.findByTestId("hold-summary");
    expect(within(summary).getByText("2 yer")).toBeInTheDocument();
    expect(within(summary).getByText(/Toplam: .*1\.500,00/)).toBeInTheDocument();
    expect(within(summary).getByText(/Süre: 09:5\d/)).toBeInTheDocument();
    expect(within(summary).getByRole("button", { name: "Ödemeye geç" })).toBeEnabled();

    fireEvent.click(within(summary).getByRole("button", { name: "Bırak" }));
    await waitFor(() => expect(screen.queryByTestId("hold-summary")).not.toBeInTheDocument());
    expect(released).toBe(true);
  });

  it("üye indirimli öder: özet sunucunun tutarını ve liste fiyatıyla farkını gösterir (ADR-0107)", async () => {
    server.use(
      ...eventHandlers(),
      http.post(`${origin}/api/v1/events/${EVENT_ID}/holds`, () =>
        HttpResponse.json(
          {
            id: "hold-1",
            eventId: EVENT_ID,
            slotIds: ["A-1", "A-2"],
            expiresAt: new Date(Date.now() + 600_000).toISOString(),
            price: { amount: 1350, currency: "TRY" },
          },
          { status: 201 },
        ),
      ),
    );
    renderAt(`/events/${EVENT_ID}`);
    await screen.findByRole("table", { name: "A bölümünün yer haritası" });
    fireEvent.click(seat(/Sıra A, yer 1/));
    fireEvent.click(seat(/Sıra A, yer 2/));
    fireEvent.click(screen.getByRole("button", { name: "Tut" }));

    const summary = await screen.findByTestId("hold-summary");
    expect(within(summary).getByText(/Toplam: .*1\.350,00/)).toBeInTheDocument();
    expect(within(summary).getByTestId("hold-discount")).toHaveTextContent("Üyelik indirimi: −₺150,00");
  });

  it("409: başkası aynı yeri tuttu → uyarı sunucunun ayrıntısıyla, harita tazelenir ve seçim düşer", async () => {
    let attempts = 0;
    // msw'de ilk eşleşen işleyici kazanır: özel harita işleyicisi ortak olanlardan önce.
    server.use(
      http.get(`${origin}/api/v1/events/${EVENT_ID}/sections/A/slots`, () =>
        HttpResponse.json(sectionA(attempts === 0 ? undefined : [slot("A", 1, "HELD"), slot("A", 2), slot("A", 3)])),
      ),
      http.post(`${origin}/api/v1/events/${EVENT_ID}/holds`, () => {
        attempts++;
        return problem(409, "INV-BUS-0011", "A sırası 1 numaralı yer az önce tutuldu.");
      }),
      ...eventHandlers(),
    );
    renderAt(`/events/${EVENT_ID}`);
    await screen.findByRole("table", { name: "A bölümünün yer haritası" });

    fireEvent.click(seat(/Sıra A, yer 1, boş/));
    fireEvent.click(screen.getByRole("button", { name: "Tut" }));

    const alert = await screen.findByTestId("problem");
    expect(alert).toHaveTextContent("Seçimin tazelendi: A sırası 1 numaralı yer az önce tutuldu.");
    expect(alert).toHaveAttribute("data-error-code", "INV-BUS-0011");
    await waitFor(() => expect(seat(/Sıra A, yer 1, tutulmuş/)).toHaveAttribute("aria-disabled", "true"));
    expect(seat(/Sıra A, yer 1/)).toHaveAttribute("aria-pressed", "false");
    expect(screen.getByTestId("selection")).toHaveTextContent("Henüz yer seçmedin.");
  });
});

describe("etkinlik: adetli bölüm", () => {
  it("kalan yer gösterilir, adet kalanla sınırlıdır, tutma özeti bölümle gelir", async () => {
    server.use(
      ...eventHandlers(),
      http.post(`${origin}/api/v1/events/${EVENT_ID}/sections/S/holds`, async ({ request }) => {
        const body = (await request.json()) as { quantity: number };
        return HttpResponse.json(
          {
            id: "hold-2",
            eventId: EVENT_ID,
            section: "S",
            quantity: body.quantity,
            expiresAt: new Date(Date.now() + 600_000).toISOString(),
          },
          { status: 201 },
        );
      }),
    );
    renderAt(`/events/${EVENT_ID}?section=S`);

    expect(await screen.findByTestId("remaining")).toHaveTextContent("Kalan yer: 3 / 100");
    const input = screen.getByLabelText("Adet");
    expect(input).toHaveValue(1);
    fireEvent.click(screen.getByRole("button", { name: "Artır" }));
    fireEvent.click(screen.getByRole("button", { name: "Artır" }));
    expect(input).toHaveValue(3);
    expect(screen.getByRole("button", { name: "Artır" })).toBeDisabled();

    fireEvent.click(screen.getByRole("button", { name: "Tut" }));
    const summary = await screen.findByTestId("hold-summary");
    expect(within(summary).getByText("3 adet, S bölümü")).toBeInTheDocument();
    expect(within(summary).getByText(/Toplam: .*900,00/)).toBeInTheDocument();
  });

  it("satışta olmayan etkinlikte harita yok, bilgi var", async () => {
    server.use(
      http.get(`${origin}/api/v1/events/${EVENT_ID}`, () => HttpResponse.json({ ...EVENT, status: "CANCELLED" })),
      ...eventHandlers(),
    );
    renderAt(`/events/${EVENT_ID}`);

    expect(await screen.findByText("Bu etkinlik satışta değil.")).toBeInTheDocument();
    expect(screen.queryByRole("table")).not.toBeInTheDocument();
  });
});
