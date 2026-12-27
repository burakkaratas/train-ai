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
export function toProblem(error: unknown, status: number): Problem {
  if (isProblem(error)) {
    return error;
  }
  return { status, title: typeof error === "string" && error ? error : `HTTP ${status}` };
}
