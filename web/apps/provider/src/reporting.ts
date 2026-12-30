import type { ReportingPaths } from "@reservation/api-client";
import { keepPreviousData, useQueries, useQuery } from "@tanstack/react-query";
import { api } from "./api.ts";
import type { DayRange } from "./lib/period.ts";
import { unwrap } from "./lib/unwrap.ts";

type Report<Path extends keyof ReportingPaths> = ReportingPaths[Path] extends {
  get: { responses: { 200: { content: { "application/json": infer Body } } } };
}
  ? Body
  : never;

export type Revenue = Report<"/api/v1/reports/revenue">;
export type RevenueDay = Revenue["days"][number];
export type Funnel = Report<"/api/v1/reports/funnel">;
export type FunnelStatus = Funnel["steps"][number]["status"];
export type EventOccupancy = Report<"/api/v1/reports/occupancy/events/{eventId}">;
export type ResourceOccupancy = Report<"/api/v1/reports/occupancy/resources/{resourceId}">;

export type MembershipReport = Report<"/api/v1/reports/memberships">;
export type MembershipRevenue = Report<"/api/v1/reports/membership-revenue">;

// Kapsam gönderilmez (ADR-0098): hangi sağlayıcının raporu olduğunu servis token'dan bilir (ADR-0078). Dönem değişirken
// eski grafik ekranda kalır (keepPreviousData), sayfa zıplamaz.

export function useRevenue(range: DayRange) {
  return useQuery({
    queryKey: ["report", "revenue", range],
    queryFn: () => unwrap(api.reporting.GET("/api/v1/reports/revenue", { params: { query: range } })),
    placeholderData: keepPreviousData,
  });
}

export function useFunnel(range: DayRange) {
  return useQuery({
    queryKey: ["report", "funnel", range],
    queryFn: () => unwrap(api.reporting.GET("/api/v1/reports/funnel", { params: { query: range } })),
    placeholderData: keepPreviousData,
  });
}

export function useMembershipReport(range: DayRange) {
  return useQuery({
    queryKey: ["report", "memberships", range],
    queryFn: () => unwrap(api.reporting.GET("/api/v1/reports/memberships", { params: { query: range } })),
    placeholderData: keepPreviousData,
  });
}

/** Plan geliri ayrı uçtan (ADR-0107): rezervasyon geliriyle toplanmaz. */
export function useMembershipRevenue(range: DayRange) {
  return useQuery({
    queryKey: ["report", "membership-revenue", range],
    queryFn: () => unwrap(api.reporting.GET("/api/v1/reports/membership-revenue", { params: { query: range } })),
    placeholderData: keepPreviousData,
  });
}

function eventOccupancy(eventId: string) {
  return {
    queryKey: ["report", "occupancy", "event", eventId],
    queryFn: () =>
      unwrap(api.reporting.GET("/api/v1/reports/occupancy/events/{eventId}", { params: { path: { eventId } } })),
  };
}

export function useEventOccupancy(eventId: string, enabled: boolean) {
  return useQuery({ ...eventOccupancy(eventId), enabled });
}

export function useEventOccupancies(eventIds: readonly string[]) {
  return useQueries({ queries: eventIds.map(eventOccupancy) });
}

function resourceOccupancy(resourceId: string, range: DayRange) {
  return {
    queryKey: ["report", "occupancy", "resource", resourceId, range],
    queryFn: () =>
      unwrap(
        api.reporting.GET("/api/v1/reports/occupancy/resources/{resourceId}", {
          params: {
            path: { resourceId },
            query: { from: `${range.from}T00:00:00Z`, to: `${range.to}T00:00:00Z` },
          },
        }),
      ),
  };
}

export function useResourceOccupancies(resourceIds: readonly string[], range: DayRange) {
  return useQueries({ queries: resourceIds.map((id) => resourceOccupancy(id, range)) });
}
