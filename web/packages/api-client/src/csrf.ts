import type { Middleware } from "openapi-fetch";

export const CSRF_COOKIE = "XSRF-TOKEN";
export const CSRF_HEADER = "X-XSRF-TOKEN";

const SAFE_METHODS = new Set(["GET", "HEAD", "OPTIONS", "TRACE"]);

/** `document.cookie` içinden bir çerezin değeri; yoksa `undefined`. */
export function readCookie(name: string, cookie: string): string | undefined {
  for (const part of cookie.split(";")) {
    const [key, ...rest] = part.trim().split("=");
    if (key === name) {
      return decodeURIComponent(rest.join("="));
    }
  }
  return undefined;
}

/**
 * CSRF (ADR-0095): web-bff `XSRF-TOKEN` çerezini okunabilir bırakır (HttpOnly değil); yazan her istek değerini
 * `X-XSRF-TOKEN` başlığına koyar. Başka köken çerezi okuyamaz, başlığı üretemez; başlıksız POST 403 alır.
 */
export function csrfMiddleware(cookies: () => string): Middleware {
  return {
    onRequest({ request }) {
      if (SAFE_METHODS.has(request.method)) {
        return undefined;
      }
      const token = readCookie(CSRF_COOKIE, cookies());
      if (token) {
        request.headers.set(CSRF_HEADER, token);
      }
      return undefined;
    },
  };
}
