import { fireEvent, screen, waitFor, within } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import { describe, expect, it } from "vitest";
import type { Event, Resource } from "../inventory.ts";
import {
  DRAFT,
  EVENT_ID,
  HALL,
  HALL_ID,
  installServer,
  inventoryHandlers,
  ORHAN,
  origin,
  PUBLISHED,
  problem,
  ROOM,
  renderAt,
  reportHandlers,
  server,
} from "../test-utils.tsx";

installServer();

const type = (label: string | RegExp, value: string) =>
  fireEvent.change(screen.getByLabelText(label), { target: { value } });

describe("etkinlikler", () => {
  it("liste mine=true ister, durumları gösterir", async () => {
    let query = "";
    server.use(
      http.get(`${origin}/api/v1/events`, ({ request }) => {
        query = new URL(request.url).search;
        return HttpResponse.json({ items: [DRAFT], next: null });
      }),
      ORHAN,
    );
    renderAt("/events");

    const list = await screen.findByRole("list", { name: "Etkinlikler" });
    expect(within(list).getByRole("listitem")).toHaveTextContent("Taslak");
    expect(query).toContain("mine=true");
  });

  it("taslak: kapalı ve bölümsüz kaynak seçilemez, her bölüme fiyat, detaya gider", async () => {
    const closed: Resource = { ...HALL, id: "closed", name: "Kapalı Salon", closedAt: "2026-12-01T00:00:00Z" };
    let body: unknown;
    server.use(
      http.post(`${origin}/api/v1/events`, async ({ request }) => {
        body = await request.json();
        return HttpResponse.json(DRAFT, { status: 201 });
      }),
      ORHAN,
      ...inventoryHandlers({ resources: [HALL, ROOM, closed] }),
    );
    renderAt("/events/new");

    const select = await screen.findByLabelText("Kaynak");
    expect(within(select).getAllByRole("option")).toHaveLength(2);
    type("Ad", "Caz Gecesi");
    fireEvent.change(select, { target: { value: HALL_ID } });
    type(/^Başlangıç/, "2027-03-01T20:00");
    type(/^Bitiş/, "2027-03-01T22:00");
    type(/^A bölümünün fiyatı/, "750");
    type(/^S bölümünün fiyatı/, "300");
    fireEvent.click(screen.getByRole("button", { name: "Taslağı kaydet" }));

    // GET /events/:id işleyicisi bu etkinliği tanımıyor (404): detay, komutun yanıtından geldi.
    expect(await screen.findByTestId("event-status")).toHaveTextContent("Taslak");
    expect(body).toMatchObject({ resourceId: HALL_ID, prices: [{ section: "A", amount: 750 }, { section: "S" }] });
  });

  it("yayınlama görülen sürümle gider, yanıt hemen ekranda", async () => {
    let ifMatch: string | null = null;
    server.use(
      http.post(`${origin}/api/v1/events/${EVENT_ID}/publish`, ({ request }) => {
        ifMatch = request.headers.get("If-Match");
        return HttpResponse.json(PUBLISHED);
      }),
      ORHAN,
      ...inventoryHandlers({ events: [DRAFT], resources: [HALL] }),
      ...reportHandlers(),
    );
    renderAt(`/events/${EVENT_ID}`);

    fireEvent.click(await screen.findByRole("button", { name: "Yayınla" }));

    await waitFor(() => expect(screen.getByTestId("event-status")).toHaveTextContent("Yayında"));
    expect(ifMatch).toBe('"0"');
    expect(screen.queryByRole("button", { name: "Yayınla" })).not.toBeInTheDocument();
  });

  it("araya giren değişiklik (412): hata görünür, etkinlik yeniden okunur", async () => {
    let current: Event = DRAFT;
    server.use(
      http.get(`${origin}/api/v1/events/${EVENT_ID}`, () => HttpResponse.json(current)),
      http.post(`${origin}/api/v1/events/${EVENT_ID}/publish`, () => {
        current = PUBLISHED;
        return problem(412, "PLT-BUS-0002", "Kaynak bu arada değişti.");
      }),
      ORHAN,
      ...inventoryHandlers({ resources: [HALL] }),
      ...reportHandlers(),
    );
    renderAt(`/events/${EVENT_ID}`);

    fireEvent.click(await screen.findByRole("button", { name: "Yayınla" }));

    expect(await screen.findByTestId("problem")).toHaveAttribute("data-error-code", "PLT-BUS-0002");
    await waitFor(() => expect(screen.getByTestId("event-status")).toHaveTextContent("Yayında"));
  });

  it("erteleme yeni başlangıcı ISO an olarak gönderir", async () => {
    let body: unknown;
    server.use(
      http.post(`${origin}/api/v1/events/${EVENT_ID}/reschedule`, async ({ request }) => {
        body = await request.json();
        return HttpResponse.json({ ...DRAFT, startsAt: "2027-04-01T10:00:00Z", version: 1 });
      }),
      ORHAN,
      ...inventoryHandlers({ events: [DRAFT], resources: [HALL] }),
    );
    renderAt(`/events/${EVENT_ID}`);

    const button = await screen.findByRole("button", { name: "Ertele" });
    expect(button).toBeDisabled();
    type(/^Yeni başlangıç/, "2027-04-01T13:00");
    fireEvent.click(button);

    await waitFor(() => expect(body).toEqual({ startsAt: new Date("2027-04-01T13:00").toISOString() }));
    await waitFor(() => expect(screen.getByTestId("event-when")).toHaveTextContent("1 Nis 2027"));
  });

  it("iptal önce sonucu söyler: vazgeçince istek yok, onaylayınca iptal", async () => {
    let calls = 0;
    server.use(
      http.post(`${origin}/api/v1/events/${EVENT_ID}/cancel`, () => {
        calls += 1;
        return HttpResponse.json({ ...PUBLISHED, status: "CANCELLED", version: 2 });
      }),
      ORHAN,
      ...inventoryHandlers({ events: [PUBLISHED], resources: [HALL] }),
      ...reportHandlers(),
    );
    renderAt(`/events/${EVENT_ID}`);

    await screen.findByRole("table", { name: "Caz Gecesi doluluğu" });
    fireEvent.click(screen.getByRole("button", { name: "Etkinliği iptal et" }));
    const dialog = await screen.findByRole("dialog", { name: "“Caz Gecesi” iptal edilsin mi?" });
    expect(dialog).toHaveTextContent("ücretleri iade edilir");
    expect(within(dialog).getByTestId("cancel-sold")).toHaveTextContent("28");
    fireEvent.click(within(dialog).getByRole("button", { name: "Vazgeç" }));
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    expect(calls).toBe(0);

    fireEvent.click(screen.getByRole("button", { name: "Etkinliği iptal et" }));
    fireEvent.click(await screen.findByRole("button", { name: "İptal et ve iadeleri başlat" }));
    await waitFor(() => expect(screen.getByTestId("event-status")).toHaveTextContent("İptal edildi"));
    expect(calls).toBe(1);
    expect(screen.queryByRole("button", { name: "Etkinliği iptal et" })).not.toBeInTheDocument();
  });
});

