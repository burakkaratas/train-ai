import { type APIRequestContext, expect, test } from "@playwright/test";
import { login } from "./keycloak.ts";

/** compose'da açık portlar; kind'da aynı adreslere port-forward (ci.yml). */
const TEMPO = process.env.TEMPO_URL ?? "http://localhost:3200";
const PROMETHEUS = process.env.PROMETHEUS_URL ?? "http://localhost:9090";
/** Span'ler ve metrikler toplu gönderilir (15 s'ye kadar), sonra Collector'dan geçer. */
const EXPORT = { timeout: 60_000, intervals: [2_000] };

async function sum(request: APIRequestContext, metric: string): Promise<number> {
  const response = await request.get(`${PROMETHEUS}/api/v1/query`, { params: { query: `sum(${metric})` } });
  const { data } = (await response.json()) as { data: { result: { value: [number, string] }[] } };
  return Number(data.result[0]?.value[1] ?? 0);
}

test.describe("gözlemlenebilirlik (ADR-0100)", () => {
  test("ekrandaki hatanın izi web-bff'ten inventory'ye uzanır", async ({ page, request }) => {
    test.setTimeout(90_000);
    await login(page, "ayse");
    const missing = "/api/v1/events/00000000-0000-7000-8000-000000000000";
    const failed = page.waitForResponse((response) => response.url().endsWith(missing));
    await page.goto("/events/00000000-0000-7000-8000-000000000000");
    const { traceId } = (await (await failed).json()) as { traceId: string };
    expect(traceId).toMatch(/^[0-9a-f]{32}$/);

    await expect
      .poll(async () => {
        const trace = await request.get(`${TEMPO}/api/traces/${traceId}`, { headers: { Accept: "application/json" } });
        const text = trace.ok() ? await trace.text() : "";
        return ["web-bff", "api-gateway", "inventory-service"].filter((service) => text.includes(`"${service}"`));
      }, EXPORT)
      .toEqual(["web-bff", "api-gateway", "inventory-service"]);
  });

  test("Web Vitals ve yakalanmamış hata Prometheus'a varır", async ({ page, request }) => {
    test.setTimeout(150_000);
    const vitals = 'reservation_web_vital_duration_seconds_count{web_app="customer",web_vital="lcp"}';
    const errors = 'reservation_web_errors_total{web_app="customer"}';
    const before = { vitals: await sum(request, vitals), errors: await sum(request, errors) };

    await login(page, "ayse");
    await expect(page.getByTestId("user-name")).toBeVisible();
    const reported = page.waitForResponse((response) => response.url().endsWith("/api/telemetry"));
    await page.evaluate(() => {
      setTimeout(() => {
        throw new TypeError("e2e: yakalanmamış hata");
      });
    });
    expect((await reported).status()).toBe(204);
    // Sayfadan ayrılmak onu gizler: ölçümler o anda, keepalive ile gider.
    const left = page.waitForRequest((sent) => sent.url().endsWith("/api/telemetry"));
    await page.goto("about:blank");
    expect((await left).postDataJSON().vitals.map((vital: { name: string }) => vital.name)).toContain("LCP");

    await expect.poll(() => sum(request, errors), EXPORT).toBeGreaterThan(before.errors);
    await expect.poll(() => sum(request, vitals), EXPORT).toBeGreaterThan(before.vitals);
  });
});
