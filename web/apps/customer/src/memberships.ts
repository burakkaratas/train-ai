import { type MembershipPaths, retryDelayMs, retryIdempotent } from "@reservation/api-client";
import { type QueryClient, useInfiniteQuery, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "./api.ts";
import type { PaymentMethod } from "./bookings.ts";
import { useAttemptKey } from "./lib/attempt-key.ts";
import { unwrap } from "./lib/unwrap.ts";

type PlanPage = MembershipPaths["/api/v1/plans"]["get"]["responses"][200]["content"]["application/json"];
type MembershipPage = MembershipPaths["/api/v1/memberships"]["get"]["responses"][200]["content"]["application/json"];
export type Plan = PlanPage["items"][number];
export type Membership = MembershipPage["items"][number];

const PAGE = 20;
/** Rezervasyonun ödemesindeki gibi (ADR-0074): ilk 30 okuma saniyede bir, sonra seyrekleşir. */
const FAST_READS = 30;

/** Üye alan planlar; sağlayıcı verilirse yalnızca onunkiler. */
export function usePlans(provider: string | undefined) {
  return useInfiniteQuery({
    queryKey: ["plans", provider ?? null],
    queryFn: ({ pageParam }) =>
      unwrap(
        api.membership.GET("/api/v1/plans", {
          params: { query: { limit: PAGE, after: pageParam, providerId: provider } },
        }),
      ),
    initialPageParam: null as string | null,
    getNextPageParam: (last) => last.next ?? null,
  });
}

export function usePlan(id: string) {
  return useQuery({
    queryKey: ["plan", id],
    queryFn: () => unwrap(api.membership.GET("/api/v1/plans/{id}", { params: { path: { id } } })),
  });
}

export function useMemberships() {
  return useInfiniteQuery({
    queryKey: ["memberships"],
    queryFn: ({ pageParam }) =>
      unwrap(api.membership.GET("/api/v1/memberships", { params: { query: { limit: PAGE, after: pageParam } } })),
    initialPageParam: null as string | null,
    getNextPageParam: (last) => last.next ?? null,
    staleTime: 0,
    refetchInterval: ({ state }) =>
      state.data?.pages.some((page) => page.items.some((membership) => membership.paymentInProgress)) ? 3000 : false,
  });
}

/** 202 + sorgu (ADR-0104): ücretin sonucu beklenirken üyelik kendiliğinden yeniden okunur. */
export function useMembership(id: string) {
  return useQuery({
    queryKey: ["membership", id],
    queryFn: () => unwrap(api.membership.GET("/api/v1/memberships/{id}", { params: { path: { id } } })),
    staleTime: 0,
    refetchInterval: ({ state }) => {
      if (!state.data?.paymentInProgress) {
        return false;
      }
      return state.dataUpdateCount < FAST_READS ? 1000 : 5000;
    },
  });
}

async function store(client: QueryClient, membership: Membership) {
  // Yolda olan eski okuma, yeni durumu ezmesin.
  await client.cancelQueries({ queryKey: ["membership", membership.id] });
  client.setQueryData(["membership", membership.id], membership);
  return client.invalidateQueries({ queryKey: ["memberships"] });
}

/** Ekranda görülen sürüme üye olunur: plan bu arada değiştiyse sunucu 409 döner, plan yeniden okunur ve ücreti görünür. */
export function useSubscribe(plan: Plan) {
  const client = useQueryClient();
  const attempt = useAttemptKey();
  const planVersion = plan.current.number;
  const mutation = useMutation({
    mutationFn: ({ method, key }: { method: PaymentMethod; key: string }) =>
      unwrap(
        api.membership.POST("/api/v1/memberships", {
          params: { header: { "Idempotency-Key": key } },
          body: { planId: plan.id, planVersion, paymentMethod: method },
        }),
      ),
    retry: retryIdempotent,
    retryDelay: retryDelayMs,
    onSuccess: (membership) => {
      attempt.settle();
      return store(client, membership);
    },
    onError: (error) => {
      attempt.settle(error);
      return client.invalidateQueries({ queryKey: ["plan", plan.id] });
    },
  });
  return {
    ...mutation,
    subscribe: (method: PaymentMethod, onSuccess: (membership: Membership) => void) =>
      mutation.mutate({ method, key: attempt.keyFor(`${planVersion}:${method}`) }, { onSuccess }),
  };
}

export function useRetryPayment(id: string) {
  const client = useQueryClient();
  const attempt = useAttemptKey();
  const mutation = useMutation({
    mutationFn: ({ method, key }: { method: PaymentMethod; key: string }) =>
      unwrap(
        api.membership.POST("/api/v1/memberships/{id}/payment", {
          params: { path: { id }, header: { "Idempotency-Key": key } },
          body: { paymentMethod: method },
        }),
      ),
    retry: retryIdempotent,
    retryDelay: retryDelayMs,
    onSuccess: (membership) => {
      attempt.settle();
      return store(client, membership);
    },
    onError: (error) => {
      attempt.settle(error);
      return client.invalidateQueries({ queryKey: ["membership", id] });
    },
  });
  return { ...mutation, pay: (method: PaymentMethod) => mutation.mutate({ method, key: attempt.keyFor(method) }) };
}

/** İptal durumla tekrarlanabilir (ADR-0104): anahtar gerekmez. */
export function useCancelMembership(id: string) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: () => unwrap(api.membership.POST("/api/v1/memberships/{id}/cancel", { params: { path: { id } } })),
    retry: retryIdempotent,
    retryDelay: retryDelayMs,
    onSuccess: (membership) => store(client, membership),
    onError: () => client.invalidateQueries({ queryKey: ["membership", id] }),
  });
}
