import { fireEvent, screen, waitFor, within } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import { describe, expect, it } from "vitest";
import { lastDays } from "../lib/period.ts";
import {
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

const TODAY = new Date().toISOString().slice(0, 10);
const REVENUE = {
  asOf: "2026-12-27T12:03:10Z",
  days: [
    { day: TODAY, currency: "TRY", net: 1500, captured: 2, refunded: 0 },
    { day: TODAY, currency: "EUR", net: -40, captured: 0, refunded: 1 },
  ],
};
const FUNNEL = {
  asOf: "2026-12-27T12:03:10Z",
  steps: [
    { status: "PENDING_PAYMENT" as const, bookings: 8 },
    { status: "PAYING" as const, bookings: 6 },
    { status: "CONFIRMED" as const, bookings: 4 },
  ],
};

describe("raporlar", () => {
  it("para birimi başına grafik, ipucu odakla da açılır, tablo aynı sayılar, asOf UTC", async () => {
    server.use(ORHAN, ...inventoryHandlers(), ...reportHandlers({ revenue: REVENUE, funnel: FUNNEL }));
    renderAt("/");

    const tryCard = await screen.findByTestId("revenue-TRY");
    expect(within(tryCard).getByTestId("revenue-total")).toHaveTextContent("₺1.500,00");
    expect(screen.getByTestId("revenue-EUR")).toHaveTextContent("-€40,00");
    expect(screen.getAllByTestId("as-of")[0]).toHaveTextContent("Veri 27 Ara 2026 12:03:10 UTC itibarıyla");

    const days = within(tryCard).getAllByRole("button", { name: /ödeme/ });
    expect(days).toHaveLength(30);
    const last = days.at(-1) as HTMLElement;
    expect(last).toHaveAttribute("tabindex", "0");
    fireEvent.focus(last);
    expect(within(tryCard).getByTestId("revenue-tooltip")).toHaveTextContent("₺1.500,00");
    fireEvent.keyDown(last, { key: "ArrowLeft" });
    expect(days.at(-2)).toHaveFocus();
    expect(within(tryCard).getByTestId("revenue-tooltip")).toHaveTextContent("₺0,00");

    fireEvent.click(within(tryCard).getByRole("button", { name: "Tablo olarak göster" }));
    const table = within(tryCard).getByRole("table", { name: "Günlük net gelir, TRY" });
    expect(within(table).getAllByRole("row")).toHaveLength(31);
    expect(within(table).getAllByRole("row").at(-1)).toHaveTextContent("₺1.500,00");
  });

  it("huni ve dönüşüm; doluluk bölümleri ve kiralık kaynak", async () => {
    server.use(
      ORHAN,
      ...inventoryHandlers({ events: [PUBLISHED], resources: [ROOM] }),
      ...reportHandlers({ funnel: FUNNEL }),
    );
    renderAt("/");

    expect(await screen.findByTestId("conversion")).toHaveTextContent("%50");
    expect(within(screen.getByTestId("funnel")).getByRole("row", { name: "Onaylandı 4" })).toBeInTheDocument();
    const occupancy = await screen.findByRole("table", { name: "Caz Gecesi doluluğu" });
    expect(within(occupancy).getByRole("row", { name: /Bölüm A %50 3 \/ 6/ })).toBeInTheDocument();
    expect(await screen.findByTestId("rental-occupancy")).toHaveTextContent("72 saat");
  });

  it("bölümler yukarıdan aşağı görünür: gelir gelmeden huni ve doluluk çizilmez, istekleri yine de gider (CLS)", async () => {
    let releaseRevenue = () => {};
    const revenue = new Promise<void>((resolve) => {
      releaseRevenue = resolve;
    });
    const asked: string[] = [];
    server.events.on("response:mocked", ({ request }) => {
      asked.push(new URL(request.url).pathname);
    });
    server.use(
      http.get(`${origin}/api/v1/reports/revenue`, async () => {
        await revenue;
        return HttpResponse.json(REVENUE);
      }),
      ORHAN,
      ...inventoryHandlers({ events: [PUBLISHED], resources: [ROOM] }),
      ...reportHandlers({ funnel: FUNNEL }),
    );
    renderAt("/");

    await waitFor(() => {
      expect(asked).toContain("/api/v1/reports/funnel");
      expect(asked.some((path) => path.includes("/occupancy/events/"))).toBe(true);
    });
    await new Promise((resolve) => setTimeout(resolve, 50));
    expect(screen.getByText("Yükleniyor…")).toBeInTheDocument();
    expect(screen.queryByTestId("funnel")).not.toBeInTheDocument();
    expect(screen.queryByTestId("occupancy")).not.toBeInTheDocument();

    releaseRevenue();
    expect(await screen.findByTestId("funnel")).toBeInTheDocument();
    expect(await screen.findByTestId("rental-occupancy")).toBeInTheDocument();
    server.events.removeAllListeners();
  });

  it("dönem URL'de; istek dönemi taşır, sağlayıcı kimliğini taşımaz", async () => {
    const queries: URLSearchParams[] = [];
    server.use(
      http.get(`${origin}/api/v1/reports/revenue`, ({ request }) => {
        queries.push(new URL(request.url).searchParams);
        return HttpResponse.json({ asOf: null, days: [] });
      }),
      ORHAN,
      ...inventoryHandlers(),
      ...reportHandlers(),
    );
    const history = renderAt("/");

    fireEvent.click(await screen.findByRole("link", { name: "Son 7 gün" }));

    await waitFor(() => expect(queries).toHaveLength(2));
    expect(history.location.search).toBe("?days=7");
    // Yalnızca seçilen dönem işaretli: "Son 30 gün"ün boş araması 7 günün alt kümesi, tam eşleme gerekir.
    const periods = within(screen.getByRole("navigation", { name: "Dönem" })).getAllByRole("link");
    expect(periods.map((link) => link.getAttribute("aria-current"))).toEqual(["page", null, null]);
    expect(Object.fromEntries(queries[1] ?? [])).toEqual(lastDays(7, new Date()));
  });

  it("yeni yayınlanan etkinlik raporda yoksa bekleme metni, hata değil", async () => {
    server.use(
      http.get(`${origin}/api/v1/reports/occupancy/events/:id`, () => problem(404, "RPT-BUS-0002", "Yok")),
      ORHAN,
      ...inventoryHandlers({ events: [PUBLISHED] }),
      ...reportHandlers(),
    );
    renderAt("/");

    expect(await screen.findByText(/Rapor bu etkinliği henüz görmedi/)).toBeInTheDocument();
    expect(screen.queryByRole("alert")).not.toBeInTheDocument();
  });
});
