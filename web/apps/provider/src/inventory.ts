import type { InventoryPaths } from "@reservation/api-client";
import { type QueryClient, useInfiniteQuery, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "./api.ts";
import { unwrap } from "./lib/unwrap.ts";

type Page<Path extends "/api/v1/events" | "/api/v1/resources"> =
  InventoryPaths[Path]["get"]["responses"][200]["content"]["application/json"];
type Body<Path extends "/api/v1/events" | "/api/v1/resources"> =
  InventoryPaths[Path]["post"]["requestBody"]["content"]["application/json"];

export type Event = Page<"/api/v1/events">["items"][number];
export type Resource = Page<"/api/v1/resources">["items"][number];
export type CreateEvent = Body<"/api/v1/events">;
export type DefineResource = Body<"/api/v1/resources">;

const PAGE = 20;

/** Kendi etkinlikleri, yeniden eskiye, taslaklar dahil. `mine=true`: sahip token'dan gelir (ADR-0098). */
export function useOwnEvents() {
  return useInfiniteQuery({
    queryKey: ["own-events"],
    queryFn: ({ pageParam }) =>
      unwrap(api.inventory.GET("/api/v1/events", { params: { query: { mine: true, limit: PAGE, after: pageParam } } })),
    initialPageParam: null as string | null,
    getNextPageParam: (last) => last.next ?? null,
  });
}

/** Kendi kaynakları, yeniden eskiye, kapatılmışlar dahil. */
export function useOwnResources({ rentable = false, limit = PAGE }: { rentable?: boolean; limit?: number } = {}) {
  return useInfiniteQuery({
    queryKey: ["own-resources", { rentable, limit }],
    queryFn: ({ pageParam }) =>
      unwrap(
        api.inventory.GET("/api/v1/resources", {
          params: { query: { mine: true, rentable, limit, after: pageParam } },
        }),
      ),
    initialPageParam: null as string | null,
    getNextPageParam: (last) => last.next ?? null,
  });
}

export function useEvent(id: string) {
  return useQuery({
    queryKey: ["event", id],
    queryFn: () => unwrap(api.inventory.GET("/api/v1/events/{id}", { params: { path: { id } } })),
  });
}

export function useResource(id: string | undefined) {
  return useQuery({
    queryKey: ["resource", id],
    queryFn: () => unwrap(api.inventory.GET("/api/v1/resources/{id}", { params: { path: { id: id ?? "" } } })),
    enabled: id !== undefined,
  });
}

/**
 * Yazdığını görme (ADR-0078): komutun yanıtı sahip servisten gelen yeni hâl, detay önbelleğine o yazılır; rapor okuma
 * modeli birkaç saniye geride olabilir, ona bakılmaz. Liste yeniden istenir.
 */
function storeEvent(client: QueryClient, event: Event) {
  client.setQueryData(["event", event.id], event);
  return client.invalidateQueries({ queryKey: ["own-events"] });
}

function storeResource(client: QueryClient, resource: Resource) {
  client.setQueryData(["resource", resource.id], resource);
  return client.invalidateQueries({ queryKey: ["own-resources"] });
}

export function useCreateEvent() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (body: CreateEvent) => unwrap(api.inventory.POST("/api/v1/events", { body })),
    onSuccess: (event) => storeEvent(client, event),
  });
}

export function useDefineResource() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (body: DefineResource) => unwrap(api.inventory.POST("/api/v1/resources", { body })),
    onSuccess: (resource) => storeResource(client, resource),
  });
}

export type EventCommand = { type: "publish" } | { type: "cancel" } | { type: "reschedule"; startsAt: string };

/**
 * Yayınla, ertele, iptal: `If-Match` ile (ADR-0028), ekranda görülen sürüme. Başka biri araya girdiyse 412; hata gösterilir
 * ve etkinlik yeniden okunur, kullanıcı yeni hâle bakıp karar verir.
 */
export function useEventCommand(event: Event) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (command: EventCommand) => {
      const params = { path: { id: event.id }, header: { "If-Match": `"${event.version}"` } };
      switch (command.type) {
        case "publish":
          return unwrap(api.inventory.POST("/api/v1/events/{id}/publish", { params }));
        case "cancel":
          return unwrap(api.inventory.POST("/api/v1/events/{id}/cancel", { params }));
        case "reschedule":
          return unwrap(
            api.inventory.POST("/api/v1/events/{id}/reschedule", { params, body: { startsAt: command.startsAt } }),
          );
      }
    },
    onSuccess: (updated) => storeEvent(client, updated),
    onError: () => client.invalidateQueries({ queryKey: ["event", event.id] }),
  });
}

export function useCloseResource(id: string) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: () => unwrap(api.inventory.POST("/api/v1/resources/{id}/close", { params: { path: { id } } })),
    onSuccess: (resource) => storeResource(client, resource),
  });
}
