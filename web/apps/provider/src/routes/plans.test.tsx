import { fireEvent, screen, waitFor, within } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import { describe, expect, it } from "vitest";
import {
  installServer,
  inventoryHandlers,
  ORHAN,
  origin,
  PLAN,
  PLAN_ID,
  problem,
  renderAt,
  reportHandlers,
  server,
} from "../test-utils.tsx";

installServer();

const type = (label: string | RegExp, value: string) =>
  fireEvent.change(screen.getByLabelText(label), { target: { value } });

const planHandler = (etag = '"0"', plan = PLAN) =>
  http.get(`${origin}/api/v1/plans/${PLAN_ID}`, () => HttpResponse.json(plan, { headers: { ETag: etag } }));
const membersHandler = (...items: object[]) =>
  http.get(`${origin}/api/v1/plans/${PLAN_ID}/members`, () => HttpResponse.json({ items, next: null }));

describe("planlar", () => {
  it("liste mine=true ister, kapalı planı da gösterir", async () => {
    let query = "";
    server.use(
      http.get(`${origin}/api/v1/plans`, ({ request }) => {
        query = new URL(request.url).search;
        const closed = { ...PLAN, id: "closed", name: "Eski", closedAt: "2026-12-01T00:00:00Z" };
        return HttpResponse.json({ items: [PLAN, closed], next: null });
      }),
      ORHAN,
    );
    renderAt("/plans");

    const list = await screen.findByRole("list", { name: "Üyelik planları" });
    const [open, closed] = within(list).getAllByRole("listitem");
    expect(open).toHaveTextContent("₺150,00 / 1 ay");
    expect(open).toHaveTextContent("Üye alıyor");
    expect(closed).toHaveTextContent("Kapalı");
    expect(query).toContain("mine=true");
  });

  it("yeni plan: boş açık tutma sınırı gönderilmez, planın sayfasına gidilir", async () => {
    let body: unknown;
    server.use(
      http.post(`${origin}/api/v1/plans`, async ({ request }) => {
        body = await request.json();
        return HttpResponse.json(PLAN, { status: 201, headers: { ETag: '"0"' } });
      }),
      membersHandler(),
      ORHAN,
    );
    renderAt("/plans/new");
    await screen.findByLabelText("Ad");
    type("Ad", " Altın ");
    type(/^Ücret/, "150");
    type(/^İndirim/, "10");
    fireEvent.click(screen.getByRole("button", { name: "Planı aç" }));

    // GET /plans/:id işleyicisi yok (bilinmeyen istek hata): sayfa komutun yanıtından kuruldu.
    expect(await screen.findByTestId("plan-terms")).toHaveTextContent("Sürüm 1: ₺150,00 / 1 ay");
    expect(await screen.findByText("Bu planın üyesi yok.")).toBeInTheDocument();
    expect(body).toEqual({
      name: "Altın",
      terms: { amount: 150, currency: "TRY", periodMonths: 1, discountPercent: 10, earlyAccessHours: 0 },
    });
  });

  it("yeni sürüm görülen hâle gider (If-Match) ve bütün koşulları taşır", async () => {
    let ifMatch: string | null = null;
    let body: unknown;
    server.use(
      planHandler('"4"', { ...PLAN, current: { ...PLAN.current, maxOpenHolds: 5 } }),
      membersHandler(),
      http.post(`${origin}/api/v1/plans/${PLAN_ID}/versions`, async ({ request }) => {
        ifMatch = request.headers.get("If-Match");
        body = await request.json();
        const current = { ...PLAN.current, number: 2, amount: 180 };
        return HttpResponse.json({ ...PLAN, current }, { headers: { ETag: '"5"' } });
      }),
      ORHAN,
    );
    renderAt(`/plans/${PLAN_ID}`);
    await screen.findByTestId("plan-terms");
    type(/^Ücret/, "180");
    fireEvent.click(screen.getByRole("button", { name: "Sürümü yayınla" }));

    await waitFor(() => expect(screen.getByTestId("plan-terms")).toHaveTextContent("Sürüm 2: ₺180,00 / 1 ay"));
    expect(ifMatch).toBe('"4"');
    expect(body).toEqual({
      amount: 180,
      currency: "TRY",
      periodMonths: 1,
      discountPercent: 10,
      earlyAccessHours: 24,
      maxOpenHolds: 5,
    });
  });

  it("kapatma önce sonucu söyler; kapanınca yeni sürüm formu kalkar", async () => {
    server.use(
      planHandler(),
      membersHandler(),
      http.post(`${origin}/api/v1/plans/${PLAN_ID}/close`, () =>
        HttpResponse.json({ ...PLAN, closedAt: "2026-12-30T10:00:00Z" }, { headers: { ETag: '"1"' } }),
      ),
      ORHAN,
    );
    renderAt(`/plans/${PLAN_ID}`);
    fireEvent.click(await screen.findByRole("button", { name: "Planı kapat" }));
    const dialog = screen.getByRole("dialog", { name: "“Altın” kapatılsın mı?" });
    expect(dialog).toHaveTextContent("dönem sonunda biter");
    fireEvent.click(within(dialog).getByRole("button", { name: "Planı kapat" }));

    await waitFor(() => expect(screen.getByTestId("plan-status")).toHaveTextContent("Kapatıldı"));
    expect(screen.queryByRole("form", { name: "Yeni sürüm yayınla" })).not.toBeInTheDocument();
  });

  it("üyeler: numara, sürüm, dönem ve ayrılan", async () => {
    const member = {
      id: "0193a000-0000-7000-8000-0000000000d1",
      status: "ACTIVE",
      planVersion: 1,
      startedAt: "2026-12-01T10:00:00Z",
      validUntil: "2027-01-01T10:00:00Z",
      cancelRequested: true,
    };
    server.use(planHandler(), membersHandler(member), ORHAN);
    renderAt(`/plans/${PLAN_ID}`);

    const row = await screen.findByTestId("member");
    expect(row).toHaveTextContent(member.id);
    expect(row).toHaveTextContent(
      /Sürüm 1 · 1 Ara 2026.*tarihinden beri · dönem sonu 1 Oca 2027.* · dönem sonunda ayrılıyor/,
    );
  });

  it("başkasının planı (404): üyeler yerine hata", async () => {
    server.use(
      planHandler(),
      http.get(`${origin}/api/v1/plans/${PLAN_ID}/members`, () => problem(404, "MBR-BUS-0001", "Plan yok.")),
      ORHAN,
    );
    renderAt(`/plans/${PLAN_ID}`);

    expect(await screen.findByTestId("problem")).toHaveAttribute("data-error-code", "MBR-BUS-0001");
    expect(screen.queryByText("Bu planın üyesi yok.")).not.toBeInTheDocument();
  });
});

