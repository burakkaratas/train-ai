import { expect, test } from "@playwright/test";
import { login } from "./keycloak.ts";

test.describe("CSRF (ADR-0095)", () => {
  test("başlıksız POST 403, X-XSRF-TOKEN ile geçer", async ({ page }) => {
    await login(page, "ayse");

    const result = await page.evaluate(async () => {
      const token = document.cookie
        .split(";")
        .map((part) => part.trim())
        .find((part) => part.startsWith("XSRF-TOKEN="))
        ?.slice("XSRF-TOKEN=".length);
      const body = JSON.stringify({});
      const headers = { "Content-Type": "application/json" };
      const without = await fetch("/api/v1/bookings", { method: "POST", headers, body });
      const withToken = await fetch("/api/v1/bookings", {
        method: "POST",
        headers: { ...headers, "X-XSRF-TOKEN": decodeURIComponent(token ?? "") },
        body,
      });
      return { without: without.status, withToken: withToken.status, withTokenBody: await withToken.text() };
    });

    expect(result.without).toBe(403);
    // Belirteçli istek web-bff'i geçer ve kullanıcının token'ıyla gateway'e, oradan booking'e gider: boş gövde 400 alır
    // (PLT-VAL-*), yani kimlik ve CSRF değil, isteğin içeriği reddedildi.
    expect(result.withToken).toBe(400);
    expect(result.withTokenBody).toContain("PLT-VAL");
  });
});
