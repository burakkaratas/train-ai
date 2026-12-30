import createClient, { type Middleware } from "openapi-fetch";
import { csrfMiddleware } from "./csrf.ts";
import type { paths as BookingPaths } from "./generated/booking.ts";
import type { paths as InventoryPaths } from "./generated/inventory.ts";
import type { paths as MembershipPaths } from "./generated/membership.ts";
import type { paths as ReportingPaths } from "./generated/reporting.ts";
import type { paths as BffPaths } from "./generated/web-bff.ts";
import { unauthorizedMiddleware } from "./unauthorized.ts";

export { CSRF_COOKIE, CSRF_HEADER, readCookie } from "./csrf.ts";
export type { Problem } from "./problem.ts";
export { isProblem, toProblem } from "./problem.ts";
export { isNetworkError, isOutcomeUnknown, retryDelayMs, retryIdempotent, retryWhenBusy } from "./retry.ts";
export type { BffPaths, BookingPaths, InventoryPaths, MembershipPaths, ReportingPaths };

export interface ClientOptions {
  /** Aynı köken (ADR-0095): web-bff hem sayfayı hem `/api`'yi verir. Tarayıcıda `window.location.origin`. */
  baseUrl: string;
  /** 401'de ne yapılır; tarayıcıda sayfayı yeniden yüklemek (girişe gider). */
  onUnauthorized: () => void;
  /** Çerezler (`document.cookie`); CSRF belirteci buradan okunur. */
  cookies: () => string;
  fetch?: typeof globalThis.fetch;
}

/** Servis başına bir istemci; yollar ve gövdeler servislerin OpenAPI belgelerinden üretilen tiplerle. */
export function createClients(options: ClientOptions) {
  const middlewares: Middleware[] = [csrfMiddleware(options.cookies), unauthorizedMiddleware(options.onUnauthorized)];
  const make = <Paths extends object>() => {
    const client = createClient<Paths>({ baseUrl: options.baseUrl, fetch: options.fetch });
    client.use(...middlewares);
    return client;
  };
  return {
    bff: make<BffPaths>(),
    inventory: make<InventoryPaths>(),
    booking: make<BookingPaths>(),
    membership: make<MembershipPaths>(),
    reporting: make<ReportingPaths>(),
  };
}

export type Clients = ReturnType<typeof createClients>;

/**
 * Tarayıcıdaki varsayılan: aynı köken, 401'de yeniden yükleme, çerezler belgeden. `fetch` her çağrıda `globalThis`'ten
 * alınır: openapi-fetch başvuruyu istemci yaratılırken saklar; testte msw `globalThis.fetch`'i daha sonra yamalar.
 */
export function browserClients(): Clients {
  return createClients({
    baseUrl: window.location.origin,
    onUnauthorized: () => window.location.reload(),
    cookies: () => document.cookie,
    fetch: (input, init) => globalThis.fetch(input, init),
  });
}