describe("üyelik raporu", () => {
  const members = { current: 40, pastDue: 2, leaving: 3, atStart: 32, joined: 12, left: 4, churn: 0.125 };

  it("üyeler, ayrılma ve plan geliri; plan geliri net gelire karışmaz", async () => {
    server.use(
      ORHAN,
      ...inventoryHandlers(),
      ...reportHandlers({
        plans: [PLAN],
        memberships: { total: members, plans: [{ planId: PLAN_ID, members }], asOf: "2026-12-27T12:03:10Z" },
        membershipRevenue: {
          asOf: "2026-12-27T12:00:00Z",
          days: [
            { day: "2026-12-26", currency: "TRY", amount: 150, payments: 1 },
            { day: "2026-12-27", currency: "TRY", amount: 300, payments: 2 },
          ],
        },
      }),
    );
    renderAt("/");

    const card = await screen.findByTestId("memberships");
    expect(within(card).getByTestId("members-current")).toHaveTextContent("40");
    expect(within(card).getByTestId("members-churn")).toHaveTextContent("%12,5");
    expect(within(card).getByRole("row", { name: /Altın 40 \+12 \/ −4/ })).toBeInTheDocument();
    expect(within(card).getByTestId("plan-revenue-TRY")).toHaveTextContent("₺450,00");
    expect(within(card).getByTestId("plan-revenue-TRY")).toHaveTextContent("3 üyelik ücreti");
    expect(screen.getByText("Bu dönemde ödeme yok.")).toBeInTheDocument();
  });

  it("üyesi olmayan sağlayıcı: sıfırlar değil, bir cümle", async () => {
    server.use(ORHAN, ...inventoryHandlers(), ...reportHandlers());
    renderAt("/");

    expect(await screen.findByText("Henüz üyen yok.")).toBeInTheDocument();
    expect(screen.queryByTestId("members-churn")).not.toBeInTheDocument();
  });
});
