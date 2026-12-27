import { describe, expect, it } from "vitest";
import { isOutcomeUnknown, retryDelayMs, retryIdempotent, retryWhenBusy, toProblem } from "./index.ts";
import { retryAfterSeconds } from "./retry-after.ts";

const problem = (status: number, errorCode: string, retryAfter?: string) =>
  toProblem({ status, errorCode }, status, new Headers(retryAfter ? { "Retry-After": retryAfter } : {}));
const lost = new TypeError("Failed to fetch");

describe("Retry-After", () => {
  it("saniye ya da HTTP tarihi okunur, bozuk değer yok sayılır", () => {
    const now = Date.parse("2027-01-01T00:00:00Z");
    expect(retryAfterSeconds("7")).toBe(7);
    expect(retryAfterSeconds("Fri, 01 Jan 2027 00:00:05 GMT", now)).toBe(5);
    expect(retryAfterSeconds("Thu, 31 Dec 2026 00:00:00 GMT", now)).toBe(0);
    expect(retryAfterSeconds("yakında")).toBeUndefined();
    expect(retryAfterSeconds(null)).toBeUndefined();
  });

  it("503 ve 429 sunucunun söylediği kadar beklenir, en çok iki kez", () => {
    const open = problem(503, "PLT-API-0004", "7");
    expect(retryWhenBusy(0, open)).toBe(true);
    expect(retryWhenBusy(2, open)).toBe(false);
    expect(retryDelayMs(0, open)).toBe(7000);
    expect(retryWhenBusy(0, problem(429, "PLT-BUS-0006", "1"))).toBe(true);
  });

  it("başlıksız 503, uzun bekleme ve başka hatalar kendiliğinden denenmez", () => {
    expect(retryWhenBusy(0, problem(503, "PLT-API-0004"))).toBe(false);
    expect(retryWhenBusy(0, problem(503, "PLT-API-0004", "31"))).toBe(false);
    expect(retryWhenBusy(0, problem(409, "BKG-BUS-0004", "1"))).toBe(false);
    expect(retryWhenBusy(0, lost)).toBe(false);
  });
});

describe("tekrarı zararsız yazma", () => {
  it("kaybolan yanıt ve süren aynı anahtar 1, 2, 4 saniye arayla yeniden denenir", () => {
    expect([0, 1, 2, 3].map((count) => retryIdempotent(count, lost))).toEqual([true, true, true, false]);
    expect([0, 1, 2].map((count) => retryDelayMs(count, lost))).toEqual([1000, 2000, 4000]);
    expect(retryIdempotent(0, problem(409, "PLT-BUS-0005"))).toBe(true);
    expect(retryIdempotent(0, problem(409, "BKG-BUS-0004"))).toBe(false);
  });

  it("sonuç belli değilse anahtar korunur, kesin retlerde korunmaz", () => {
    expect(isOutcomeUnknown(lost)).toBe(true);
    expect(isOutcomeUnknown(problem(502, "PLT-API-0001"))).toBe(true);
    expect(isOutcomeUnknown(problem(409, "PLT-BUS-0005"))).toBe(true);
    expect(isOutcomeUnknown(problem(409, "BKG-BUS-0004"))).toBe(false);
  });
});
