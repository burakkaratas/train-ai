import { onlineManager } from "@tanstack/react-query";
import { act, fireEvent, screen, waitFor, within } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import { afterEach, describe, expect, it } from "vitest";
import type { Booking } from "../bookings.ts";
import {
  discoverHandlers,
  EVENT,
  EVENT_ID,
  installServer,
  origin,
  problem,
  ROOM_ID,
  renderAt,
  sectionA,
  server,
} from "../test-utils.tsx";

installServer();
afterEach(() => onlineManager.setOnline(true));

const ID = "0193a000-0000-7000-8000-0000000000b1";
const inTenMinutes = () => new Date(Date.now() + 10 * 60_000).toISOString();

type SlotBooking = Extract<Booking, { kind: "SLOT" }>;

function booking(change: Partial<SlotBooking> = {}): SlotBooking {
  return {
    id: ID,
    kind: "SLOT",
    providerId: "11111111-1111-4111-8111-111111111111",
    holdId: "hold-1",
    eventId: EVENT_ID,
    price: { amount: 1500, currency: "TRY" },
    status: "PENDING_PAYMENT",
    expiresAt: inTenMinutes(),
    createdAt: "2027-01-01T10:00:00Z",
    paymentId: null,
    paymentFailure: null,
    cancellationReason: null,
    slots: [
      { section: "A", row: "A", number: 2 },
      { section: "A", row: "A", number: 1 },
    ],
    ...change,
  };
}

/** Sunucudaki rezervasyon: okumalar sıradaki hâli, sonuncusu kalıcı. */
function serverState(...states: Booking[]) {
  let reads = 0;
  return {
    reads: () => reads,
    becomes: (...next: Booking[]) => {
      states = next;
      reads = 0;
    },
    handler: http.get(`${origin}/api/v1/bookings/${ID}`, () => {
      const state = states[Math.min(reads++, states.length - 1)];
      return HttpResponse.json(state, { headers: { ETag: '"4"' } });
    }),
  };
}

const eventHandler = (event = EVENT) => http.get(`${origin}/api/v1/events/${EVENT_ID}`, () => HttpResponse.json(event));

const payUrl = `${origin}/api/v1/bookings/${ID}/payment`;
const payButton = () => screen.findByRole("button", { name: /1\.500,00 öde$/ });
const detail = () => screen.getByTestId("booking-detail");

