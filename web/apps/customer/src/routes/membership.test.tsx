import { fireEvent, screen, waitFor, within } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import { describe, expect, it } from "vitest";
import type { Membership, Plan } from "../memberships.ts";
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
} from "../test-utils.tsx";

installServer();

const PLAN_ID = "0193a000-0000-7000-8000-0000000000c1";
const ID = "0193a000-0000-7000-8000-0000000000d1";

const PLAN: Plan = {
  id: PLAN_ID,
  providerId: EVENT.providerId,
  name: "Altın",
  createdAt: "2026-12-01T10:00:00Z",
  closedAt: null,
  current: {
    number: 2,
    amount: 150,
    currency: "TRY",
    periodMonths: 1,
    discountPercent: 10,
    earlyAccessHours: 24,
    maxOpenHolds: null,
    publishedAt: "2026-12-01T10:00:00Z",
  },
};

function membership(change: Partial<Membership> = {}): Membership {
  return {
    id: ID,
    planId: PLAN_ID,
    providerId: PLAN.providerId,
    plan: PLAN.current,
    status: "ACTIVE",
    paymentInProgress: false,
    paymentFailure: null,
    payBy: "2027-01-08T10:00:00Z",
    startedAt: "2027-01-01T10:00:00Z",
    validUntil: "2027-02-01T10:00:00Z",
    cancelRequestedAt: null,
    createdAt: "2027-01-01T10:00:00Z",
    renewal: null,
    ...change,
  };
}

/** Sunucudaki üyelik: okumalar sıradaki hâli, sonuncusu kalıcı. */
function serverState(...states: Membership[]) {
  let reads = 0;
  return {
    becomes: (...next: Membership[]) => {
      states = next;
      reads = 0;
    },
    handler: http.get(`${origin}/api/v1/memberships/${ID}`, () =>
      HttpResponse.json(states[Math.min(reads++, states.length - 1)]),
    ),
  };
}

const planHandler = (plan: () => Plan = () => PLAN) =>
  http.get(`${origin}/api/v1/plans/${PLAN_ID}`, () => HttpResponse.json(plan()));
const detail = () => screen.getByTestId("membership-detail");

describe("planlar", () => {
  it("etkinlikten o sağlayıcının planlarına; koşullar kartta", async () => {
    const queries: string[] = [];
    server.use(
      http.get(`${origin}/api/v1/events/${EVENT_ID}`, () => HttpResponse.json(EVENT)),
      http.get(`${origin}/api/v1/events/${EVENT_ID}/sections/A/slots`, () => HttpResponse.json(sectionA())),
      http.get(`${origin}/api/v1/plans`, ({ request }) => {
        queries.push(new URL(request.url).searchParams.get("providerId") ?? "");
        return HttpResponse.json({ items: [PLAN], next: null });
      }),
      ...discoverHandlers(),
    );
    renderAt(`/events/${EVENT_ID}`);
    fireEvent.click(await screen.findByRole("link", { name: "Bu sağlayıcının üyelik planları" }));

    const card = await screen.findByTestId("plan-card");
    expect(queries).toEqual([PLAN.providerId]);
    expect(card).toHaveTextContent("₺150,00 / 1 ay");
    expect(
      within(card)
        .getAllByRole("listitem")
        .map((item) => item.textContent),
    ).toEqual(["Rezervasyonlarda %10 indirim", "Satışa 24 saat erken erişim"]);
  });

  it("kapatılmış plan üye almaz", async () => {
    server.use(
      planHandler(() => ({ ...PLAN, closedAt: "2026-12-20T10:00:00Z" })),
      ...discoverHandlers(),
    );
    renderAt(`/plans/${PLAN_ID}`);

    expect(await screen.findByText("Bu plan artık üye almıyor.")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /üye ol/ })).not.toBeInTheDocument();
  });
});

