import type { Middleware } from "openapi-fetch";

/**
 * Oturum yok ya da bitti (ADR-0095): XHR'ye yönlendirme gelmez, `/api/**` 401 döner. Uygulama sayfayı yeniden yükler;
 * sayfa yolunu isteyen tarayıcıyı web-bff Keycloak'a yönlendirir ve dönüşte kaldığı yola getirir (saved request).
 */
export function unauthorizedMiddleware(onUnauthorized: () => void): Middleware {
  return {
    onResponse({ response }) {
      if (response.status === 401) {
        onUnauthorized();
      }
      return undefined;
    },
  };
}