describe("kaynaklar", () => {
  it("üç ayırma türüyle kaynak tanımlar; alan hataları görünür", async () => {
    const bodies: unknown[] = [];
    server.use(
      http.post(`${origin}/api/v1/resources`, async ({ request }) => {
        bodies.push(await request.json());
        return bodies.length === 1
          ? problem(400, "PLT-VAL-0001", "Gövde geçersiz.", {
              errors: [{ field: "name", code: "PLT-VAL-0110", message: "Boş olamaz" }],
            })
          : HttpResponse.json(HALL, { status: 201 });
      }),
      ORHAN,
      ...inventoryHandlers(),
    );
    renderAt("/resources/new");

    const submit = await screen.findByRole("button", { name: "Kaynağı tanımla" });
    expect(submit).toBeDisabled();
    type("Ad", "Büyük Salon");
    fireEvent.click(screen.getByRole("button", { name: "Yer seçimli bölüm ekle" }));
    type("Bölüm kodu", "A");
    fireEvent.click(screen.getByRole("button", { name: "Zaman aralığıyla kiralama ekle" }));
    type(/^Saatlik ücret/, "400");
    fireEvent.click(submit);
    expect(await screen.findByTestId("problem")).toHaveTextContent("name: Boş olamaz");

    fireEvent.click(screen.getByRole("button", { name: "Adetli bölüm ekle" }));
    type(/^Kapasite/, "20");
    fireEvent.change(screen.getAllByLabelText("Bölüm kodu")[1] as HTMLElement, { target: { value: "SAHA" } });
    fireEvent.click(submit);

    expect(await screen.findByRole("heading", { name: "Büyük Salon" })).toBeInTheDocument();
    expect(bodies[1]).toMatchObject({
      sections: [{ code: "A" }, { code: "SAHA", capacity: 20 }],
      rental: { hourlyPrice: { amount: 400, currency: "TRY" } },
    });
  });

  it("kapatma onayla; başkasının kaynağında 403 görünür", async () => {
    server.use(
      http.post(`${origin}/api/v1/resources/${HALL_ID}/close`, () =>
        problem(403, "INV-BUS-0007", "Kaynak sizin değil."),
      ),
      ORHAN,
      ...inventoryHandlers({ resources: [HALL] }),
    );
    renderAt(`/resources/${HALL_ID}`);

    fireEvent.click(await screen.findByRole("button", { name: "Kaynağı kapat" }));
    const dialog = await screen.findByRole("dialog");
    expect(dialog).toHaveTextContent("onaylı kiralamalar iptal ve iade edilir");
    fireEvent.click(within(dialog).getByRole("button", { name: "Kaynağı kapat" }));

    expect(await screen.findByTestId("problem")).toHaveAttribute("data-error-code", "INV-BUS-0007");
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
  });
});
