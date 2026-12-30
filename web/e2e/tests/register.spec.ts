import { expect, test } from "@playwright/test";
import { registerCustomer } from "./keycloak.ts";

test("kayıt: e-posta doğrulanır, şifre belirlenir, müşteri olarak girilir (ADR-0102)", async ({ page }) => {
  await registerCustomer(page, "Deniz", "Er");
  // CUSTOMER rolü varsayılan rolden gelir: müşteri uygulaması açılır ve rezervasyonları okuyabilir (rol yoksa 403).
  expect((await page.request.get("/api/v1/bookings?limit=1")).status()).toBe(200);
});
