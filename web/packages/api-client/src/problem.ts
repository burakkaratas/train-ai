import { retryAfterSeconds } from "./retry-after.ts";

/**
 * Sunucunun hata gövdesi (ADR-0016, RFC 9457 `application/problem+json`). `errorCode` ekranın karar anahtarı
 * (`INV-BUS-0011` yer başkasında, `PLT-BUS-0002` sürüm eski); `detail` kullanıcının dilinde, doğrudan gösterilir;
 * `traceId` "hata bildir" kutusunda.
 */
export interface Problem {
  type?: string;
  title?: string;
  status?: number;
  detail?: string;
  instance?: string;
  errorCode?: string;
  traceId?: string;
  /** Yalnızca `PLT-VAL-0001`: geçersiz alanlar, mesajı kullanıcının dilinde. */
  errors?: { field: string; code: string; message: string }[];
  /** Gövdeden değil, `Retry-After` başlığından: kaç saniye sonra yeniden denenebilir (503, 429). */
  retryAfter?: number;
}

export function isProblem(value: unknown): value is Problem {
  return (
    typeof value === "object" &&
    value !== null &&
    ("errorCode" in value || "title" in value || "detail" in value) &&
    (!("status" in value) || typeof (value as { status: unknown }).status === "number")
  );
}

/** Hata gövdesini okur; gövde ProblemDetail değilse (ör. Envoy'un düz metni) durum kodundan bir tane kurar. */
export function toProblem(error: unknown, status: number, headers?: Headers): Problem {
  const retryAfter = retryAfterSeconds(headers?.get("Retry-After") ?? null);
  const wait = retryAfter === undefined ? {} : { retryAfter };
  if (isProblem(error)) {
    return { ...error, ...wait };
  }
  return { ...wait, status, title: typeof error === "string" && error ? error : `HTTP ${status}` };
}
