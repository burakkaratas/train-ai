import { createMemoryHistory } from "@tanstack/react-router";
import { render } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import { setupServer } from "msw/node";
import { afterAll, afterEach, beforeAll } from "vitest";
import { queryClient } from "./api.ts";
import { App } from "./app.tsx";
import type { Event, Resource, Schedule, SectionSlots, Slot } from "./inventory.ts";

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

export const ME_AYSE = { name: "Ayşe Yılmaz", roles: ["CUSTOMER"], locale: "tr" };

export function renderAt(path: string) {
  return render(<App history={createMemoryHistory({ initialEntries: [path] })} />);
}

export const HALL_ID = "0193a000-0000-7000-8000-000000000001";
export const ROOM_ID = "0193a000-0000-7000-8000-000000000002";
export const EVENT_ID = "0193a000-0000-7000-8000-00000000000e";
export const EVENT_TOMORROW_ID = "0193a000-0000-7000-8000-00000000000f";

/** Salon: A bölümü iki sıra × üç yer (yer seçimli), S bölümü ayakta 100 kişi (adetli). */
export const HALL: Resource = {
  id: HALL_ID,
  ownerId: "11111111-1111-4111-8111-111111111111",
  name: "Büyük Salon",
  slots: 106,
  capacity: 106,
  turnoverMinutes: 60,
  sections: [
    {
      code: "A",
      slots: 6,
      capacity: 6,
      standing: false,
      rows: [
        { label: "A", slots: 3 },
        { label: "B", slots: 3 },
      ],
    },
    { code: "S", slots: 0, capacity: 100, standing: true, rows: [] },
  ],
  rental: null,
  closedAt: null,
};

/** Toplantı odası: saatlik 400 TRY, 30 dakikalık adımlar, en az 60 en çok 480 dakika. */
export const ROOM: Resource = {
  id: ROOM_ID,
  ownerId: "11111111-1111-4111-8111-111111111111",
  name: "Toplantı Odası",
  slots: 1,
  capacity: 1,
  turnoverMinutes: 0,
  sections: [{ code: "MAIN", slots: 1, capacity: 1, standing: false, rows: [{ label: "A", slots: 1 }] }],
  rental: { hourlyPrice: { amount: 400, currency: "TRY" }, incrementMinutes: 30, minMinutes: 60, maxMinutes: 480 },
  closedAt: null,
};

export const EVENT: Event = {
  id: EVENT_ID,
  name: "Caz Gecesi",
  startsAt: "2027-03-01T19:00:00Z",
  endsAt: "2027-03-01T22:00:00Z",
  status: "PUBLISHED",
  resourceId: HALL_ID,
  providerId: "11111111-1111-4111-8111-111111111111",
  prices: [
    { section: "A", price: { amount: 750, currency: "TRY" } },
    { section: "S", price: { amount: 300, currency: "TRY" } },
  ],
  version: 1,
};

export const EVENT_TOMORROW: Event = {
  ...EVENT,
  id: EVENT_TOMORROW_ID,
  name: "Rock Festivali",
  startsAt: "2027-03-02T19:00:00Z",
  endsAt: "2027-03-02T23:00:00Z",
};

export function slot(row: string, number: number, status: Slot["status"] = "AVAILABLE"): Slot {
  return { id: `${row}-${number}`, row, number, status };
}

export function sectionA(
  slots: Slot[] = [slot("A", 1), slot("A", 2), slot("A", 3), slot("B", 1), slot("B", 2), slot("B", 3)],
): SectionSlots {
  return { section: "A", price: { amount: 750, currency: "TRY" }, slots };
}

export const EMPTY_SCHEDULE: Schedule = {
  resourceId: ROOM_ID,
  from: "2027-03-01T00:00:00Z",
  to: "2027-03-02T00:00:00Z",
  entries: [],
};

/** Keşfet sayfasının ihtiyaç duyduğu uçlar: kimlik, etkinlikler, kiralık kaynaklar, etkinliklerin kaynakları. */
export function discoverHandlers(events: Event[] = [EVENT, EVENT_TOMORROW], resources: Resource[] = [ROOM]) {
  return [
    http.get(`${origin}/api/me`, () => HttpResponse.json(ME_AYSE)),
    http.get(`${origin}/api/v1/events`, () => HttpResponse.json({ items: events, next: null })),
    http.get(`${origin}/api/v1/resources`, () => HttpResponse.json({ items: resources, next: null })),
    http.get(`${origin}/api/v1/resources/:id`, ({ params }) => {
      const found = [HALL, ROOM, ...resources].find((resource) => resource.id === params.id);
      return found ? HttpResponse.json(found) : HttpResponse.json({ status: 404 }, { status: 404 });
    }),
  ];
}

export function problem(status: number, errorCode: string, detail: string) {
  return HttpResponse.json(
    { type: "about:blank", title: "Conflict", status, detail, errorCode, traceId: "trace-1" },
    { status, headers: { "content-type": "application/problem+json" } },
  );
}