describe("ödeme", () => {
  it("tutmadan rezervasyona: yer, geri sayım ve tutar rezervasyonun kendisinden okunur", async () => {
    const state = serverState(booking());
    server.use(
      http.get(`${origin}/api/v1/events/${EVENT_ID}/sections/A/slots`, () => HttpResponse.json(sectionA())),
      http.post(`${origin}/api/v1/events/${EVENT_ID}/holds`, () =>
        HttpResponse.json(
          { id: "hold-1", eventId: EVENT_ID, slotIds: ["A-1", "A-2"], expiresAt: inTenMinutes() },
          { status: 201 },
        ),
      ),
      http.post(`${origin}/api/v1/bookings`, async ({ request }) => {
        expect(await request.json()).toEqual({ kind: "SLOT", eventId: EVENT_ID, holdId: "hold-1" });
        return HttpResponse.json(booking(), { status: 201 });
      }),
      state.handler,
      eventHandler(),
      ...discoverHandlers(),
    );
    renderAt(`/events/${EVENT_ID}`);
    fireEvent.click(await screen.findByRole("button", { name: /Sıra A, yer 1/ }));
    fireEvent.click(screen.getByRole("button", { name: "Tut" }));
    fireEvent.click(await screen.findByRole("button", { name: "Ödemeye geç" }));

    expect(await payButton()).toBeEnabled();
    expect(await screen.findByText("Caz Gecesi")).toBeInTheDocument();
    expect(screen.getByText("Bölüm A, sıra A: 1, 2")).toBeInTheDocument();
    expect(screen.getByRole("timer")).toHaveTextContent(/Süre: 09:5\d|Süre: 10:00/);
  });

  it("202 sonrası sonuç rezervasyondan sorgulanır: bekleniyor, sonra onaylandı", async () => {
    const state = serverState(booking());
    const methods: unknown[] = [];
    server.use(
      state.handler,
      eventHandler(),
      http.post(payUrl, async ({ request }) => {
        methods.push(await request.json());
        state.becomes(booking({ status: "PAYING" }), booking({ status: "CONFIRMED", paymentId: "p1" }));
        return HttpResponse.json(booking({ status: "PAYING" }), { status: 202 });
      }),
      ...discoverHandlers(),
    );
    renderAt(`/bookings/${ID}`);
    fireEvent.click(await payButton());

    await waitFor(() => expect(detail()).toHaveAttribute("data-status", "PAYING"));
    expect(screen.queryByRole("button", { name: /öde$/ })).not.toBeInTheDocument();
    await waitFor(() => expect(detail()).toHaveAttribute("data-status", "CONFIRMED"), { timeout: 4000 });
    expect(screen.getByRole("status")).toHaveTextContent("Ödemen alındı, rezervasyonun kesinleşti.");
    expect(methods).toEqual([{ paymentMethod: "card" }]);
  });

  it("ret: nedeni gösterilir, yer sende kalır; yeni deneme yeni anahtarla gider", async () => {
    const state = serverState(booking());
    const keys: (string | null)[] = [];
    server.use(
      state.handler,
      eventHandler(),
      http.post(payUrl, ({ request }) => {
        keys.push(request.headers.get("Idempotency-Key"));
        state.becomes(booking({ paymentFailure: "CARD_DECLINED" }));
        return HttpResponse.json(booking({ status: "PAYING" }), { status: 202 });
      }),
      ...discoverHandlers(),
    );
    renderAt(`/bookings/${ID}`);
    fireEvent.click(await screen.findByLabelText("Reddedilen kart"));
    fireEvent.click(await payButton());

    const failure = await screen.findByTestId("payment-failure");
    expect(failure).toHaveTextContent("Kart reddedildi, ödeme alınmadı.");
    expect(screen.getByRole("timer")).toBeInTheDocument();
    fireEvent.click(await payButton());
    await waitFor(() => expect(keys).toHaveLength(2));
    expect(keys[0]).toMatch(/^[0-9a-f-]{36}$/);
    expect(keys[1]).toMatch(/^[0-9a-f-]{36}$/);
    expect(keys[1]).not.toBe(keys[0]);
  });

  it("yanıt kaybolursa aynı anahtarla yeniden denenir: sunucuda tek ödeme", async () => {
    const state = serverState(booking());
    const keys: (string | null)[] = [];
    server.use(
      state.handler,
      eventHandler(),
      http.post(payUrl, ({ request }) => {
        keys.push(request.headers.get("Idempotency-Key"));
        if (keys.length === 1) {
          return HttpResponse.error();
        }
        state.becomes(booking({ status: "CONFIRMED", paymentId: "p1" }));
        return HttpResponse.json(booking({ status: "PAYING" }), { status: 202 });
      }),
      ...discoverHandlers(),
    );
    renderAt(`/bookings/${ID}`);
    fireEvent.click(await payButton());

    expect(await screen.findByTestId("retrying")).toHaveTextContent("yeniden deneniyor");
    await waitFor(() => expect(detail()).toHaveAttribute("data-status", "CONFIRMED"));
    expect(keys).toHaveLength(2);
    expect(keys[0]).toBeTruthy();
    expect(keys[1]).toBe(keys[0]);
  });

  it("sonucu belirsiz hatadan sonra kullanıcının yeniden basması da aynı anahtarı kullanır", async () => {
    const state = serverState(booking());
    const keys: (string | null)[] = [];
    server.use(
      state.handler,
      eventHandler(),
      http.post(payUrl, ({ request }) => {
        keys.push(request.headers.get("Idempotency-Key"));
        return keys.length === 1
          ? problem(502, "PLT-API-0001", "Servise ulaşılamadı.")
          : HttpResponse.json(booking({ status: "PAYING" }), { status: 202 });
      }),
      ...discoverHandlers(),
    );
    renderAt(`/bookings/${ID}`);
    fireEvent.click(await payButton());
    expect(await screen.findByTestId("problem")).toHaveAttribute("data-error-code", "PLT-API-0001");
    fireEvent.click(await payButton());

    await waitFor(() => expect(keys).toHaveLength(2));
    expect(keys[1]).toBe(keys[0]);
  });

  it("kesin retten (409) sonra yeniden basmak yeni bir denemedir: yeni anahtar", async () => {
    const keys: (string | null)[] = [];
    server.use(
      serverState(booking()).handler,
      eventHandler(),
      http.post(payUrl, ({ request }) => {
        keys.push(request.headers.get("Idempotency-Key"));
        return problem(409, "BKG-BUS-0004", "Rezervasyon ödeme beklemiyor.");
      }),
      ...discoverHandlers(),
    );
    renderAt(`/bookings/${ID}`);
    fireEvent.click(await payButton());
    expect(await screen.findByTestId("problem")).toHaveAttribute("data-error-code", "BKG-BUS-0004");
    fireEvent.click(await payButton());

    await waitFor(() => expect(keys).toHaveLength(2));
    expect(keys[1]).toBeTruthy();
    expect(keys[1]).not.toBe(keys[0]);
  });

  it("tekrarın yanıtı doğrudan onaylı gelirse sürüm yeniden okunur: iptal edilebilir", async () => {
    const confirmed = booking({ status: "CONFIRMED", paymentId: "p1" });
    const state = serverState(booking());
    server.use(
      state.handler,
      eventHandler(),
      http.post(payUrl, () => {
        state.becomes(confirmed);
        return HttpResponse.json(confirmed, { status: 202, headers: { "Idempotent-Replayed": "true" } });
      }),
      ...discoverHandlers(),
    );
    renderAt(`/bookings/${ID}`);
    fireEvent.click(await payButton());

    await waitFor(() => expect(screen.getByRole("button", { name: "Rezervasyonu iptal et" })).toBeEnabled());
  });

  it("503 ve Retry-After: söylenen süre beklenir, sonra kendiliğinden geçer", async () => {
    const state = serverState(booking());
    const at: number[] = [];
    server.use(
      state.handler,
      eventHandler(),
      http.post(payUrl, () => {
        at.push(Date.now());
        return at.length === 1
          ? HttpResponse.json(
              { status: 503, errorCode: "PLT-API-0004", detail: "Devre açık" },
              { status: 503, headers: { "Retry-After": "2", "content-type": "application/problem+json" } },
            )
          : HttpResponse.json(booking({ status: "PAYING" }), { status: 202 });
      }),
      ...discoverHandlers(),
    );
    renderAt(`/bookings/${ID}`);
    fireEvent.click(await payButton());

    await waitFor(() => expect(at).toHaveLength(2), { timeout: 4500 });
    expect((at[1] ?? 0) - (at[0] ?? 0)).toBeGreaterThanOrEqual(1900);
  });

  it("çevrimdışıyken istek bekler, bağlanınca bir kez gider", async () => {
    const state = serverState(booking());
    let sent = 0;
    server.use(
      state.handler,
      eventHandler(),
      http.post(payUrl, () => {
        sent++;
        state.becomes(booking({ status: "CONFIRMED", paymentId: "p1" }));
        return HttpResponse.json(booking({ status: "PAYING" }), { status: 202 });
      }),
      ...discoverHandlers(),
    );
    renderAt(`/bookings/${ID}`);
    const button = await payButton();
    act(() => onlineManager.setOnline(false));
    fireEvent.click(button);
    expect(await screen.findByTestId("offline")).toHaveTextContent("Bağlantı yok.");
    expect(sent).toBe(0);

    act(() => onlineManager.setOnline(true));
    await waitFor(() => expect(detail()).toHaveAttribute("data-status", "CONFIRMED"));
    expect(sent).toBe(1);
  });

  it("süre dolunca rezervasyon yeniden okunur ve seçime dönüş sunulur", async () => {
    const soon = new Date(Date.now() + 1200).toISOString();
    const state = serverState(booking({ expiresAt: soon }), booking({ expiresAt: soon, status: "EXPIRED" }));
    server.use(state.handler, eventHandler(), ...discoverHandlers());
    renderAt(`/bookings/${ID}`);
    await payButton();

    await waitFor(() => expect(detail()).toHaveAttribute("data-status", "EXPIRED"));
    expect(screen.queryByRole("button", { name: /öde$/ })).not.toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Yeniden seç" })).toHaveAttribute("href", `/events/${EVENT_ID}?section=A`);
  });
});

