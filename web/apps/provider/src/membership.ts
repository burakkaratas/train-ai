import { type MembershipPaths, toProblem } from "@reservation/api-client";
import { type QueryClient, useInfiniteQuery, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "./api.ts";
import { unwrap } from "./lib/unwrap.ts";

export type Plan =
  MembershipPaths["/api/v1/plans"]["get"]["responses"][200]["content"]["application/json"]["items"][number];
export type OpenPlan = MembershipPaths["/api/v1/plans"]["post"]["requestBody"]["content"]["application/json"];
export type PlanTermsBody = OpenPlan["terms"];
export type Member =
  MembershipPaths["/api/v1/plans/{id}/members"]["get"]["responses"][200]["content"]["application/json"]["items"][number];

/** Plan ve hâli: sürüm yayınlama ve kapatma, ekranda görülen hâle gider (`If-Match`, ADR-0028). */
export interface VersionedPlan {
  plan: Plan;
  etag: string | null;
}

const PAGE = 20;

/** Kendi planları, yeniden eskiye, kapatılmışlar dahil; sahip token'dan gelir (ADR-0103). */
export function useOwnPlans({ limit = PAGE }: { limit?: number } = {}) {
  return useInfiniteQuery({
    queryKey: ["own-plans", limit],
    queryFn: ({ pageParam }) =>
      unwrap(api.membership.GET("/api/v1/plans", { params: { query: { mine: true, limit, after: pageParam } } })),
    initialPageParam: null as string | null,
    getNextPageParam: (last) => last.next ?? null,
  });
}

interface PlanAnswer {
  data?: Plan;
  error?: unknown;
  response: Response;
}

async function versioned(call: Promise<PlanAnswer>): Promise<VersionedPlan> {
  const { data, error, response } = await call;
  if (!data) {
    throw toProblem(error, response.status, response.headers);
  }
  return { plan: data, etag: response.headers.get("ETag") };
}

export function usePlan(id: string) {
  return useQuery({
    queryKey: ["plan", id],
    queryFn: () => versioned(api.membership.GET("/api/v1/plans/{id}", { params: { path: { id } } })),
  });
}

/** Planın üyeleri, yeniden eskiye. Başkasının planı 404 (ADR-0107). */
export function usePlanMembers(id: string) {
  return useInfiniteQuery({
    queryKey: ["plan", id, "members"],
    queryFn: ({ pageParam }) =>
      unwrap(
        api.membership.GET("/api/v1/plans/{id}/members", {
          params: { path: { id }, query: { limit: PAGE, after: pageParam } },
        }),
      ),
    initialPageParam: null as string | null,
    getNextPageParam: (last) => last.next ?? null,
  });
}

/** Komutun yanıtı detay önbelleğine yazılır, liste yeniden istenir (etkinliklerdeki gibi, ADR-0078). */
function storePlan(client: QueryClient, next: VersionedPlan) {
  client.setQueryData(["plan", next.plan.id], next);
  return client.invalidateQueries({ queryKey: ["own-plans"] });
}

export function useOpenPlan() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (body: OpenPlan) => versioned(api.membership.POST("/api/v1/plans", { body })),
    onSuccess: (opened) => storePlan(client, opened),
  });
}

export type PlanCommand = { type: "publish"; terms: PlanTermsBody } | { type: "close" };

/** Araya başka bir değişiklik girdiyse 412: hata gösterilir, plan yeniden okunur. */
export function usePlanCommand({ plan, etag }: VersionedPlan) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (command: PlanCommand) => {
      const params = { path: { id: plan.id }, header: { "If-Match": etag ?? "" } };
      return command.type === "publish"
        ? versioned(api.membership.POST("/api/v1/plans/{id}/versions", { params, body: command.terms }))
        : versioned(api.membership.POST("/api/v1/plans/{id}/close", { params }));
    },
    onSuccess: (updated) => storePlan(client, updated),
    onError: () => client.invalidateQueries({ queryKey: ["plan", plan.id], exact: true }),
  });
}