describe("üye olma", () => {
  it("görülen sürümle istenir, sonuç üyelikten beklenir", async () => {
    const state = serverState(
      membership({ status: "PENDING_PAYMENT", paymentInProgress: true }),
      membership({ status: "ACTIVE" }),
    );
    let body: unknown;
    let key: string | null = null;
    server.use(
      planHandler(),
      state.handler,
      http.post(`${origin}/api/v1/memberships`, async ({ request }) => {
        body = await request.json();
        key = request.headers.get("Idempotency-Key");
        return HttpResponse.json(membership({ status: "PENDING_PAYMENT", paymentInProgress: true }), { status: 202 });
      }),
      ...discoverHandlers(),
    );
    renderAt(`/plans/${PLAN_ID}`);
    fireEvent.click(await screen.findByRole("button", { name: "₺150,00 öde ve üye ol" }));

    expect(await screen.findByText(/Ücretin alınıyor/)).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Üyeliği iptal et" })).not.toBeInTheDocument();
    await waitFor(() => expect(detail()).toHaveAttribute("data-status", "ACTIVE"), { timeout: 4000 });
    expect(screen.getByTestId("membership-status")).toHaveTextContent(/1 Şub 2027.* anında yenilenir/);
    expect(body).toEqual({ planId: PLAN_ID, planVersion: 2, paymentMethod: "card" });
    expect(key).toMatch(/^[0-9a-f-]{36}$/);
  });

  it("plan bu arada değişti (409): yeni ücret görünür, ikinci deneme yeni sürüm ve yeni anahtarla", async () => {
    let plan = PLAN;
    const sent: { version: number; key: string | null }[] = [];
    server.use(
      planHandler(() => plan),
      http.post(`${origin}/api/v1/memberships`, async ({ request }) => {
        const { planVersion } = (await request.json()) as { planVersion: number };
        sent.push({ version: planVersion, key: request.headers.get("Idempotency-Key") });
        if (planVersion === 2) {
          plan = { ...PLAN, current: { ...PLAN.current, number: 3, amount: 180 } };
          return problem(409, "MBR-BUS-0005", "Planın yeni sürümü yayınlandı.");
        }
        return problem(409, "MBR-BUS-0006", "Bu sağlayıcıda açık bir üyeliğin var.");
      }),
      ...discoverHandlers(),
    );
    renderAt(`/plans/${PLAN_ID}`);
    fireEvent.click(await screen.findByRole("button", { name: "₺150,00 öde ve üye ol" }));

    expect(await screen.findByTestId("problem")).toHaveAttribute("data-error-code", "MBR-BUS-0005");
    fireEvent.click(await screen.findByRole("button", { name: "₺180,00 öde ve üye ol" }));
    await waitFor(() => expect(screen.getByTestId("problem")).toHaveAttribute("data-error-code", "MBR-BUS-0006"));
    expect(sent.map(({ version }) => version)).toEqual([2, 3]);
    expect(sent[1]?.key).not.toBe(sent[0]?.key);
  });
});

describe("üyelik", () => {
  it("yenileme ücreti gecikti: nedeni ve son an görünür, başka yöntemle ödenir", async () => {
    const overdue = membership({ status: "PAST_DUE", paymentFailure: "INSUFFICIENT_FUNDS" });
    const state = serverState(overdue);
    let body: unknown;
    server.use(
      planHandler(),
      state.handler,
      http.post(`${origin}/api/v1/memberships/${ID}/payment`, async ({ request }) => {
        body = await request.json();
        state.becomes(membership({ validUntil: "2027-03-01T10:00:00Z" }));
        return HttpResponse.json({ ...overdue, paymentInProgress: true }, { status: 202 });
      }),
      ...discoverHandlers(),
    );
    renderAt(`/memberships/${ID}`);

    expect(await screen.findByTestId("payment-failure")).toHaveTextContent("bakiyesi yetersiz");
    expect(screen.getByTestId("membership-status")).toHaveTextContent(/8 Oca 2027.*kadar ödemezsen üyelik biter/);
    fireEvent.click(screen.getByRole("button", { name: "₺150,00 öde" }));
    await waitFor(() => expect(detail()).toHaveAttribute("data-status", "ACTIVE"), { timeout: 4000 });
    expect(body).toEqual({ paymentMethod: "card" });
  });

  it("iptal dönem sonunu söyler; onaylanınca avantaj sürer, yeniden istenemez", async () => {
    let calls = 0;
    const state = serverState(membership());
    server.use(
      planHandler(),
      state.handler,
      http.post(`${origin}/api/v1/memberships/${ID}/cancel`, () => {
        calls++;
        return HttpResponse.json(membership({ cancelRequestedAt: "2027-01-05T10:00:00Z" }));
      }),
      ...discoverHandlers(),
    );
    renderAt(`/memberships/${ID}`);
    fireEvent.click(await screen.findByRole("button", { name: "Üyeliği iptal et" }));

    const dialog = screen.getByRole("dialog");
    expect(dialog).toHaveTextContent(/1 Şub 2027.*kadar sürer.*iade edilmez/);
    expect(calls).toBe(0);
    fireEvent.click(within(dialog).getByRole("button", { name: "Üyeliği bitir" }));
    expect(await screen.findByText(/İptal edildi; avantajların 1 Şub 2027/)).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Üyeliği iptal et" })).not.toBeInTheDocument();
    expect(calls).toBe(1);
  });

  it("yenilemede geçilecek yeni koşullar dönem bitmeden görünür", async () => {
    const renewal = { ...PLAN.current, number: 3, amount: 180, discountPercent: 15 };
    server.use(planHandler(), serverState(membership({ renewal })).handler, ...discoverHandlers());
    renderAt(`/memberships/${ID}`);

    const terms = await screen.findByTestId("renewal");
    expect(terms).toHaveTextContent("₺180,00 / 1 ay");
    expect(terms).toHaveTextContent("Rezervasyonlarda %15 indirim");
  });

  it("Üyeliklerim: adı plandan, durumu ve bağlantısıyla", async () => {
    server.use(
      planHandler(),
      http.get(`${origin}/api/v1/memberships`, () =>
        HttpResponse.json({ items: [membership(), membership({ id: "old", status: "EXPIRED" })], next: null }),
      ),
      ...discoverHandlers(),
    );
    renderAt("/memberships");

    expect(await screen.findAllByRole("link", { name: "Altın" })).toHaveLength(2);
    const [current, old] = screen.getAllByTestId("membership");
    expect(current).toHaveTextContent(/Üye$/);
    expect(old).toHaveTextContent("Bu üyelik bitti.");
    expect(old).toHaveTextContent("Sona erdi");
  });
});