describe("iptal", () => {
  const cancelUrl = `${origin}/api/v1/bookings/${ID}/cancel`;
  const confirmCancel = async () => {
    fireEvent.click(await screen.findByRole("button", { name: "Rezervasyonu iptal et" }));
    const dialog = screen.getByRole("dialog");
    expect(dialog).toHaveTextContent(/1\.500,00 iade edilir/);
    fireEvent.click(within(dialog).getByRole("button", { name: "İptal et ve iade al" }));
  };

  it("görülen sürümle ve anahtarla istenir; sonuç: iptal ve iade", async () => {
    const state = serverState(booking({ status: "CONFIRMED", paymentId: "p1" }));
    const headers: (string | null)[] = [];
    server.use(
      state.handler,
      eventHandler(),
      http.post(cancelUrl, ({ request }) => {
        headers.push(request.headers.get("If-Match"), request.headers.get("Idempotency-Key"));
        state.becomes(booking({ status: "CANCELLED", cancellationReason: "CUSTOMER", paymentId: "p1" }));
        return HttpResponse.json(booking({ status: "CANCELLING", cancellationReason: "CUSTOMER" }), { status: 202 });
      }),
      ...discoverHandlers(),
    );
    renderAt(`/bookings/${ID}`);
    expect(await screen.findByText(/anına kadar iptal edebilirsin/)).toBeInTheDocument();
    await confirmCancel();

    await waitFor(() => expect(detail()).toHaveAttribute("data-status", "CANCELLED"));
    expect(screen.getByRole("status")).toHaveTextContent(/ödemen iade edildi\.\s*Sen iptal ettin\./);
    expect(headers).toEqual(['"4"', expect.stringMatching(/^[0-9a-f-]{36}$/)]);
  });

  it("inventory reddederse rezervasyon onaya döner ve bu söylenir", async () => {
    const state = serverState(booking({ status: "CONFIRMED" }));
    server.use(
      state.handler,
      eventHandler(),
      http.post(cancelUrl, () => HttpResponse.json(booking({ status: "CANCELLING" }), { status: 202 })),
      ...discoverHandlers(),
    );
    renderAt(`/bookings/${ID}`);
    await confirmCancel();

    expect(await screen.findByTestId("cancel-refused")).toHaveTextContent("rezervasyonun geçerli");
  });

  it("başlamış etkinlikte iptal düğmesi yok", async () => {
    server.use(
      serverState(booking({ status: "CONFIRMED" })).handler,
      eventHandler({ ...EVENT, startsAt: "2026-01-01T10:00:00Z" }),
      ...discoverHandlers(),
    );
    renderAt(`/bookings/${ID}`);

    expect(await screen.findByText("Başladığı için artık iptal edilemez.")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Rezervasyonu iptal et" })).not.toBeInTheDocument();
  });
});

describe("rezervasyonlarım", () => {
  it("yeniden eskiye sayfalanır; üç tür içeriğiyle, sonucu beklenen kendiliğinden yenilenir", async () => {
    const common = booking();
    const quantity: Booking = {
      ...common,
      id: "b2",
      kind: "QUANTITY",
      section: "S",
      quantity: 3,
      status: "PAYING",
    };
    const range: Booking = {
      ...common,
      id: "b3",
      kind: "RANGE",
      resourceId: ROOM_ID,
      from: new Date(2027, 2, 1, 10).toISOString(),
      to: new Date(2027, 2, 1, 12).toISOString(),
      status: "EXPIRED",
    };
    const queries: string[] = [];
    server.use(
      http.get(`${origin}/api/v1/bookings`, ({ request }) => {
        const url = new URL(request.url);
        queries.push(url.search);
        return url.searchParams.get("after")
          ? HttpResponse.json({ items: [range], next: null })
          : HttpResponse.json({
              items: [common, queries.length > 2 ? { ...quantity, status: "CONFIRMED" } : quantity],
              next: "b2",
            });
      }),
      eventHandler(),
      ...discoverHandlers(),
    );
    renderAt("/bookings");

    const rows = await screen.findAllByTestId("booking");
    expect(rows).toHaveLength(2);
    expect(rows[0]).toHaveTextContent("Bölüm A, sıra A: 1, 2");
    expect(rows[1]).toHaveTextContent("3 adet, S bölümü");
    expect(rows[1]).toHaveTextContent("Ödeme sonucu bekleniyor");
    expect(queries[0]).toBe("?limit=20&newestFirst=true");

    fireEvent.click(screen.getByRole("button", { name: "Daha fazla" }));
    await waitFor(() => expect(screen.getAllByTestId("booking")).toHaveLength(3));
    expect(queries[1]).toBe("?limit=20&after=b2&newestFirst=true");
    expect(screen.getAllByTestId("booking")[2]).toHaveTextContent(/10:00 – 12:00/);
    expect(await screen.findByText("Toplantı Odası")).toBeInTheDocument();
    await waitFor(() => expect(screen.getAllByTestId("booking")[1]).toHaveTextContent("Onaylandı"));
  });

  it("boş liste ve eski (içeriksiz) rezervasyon", async () => {
    server.use(
      http.get(`${origin}/api/v1/bookings`, () => HttpResponse.json({ items: [], next: null })),
      ...discoverHandlers(),
    );
    renderAt("/bookings");
    expect(await screen.findByText("Henüz rezervasyonun yok.")).toBeInTheDocument();
  });
});
