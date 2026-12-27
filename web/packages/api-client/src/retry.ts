import { isProblem } from "./problem.ts";

/** Bundan uzun `Retry-After` kendiliğinden beklenmez: kullanıcı hatayı görür, kendisi yeniden dener. */
export const MAX_RETRY_AFTER_SECONDS = 30;

/** Aynı `Idempotency-Key`'in ilk isteği hâlâ sürüyor (ADR-0047): biraz sonra aynı anahtarla yeniden sorulur. */
const KEY_IN_PROGRESS = "PLT-BUS-0005";

/** Sunucu "biraz sonra gel" dedi: devre açık (503, ADR-0069) ya da istek sınırı (429, ADR-0077). İstek işlenmedi. */
export function isBusy(error: unknown): boolean {
  return (
    isProblem(error) &&
    (error.status === 503 || error.status === 429) &&
    error.retryAfter !== undefined &&
    error.retryAfter <= MAX_RETRY_AFTER_SECONDS
  );
}

/** Yanıt hiç gelmedi (`fetch` istisnası): istek sunucuya ulaşmış da olabilir. */
export function isNetworkError(error: unknown): boolean {
  return error instanceof TypeError;
}

/** Okuma ve anahtarsız yazma: yalnızca sunucu istediğinde. */
export function retryWhenBusy(failureCount: number, error: unknown): boolean {
  return failureCount < 2 && isBusy(error);
}

/** Tekrarı zararsız yazma (aynı `Idempotency-Key` ya da aynı tutma): yanıt kaybolduysa da yeniden denenir. */
export function retryIdempotent(failureCount: number, error: unknown): boolean {
  return (
    failureCount < 3 &&
    (isBusy(error) || isNetworkError(error) || (isProblem(error) && error.errorCode === KEY_IN_PROGRESS))
  );
}

/** Sunucunun söylediği kadar; söylemediyse 1, 2, 4 saniye. */
export function retryDelayMs(failureCount: number, error: unknown): number {
  const asked = isProblem(error) ? error.retryAfter : undefined;
  return asked === undefined ? 1000 * 2 ** failureCount : asked * 1000;
}

/** Sonuç belli değil: istek işlenmiş olabilir, yeni deneme AYNI anahtarla yapılmalı. */
export function isOutcomeUnknown(error: unknown): boolean {
  return (
    !isProblem(error) || (error.status ?? 500) >= 500 || error.status === 429 || error.errorCode === KEY_IN_PROGRESS
  );
}
