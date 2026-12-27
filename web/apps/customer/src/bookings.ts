import { type BookingPaths, isOutcomeUnknown, retryDelayMs, retryIdempotent, toProblem } from "@reservation/api-client";
import { type QueryClient, useInfiniteQuery, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useRef } from "react";
import { api } from "./api.ts";
import { type HoldLocation, useEvent, useResource } from "./inventory.ts";
import { unwrap } from "./lib/unwrap.ts";

type BookingsPage = BookingPaths["/api/v1/bookings"]["get"]["responses"][200]["content"]["application/json"];
type PlaceBody = BookingPaths["/api/v1/bookings"]["post"]["requestBody"]["content"]["application/json"];
export type Booking = BookingsPage["items"][number];
export type BookingStatus = Booking["status"];

/** Rezervasyon ve sürümü: iptal, ekranda görülen sürüme gider (`If-Match`, ADR-0028). */
export interface VersionedBooking {
  booking: Booking;
  etag: string | null;
}

/** Sahte sağlayıcının yöntemleri (ADR-0047): biri alınır, ikisi reddedilir. */
export const PAYMENT_METHODS = ["card", "card-declined", "card-insufficient"] as const;
export type PaymentMethod = (typeof PAYMENT_METHODS)[number];

const PAGE = 20;
/** İlk 30 okuma saniyede bir (ADR-0074), sonra seyrekleşir. */
const FAST_READS = 30;

/** Sonucu saga yazar: ödeme ya da iptal sürüyor. */
export function isInProgress(status: BookingStatus): boolean {
  return status === "PAYING" || status === "CANCELLING";
}

async function readBooking(id: string): Promise<VersionedBooking> {
  const { data, error, response } = await api.booking.GET("/api/v1/bookings/{id}", { params: { path: { id } } });
  if (!data) {
    throw toProblem(error, response.status, response.headers);
  }
  return { booking: data, etag: response.headers.get("ETag") };
}

/**
 * 202 + sorgu (ADR-0074): ara durumda rezervasyon kendiliğinden yeniden okunur. Sorgu ekrana bağlı, isteği atan
 * düğmeye değil: sayfa kapanıp yeniden açılınca da sonuç gelir. Süresi geçmiş ama henüz `EXPIRED` okunmamışsa da sürer
 * (tarayıcının saati ileride olabilir).
 */
export function useBooking(id: string) {
  return useQuery({
    queryKey: ["booking", id],
    queryFn: () => readBooking(id),
    staleTime: 0,
    refetchInterval: ({ state }) => {
      const booking = state.data?.booking;
      const overdue = booking?.status === "PENDING_PAYMENT" && new Date(booking.expiresAt).getTime() <= Date.now();
      if (!booking || !(isInProgress(booking.status) || overdue)) {
        return false;
      }
      return state.dataUpdateCount < FAST_READS ? 1000 : 5000;
    },
  });
}

export function useBookings() {
  return useInfiniteQuery({
    queryKey: ["bookings"],
    queryFn: ({ pageParam }) =>
      unwrap(
        api.booking.GET("/api/v1/bookings", {
          params: { query: { limit: PAGE, after: pageParam ?? undefined, newestFirst: true } },
        }),
      ),
    initialPageParam: null as string | null,
    getNextPageParam: (last) => last.next ?? null,
    staleTime: 0,
    refetchInterval: ({ state }) =>
      state.data?.pages.some((page) => page.items.some((booking) => isInProgress(booking.status))) ? 3000 : false,
  });
}

function placeBody(location: HoldLocation): PlaceBody {
  switch (location.kind) {
    case "slot":
      return { kind: "SLOT", eventId: location.eventId, holdId: location.holdId };
    case "quantity":
      return { kind: "QUANTITY", eventId: location.eventId, section: location.section, holdId: location.holdId };
    case "range":
      return { kind: "RANGE", resourceId: location.resourceId, holdId: location.holdId };
  }
}

/** Tutmadan rezervasyon. Aynı tutmanın tekrarı aynı rezervasyonu döner (200, ADR-0046): anahtar gerekmez. */
export function usePlaceBooking() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (location: HoldLocation) => unwrap(api.booking.POST("/api/v1/bookings", { body: placeBody(location) })),
    retry: retryIdempotent,
    retryDelay: retryDelayMs,
    onSuccess: () => client.invalidateQueries({ queryKey: ["bookings"] }),
  });
}

