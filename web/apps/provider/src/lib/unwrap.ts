import { toProblem } from "@reservation/api-client";

/** openapi-fetch yanıtı → gövde; hata gövdesi (ADR-0016) istisna olur, TanStack Query `error`'da verir. */
export async function unwrap<T>(call: Promise<{ data?: T; error?: unknown; response: Response }>): Promise<T> {
  const { data, error, response } = await call;
  if (data === undefined) {
    throw toProblem(error, response.status);
  }
  return data;
}
