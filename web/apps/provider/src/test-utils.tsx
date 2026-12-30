import { createMemoryHistory } from "@tanstack/react-router";
import { render } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import { setupServer } from "msw/node";
import { afterAll, afterEach, beforeAll } from "vitest";
import { queryClient } from "./api.ts";
import { App } from "./app.tsx";
import type { Event, Resource } from "./inventory.ts";
import type { Plan } from "./membership.ts";
import type { EventOccupancy, Funnel, MembershipReport, MembershipRevenue, Revenue } from "./reporting.ts";

export const origin = window.location.origin;
export const server = setupServer();

/** Her test dosyasında aynı msw yaşam döngüsü: bilinmeyen istek hata, testler arası işleyiciler ve önbellek sıfır. */
export function installServer() {
  beforeAll(() => server.listen({ onUnhandledRequest: "error" }));
  afterEach(() => {
    server.resetHandlers();
    queryClient.clear();
  });
  afterAll(() => server.close());
}

/** Yol uygulamanın tabanına eklenir (vite base → BASE_URL). */
export function renderAt(path: string) {
  const base = import.meta.env.BASE_URL.replace(/\/$/, "");
  const history = createMemoryHistory({ initialEntries: [`${base}${path}`] });
  render(<App history={history} />);
  return history;
}

export function me(name: string, roles: string[], locale = "tr") {
  return http.get(`${origin}/api/me`, () => HttpResponse.json({ name, roles, locale }));
}

export const ORHAN = me("Orhan Demir", ["CUSTOMER", "PROVIDER"]);

const OWNER = "11111111-1111-4111-8111-111111111111";
export const HALL_ID = "0193a000-0000-7000-8000-000000000001";
export const ROOM_ID = "0193a000-0000-7000-8000-000000000002";
export const EVENT_ID = "0193a000-0000-7000-8000-00000000000e";

export const HALL: Resource = {
  id: HALL_ID,
  ownerId: OWNER,
  name: "Büyük Salon",
  slots: 6,
  capacity: 106,
  turnoverMinutes: 60,
  sections: [
    { code: "A", slots: 6, capacity: 6, standing: false, rows: [{ label: "1", slots: 6 }] },
    { code: "S", slots: 0, capacity: 100, standing: true, rows: [] },
  ],
  rental: null,
  closedAt: null,
};

export const ROOM: Resource = {
  ...HALL,
  id: ROOM_ID,
  name: "Toplantı Odası",
  slots: 0,
  capacity: 0,
  sections: [],
  rental: { hourlyPrice: { amount: 400, currency: "TRY" }, incrementMinutes: 30, minMinutes: 60, maxMinutes: 480 },
};

export const DRAFT: Event = {
  id: EVENT_ID,
  name: "Caz Gecesi",
  startsAt: "2027-03-01T19:00:00Z",
  endsAt: "2027-03-01T22:00:00Z",
  status: "DRAFT",
  resourceId: HALL_ID,
  providerId: OWNER,
  prices: [
    { section: "A", price: { amount: 750, currency: "TRY" } },
    { section: "S", price: { amount: 300, currency: "TRY" } },
  ],
  version: 0,
};

export const PUBLISHED: Event = { ...DRAFT, status: "PUBLISHED", version: 1 };

export const OCCUPANCY: EventOccupancy = {
  eventId: EVENT_ID,
  resourceId: HALL_ID,
  startsAt: DRAFT.startsAt,
  asOf: "2026-12-27T12:03:10Z",
  sections: [
    { section: "A", sold: 3, capacity: 6, ratio: 0.5, numbered: true },
    { section: "S", sold: 25, capacity: 100, ratio: 0.25, numbered: false },
  ],
};

export const PLAN_ID = "0193a000-0000-7000-8000-0000000000c1";

export const PLAN: Plan = {
  id: PLAN_ID,
  providerId: OWNER,
  name: "Altın",
  createdAt: "2026-12-01T10:00:00Z",
  closedAt: null,
  current: {
    number: 1,
    amount: 150,
    currency: "TRY",
    periodMonths: 1,
    discountPercent: 10,
    earlyAccessHours: 24,
    maxOpenHolds: null,
    publishedAt: "2026-12-01T10:00:00Z",
  },
};

const NO_MEMBERS = { current: 0, pastDue: 0, leaving: 0, atStart: 0, joined: 0, left: 0, churn: null };

export function inventoryHandlers({ events = [], resources = [] }: { events?: Event[]; resources?: Resource[] } = {}) {
  return [
    http.get(`${origin}/api/v1/events`, () => HttpResponse.json({ items: events, next: null })),
    http.get(`${origin}/api/v1/events/:id`, ({ params }) => found(events, params.id)),
    http.get(`${origin}/api/v1/resources`, ({ request }) => {
      const rentable = new URL(request.url).searchParams.get("rentable") === "true";
      return HttpResponse.json({ items: resources.filter((item) => !rentable || item.rental), next: null });
    }),
    http.get(`${origin}/api/v1/resources/:id`, ({ params }) => found(resources, params.id)),
  ];
}

function found(items: readonly { id: string }[], id: unknown) {
  const item = items.find((candidate) => candidate.id === id);
  return item ? HttpResponse.json(item) : problem(404, "INV-BUS-0001", "Yok");
}

export function reportHandlers({
  revenue = { asOf: null, days: [] },
  funnel = { asOf: null, steps: [] },
  memberships = { total: NO_MEMBERS, plans: [], asOf: null },
  membershipRevenue = { days: [], asOf: null },
  plans = [],
}: {
  revenue?: Revenue;
  funnel?: Funnel;
  memberships?: MembershipReport;
  membershipRevenue?: MembershipRevenue;
  plans?: Plan[];
} = {}) {
  return [
    http.get(`${origin}/api/v1/reports/revenue`, () => HttpResponse.json(revenue)),
    http.get(`${origin}/api/v1/reports/funnel`, () => HttpResponse.json(funnel)),
    http.get(`${origin}/api/v1/reports/memberships`, () => HttpResponse.json(memberships)),
    http.get(`${origin}/api/v1/reports/membership-revenue`, () => HttpResponse.json(membershipRevenue)),
    http.get(`${origin}/api/v1/plans`, () => HttpResponse.json({ items: plans, next: null })),
    http.get(`${origin}/api/v1/reports/occupancy/events/:id`, () => HttpResponse.json(OCCUPANCY)),
    http.get(`${origin}/api/v1/reports/occupancy/resources/:id`, ({ params }) =>
      HttpResponse.json({
        resourceId: params.id,
        from: "2026-12-01T00:00:00Z",
        to: "2026-12-31T00:00:00Z",
        bookedMinutes: 4320,
        totalMinutes: 43_200,
        ratio: 0.1,
        asOf: "2026-12-27T12:03:10Z",
      }),
    ),
  ];
}

export function problem(status: number, errorCode: string, detail: string, extra: object = {}) {
  return HttpResponse.json(
    { title: "Hata", status, detail, errorCode, traceId: "trace-1", ...extra },
    { status, headers: { "content-type": "application/problem+json" } },
  );
}