/**
 * Bir denemenin `Idempotency-Key`'i. Aynı iş (`subject`) için, sonucu öğrenilene kadar aynı anahtar: çift tıklama,
 * yeniden deneme ve kopan bağlantı sunucuda tek iş kalır (ADR-0047). Kesin yanıttan sonra yeni deneme yeni anahtar alır.
 */
function useAttemptKey() {
  const attempt = useRef<{ subject: string; key: string } | null>(null);
  return {
    keyFor(subject: string): string {
      if (attempt.current?.subject !== subject) {
        attempt.current = { subject, key: crypto.randomUUID() };
      }
      return attempt.current.key;
    },
    settle(error?: unknown) {
      if (error === undefined || !isOutcomeUnknown(error)) {
        attempt.current = null;
      }
    },
  };
}

/** Komutun yanıtı ekrana yazılır; sürüm yanıtta yoksa (ödeme) hemen yeniden okunur. */
async function store(client: QueryClient, next: VersionedBooking) {
  // Yolda olan eski okuma, yeni durumu ezmesin.
  await client.cancelQueries({ queryKey: ["booking", next.booking.id] });
  client.setQueryData(["booking", next.booking.id], next);
  if (next.etag === null) {
    void client.invalidateQueries({ queryKey: ["booking", next.booking.id] });
  }
  return client.invalidateQueries({ queryKey: ["bookings"] });
}

export function usePay(id: string) {
  const client = useQueryClient();
  const attempt = useAttemptKey();
  const mutation = useMutation({
    mutationFn: async ({ method, key }: { method: PaymentMethod; key: string }): Promise<VersionedBooking> => {
      const booking = await unwrap(
        api.booking.POST("/api/v1/bookings/{id}/payment", {
          params: { path: { id }, header: { "Idempotency-Key": key } },
          body: { paymentMethod: method },
        }),
      );
      return { booking, etag: null };
    },
    retry: retryIdempotent,
    retryDelay: retryDelayMs,
    onSuccess: (next) => {
      attempt.settle();
      return store(client, next);
    },
    onError: (error) => {
      attempt.settle(error);
      return client.invalidateQueries({ queryKey: ["booking", id] });
    },
  });
  return { ...mutation, pay: (method: PaymentMethod) => mutation.mutate({ method, key: attempt.keyFor(method) }) };
}

export function useCancelBooking(id: string) {
  const client = useQueryClient();
  const attempt = useAttemptKey();
  const mutation = useMutation({
    mutationFn: async ({ etag, key }: { etag: string; key: string }): Promise<VersionedBooking> => {
      const { data, error, response } = await api.booking.POST("/api/v1/bookings/{id}/cancel", {
        params: { path: { id }, header: { "Idempotency-Key": key, "If-Match": etag } },
      });
      if (!data) {
        throw toProblem(error, response.status, response.headers);
      }
      return { booking: data, etag: response.headers.get("ETag") };
    },
    retry: retryIdempotent,
    retryDelay: retryDelayMs,
    onSuccess: (next) => {
      attempt.settle();
      return store(client, next);
    },
    onError: (error) => {
      attempt.settle(error);
      return client.invalidateQueries({ queryKey: ["booking", id] });
    },
  });
  return { ...mutation, cancel: (etag: string) => mutation.mutate({ etag, key: attempt.keyFor(etag) }) };
}

export interface BookingTarget {
  name: string | undefined;
  /** Etkinliğin ya da aralığın başlangıcı: müşterinin iptal edebileceği son an (ADR-0094). */
  startsAt: string | undefined;
}

/** Ad ve etkinlik saati inventory'den, şimdiki hâliyle: etkinlik ertelenmiş olabilir (ADR-0099). */
export function useBookingTarget(booking: Booking): BookingTarget {
  const event = useEvent(booking.kind === "RANGE" ? "" : booking.eventId);
  const resource = useResource(booking.kind === "RANGE" ? booking.resourceId : "");
  return booking.kind === "RANGE"
    ? { name: resource.data?.name, startsAt: booking.from ?? undefined }
    : { name: event.data?.name, startsAt: event.data?.startsAt };
}
