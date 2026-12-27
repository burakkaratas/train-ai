import { type InventoryPaths, type Problem, toProblem } from "@reservation/api-client";
import { useInfiniteQuery, useMutation, useQueries, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "./api.ts";

type Ok<
  Path extends keyof InventoryPaths,
  Method extends keyof InventoryPaths[Path],
  Status extends number,
> = InventoryPaths[Path][Method] extends { responses: infer R }
  ? R extends Record<Status, { content: { "application/json": infer Body } }>
    ? Body
    : never
  : never;

export type EventPage = Ok<"/api/v1/events", "get", 200>;
export type Event = EventPage["items"][number];
export type ResourcePage = Ok<"/api/v1/resources", "get", 200>;
export type Resource = ResourcePage["items"][number];
export type Section = Resource["sections"][number];
export type SectionSlots = Ok<"/api/v1/events/{id}/sections/{section}/slots", "get", 200>;
export type Slot = SectionSlots["slots"][number];
export type Availability = Ok<"/api/v1/events/{eventId}/sections/{section}/availability", "get", 200>;
export type Schedule = Ok<"/api/v1/resources/{id}/schedule", "get", 200>;
export type SlotHold = Ok<"/api/v1/events/{eventId}/holds", "post", 201>;
export type QuantityHold = Ok<"/api/v1/events/{eventId}/sections/{section}/holds", "post", 201>;
export type RangeHold = Ok<"/api/v1/resources/{resourceId}/holds", "post", 201>;
export type Price = Event["prices"][number]["price"];

/** Bir seferde tutulabilecek en çok yer (sunucu kuralı INV-VAL-0021 / INV-VAL-0032). */
export const MAX_PER_HOLD = 10;

async function unwrap<T>(call: Promise<{ data?: T; error?: unknown; response: Response }>): Promise<T> {
  const { data, error, response } = await call;
  if (data === undefined) {
    throw toProblem(error, response.status);
  }
  return data;
}

async function expectNoContent(call: Promise<{ error?: unknown; response: Response }>): Promise<void> {
  const { error, response } = await call;
  if (!response.ok) {
    throw toProblem(error, response.status);
  }
}

export function isProblemWithStatus(error: unknown, status: number): error is Problem {
  return typeof error === "object" && error !== null && (error as Problem).status === status;
}

const PAGE = 20;

export function useEvents() {
  return useInfiniteQuery({
    queryKey: ["events"],
    queryFn: ({ pageParam }) =>
      unwrap(api.inventory.GET("/api/v1/events", { params: { query: { limit: PAGE, after: pageParam } } })),
    initialPageParam: null as string | null,
    getNextPageParam: (last) => last.next ?? null,
  });
}

export function useRentableResources() {
  return useInfiniteQuery({
    queryKey: ["resources", "rentable"],
    queryFn: ({ pageParam }) =>
      unwrap(
        api.inventory.GET("/api/v1/resources", {
          params: { query: { limit: PAGE, after: pageParam, rentable: true } },
        }),
      ),
    initialPageParam: null as string | null,
    getNextPageParam: (last) => last.next ?? null,
  });
}

function resourceQuery(id: string) {
  return {
    queryKey: ["resource", id],
    queryFn: () => unwrap(api.inventory.GET("/api/v1/resources/{id}", { params: { path: { id } } })),
    staleTime: 5 * 60_000,
    enabled: id !== "",
  };
}

/** Etkinliklerin kaynakları (bölüm türleri için); aynı kaynak bir kez istenir, 5 dakika önbellekte. */
export function useResources(ids: readonly string[]) {
  return useQueries({ queries: [...new Set(ids)].map(resourceQuery) });
}

export function useResource(id: string) {
  return useQuery(resourceQuery(id));
}

export function useEvent(id: string) {
  return useQuery({
    queryKey: ["event", id],
    queryFn: () => unwrap(api.inventory.GET("/api/v1/events/{id}", { params: { path: { id } } })),
  });
}

export function useSectionSlots(eventId: string, section: string | undefined) {
  return useQuery({
    queryKey: ["event", eventId, "slots", section],
    queryFn: () =>
      unwrap(
        api.inventory.GET("/api/v1/events/{id}/sections/{section}/slots", {
          params: { path: { id: eventId, section: section ?? "" } },
        }),
      ),
    enabled: section !== undefined,
  });
}

export function useAvailability(eventId: string, section: string | undefined) {
  return useQuery({
    queryKey: ["event", eventId, "availability", section],
    queryFn: () =>
      unwrap(
        api.inventory.GET("/api/v1/events/{eventId}/sections/{section}/availability", {
          params: { path: { eventId, section: section ?? "" } },
        }),
      ),
    enabled: section !== undefined,
  });
}

export function useSchedule(resourceId: string, from: Date, to: Date) {
  return useQuery({
    queryKey: ["resource", resourceId, "schedule", from.toISOString(), to.toISOString()],
    queryFn: () =>
      unwrap(
        api.inventory.GET("/api/v1/resources/{id}/schedule", {
          params: { path: { id: resourceId }, query: { from: from.toISOString(), to: to.toISOString() } },
        }),
      ),
  });
}

/** Tutma sonrası harita, kontenjan ve program tazelenir: başkasının tuttuğu yer hemen "tutulmuş" görünür. */
function useInvalidate(keys: readonly unknown[][]) {
  const client = useQueryClient();
  return () => Promise.all(keys.map((queryKey) => client.invalidateQueries({ queryKey })));
}

export function useHoldSlots(eventId: string, section: string | undefined) {
  const invalidate = useInvalidate([["event", eventId, "slots", section]]);
  return useMutation({
    mutationFn: (slotIds: string[]) =>
      unwrap(
        api.inventory.POST("/api/v1/events/{eventId}/holds", { params: { path: { eventId } }, body: { slotIds } }),
      ),
    onSettled: invalidate,
  });
}

export function useHoldQuantity(eventId: string, section: string | undefined) {
  const invalidate = useInvalidate([["event", eventId, "availability", section]]);
  return useMutation({
    mutationFn: (quantity: number) =>
      unwrap(
        api.inventory.POST("/api/v1/events/{eventId}/sections/{section}/holds", {
          params: { path: { eventId, section: section ?? "" } },
          body: { quantity },
        }),
      ),
    onSettled: invalidate,
  });
}

export function useHoldRange(resourceId: string) {
  const invalidate = useInvalidate([["resource", resourceId, "schedule"]]);
  return useMutation({
    mutationFn: (range: { from: Date; to: Date }) =>
      unwrap(
        api.inventory.POST("/api/v1/resources/{resourceId}/holds", {
          params: { path: { resourceId } },
          body: { from: range.from.toISOString(), to: range.to.toISOString() },
        }),
      ),
    onSettled: invalidate,
  });
}

/** Bırakma: üç türün de DELETE ucu, tutmanın adresiyle (`Location`). */
export function useRelease(onReleased: () => Promise<unknown>) {
  return useMutation({
    mutationFn: (location: HoldLocation) => {
      switch (location.kind) {
        case "slot":
          return expectNoContent(
            api.inventory.DELETE("/api/v1/events/{eventId}/holds/{holdId}", {
              params: { path: { eventId: location.eventId, holdId: location.holdId } },
            }),
          );
        case "quantity":
          return expectNoContent(
            api.inventory.DELETE("/api/v1/events/{eventId}/sections/{section}/holds/{holdId}", {
              params: { path: { eventId: location.eventId, section: location.section, holdId: location.holdId } },
            }),
          );
        case "range":
          return expectNoContent(
            api.inventory.DELETE("/api/v1/resources/{resourceId}/holds/{holdId}", {
              params: { path: { resourceId: location.resourceId, holdId: location.holdId } },
            }),
          );
      }
    },
    onSuccess: onReleased,
  });
}

export type HoldLocation =
  | { kind: "slot"; eventId: string; holdId: string }
  | { kind: "quantity"; eventId: string; section: string; holdId: string }
  | { kind: "range"; resourceId: string; holdId: string };

/** Ekranda gösterilen tutma: nerede, ne zaman biter, ne kadar. */
export interface ActiveHold {
  location: HoldLocation;
  expiresAt: string;
  price: Price;
  description: string;
}

/** Bölümün türü: sıraları olan yer seçimli, ayakta (kapasiteli) bölüm adetli. */
export function sectionKind(section: Section): "slot" | "quantity" {
  return section.standing ? "quantity" : "slot";
}

export function resourceKinds(resource: Resource): Set<"slot" | "quantity" | "range"> {
  const kinds = new Set<"slot" | "quantity" | "range">(resource.sections.map(sectionKind));
  if (resource.rental) {
    kinds.add("range");
  }
  return kinds;
}

/** Etkinliğin bölüm fiyatlarının en düşüğü ("750 TRY'den"). */
export function lowestPrice(event: Event): Price | undefined {
  return event.prices.map((entry) => entry.price).sort((a, b) => a.amount - b.amount)[0];
}
