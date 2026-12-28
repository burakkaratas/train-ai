import { type BffPaths, CSRF_COOKIE, CSRF_HEADER, readCookie } from "@reservation/api-client";
import { type MetricType, onCLS, onFCP, onINP, onLCP, onTTFB } from "web-vitals";

type TelemetryBody = BffPaths["/api/telemetry"]["post"]["requestBody"]["content"]["application/json"];
type BrowserError = TelemetryBody["errors"][number];

export const TELEMETRY_URL = "/api/telemetry";
/** Sayfa başına en çok bu kadar hata: döngüye giren bir hata sunucunun logunu doldurmasın. */
export const MAX_ERRORS = 10;

export interface TelemetryOptions {
  app: TelemetryBody["app"];
  /** Açık sayfanın rota kalıbı (`/bookings/$bookingId`); adres gönderilmez, içinde kimlik var. */
  page: () => string;
}

/**
 * Web Vitals ve yakalanmamış hatalar web-bff'e (ADR-0100). Ölçümler sayfa gizlenirken tek istekte gider (INP ve CLS o ana
 * kadar değişir), hatalar olduğu anda. `keepalive` isteği sayfa kapansa da tamamlar; `sendBeacon` CSRF başlığı taşıyamaz.
 * API istemcisi kullanılmaz: onun 401 kuralı sayfayı yeniden yükler, ölçüm için bu yapılmaz.
 *
 * Dönen `report`, React'in yakaladığı hatalar için (`createRoot`'un `onUncaughtError` ve `onCaughtError`'ı): hata sınırına
 * düşen hata `window`'un `error` olayına varmaz.
 */
export function startTelemetry({ app, page }: TelemetryOptions): (error: unknown) => void {
  const vitals = new Map<MetricType["name"], number>();
  const seen = new Set<string>();

  const keep = (metric: MetricType) => vitals.set(metric.name, metric.value);
  onCLS(keep);
  onFCP(keep);
  onINP(keep);
  onLCP(keep);
  onTTFB(keep);

  // web-vitals kendi dinleyicilerini yukarıda ekledi: gizlenirken önce son değerler yazılır, sonra bu çalışır.
  document.addEventListener("visibilitychange", () => {
    if (document.visibilityState === "hidden" && vitals.size > 0) {
      send({ app, vitals: [...vitals].map(([name, value]) => ({ name, value })), errors: [] });
      vitals.clear();
    }
  });

  const report = (cause: unknown) => {
    const error = describeError(cause, page());
    const key = `${error.type}|${error.message}|${error.page}`;
    if (seen.has(key) || seen.size >= MAX_ERRORS) {
      return;
    }
    seen.add(key);
    send({ app, vitals: [], errors: [error] });
  };
  window.addEventListener("error", (event) => report(event.error ?? event.message));
  window.addEventListener("unhandledrejection", (event) => report(event.reason));
  return report;
}

/** Sunucunun sınırlarına göre kısaltılır (`TelemetryRequest`): uzun mesaj yüzünden hatanın tamamı reddedilmesin. */
export function describeError(cause: unknown, page: string): BrowserError {
  if (cause instanceof Error) {
    return {
      type: (cause.name || "Error").slice(0, 100),
      message: cause.message.slice(0, 500),
      page,
      stack: cause.stack?.slice(0, 2000),
    };
  }
  return { type: typeof cause, message: String(cause).slice(0, 500), page };
}

function send(body: TelemetryBody) {
  const token = readCookie(CSRF_COOKIE, document.cookie);
  globalThis
    .fetch(TELEMETRY_URL, {
      method: "POST",
      keepalive: true,
      headers: { "Content-Type": "application/json", ...(token ? { [CSRF_HEADER]: token } : {}) },
      body: JSON.stringify(body),
    })
    // Ölçüm kaybolabilir; kullanıcının işini bozmaz ve yeni bir hata bildirimi doğurmaz.
    .catch(() => undefined);
}
