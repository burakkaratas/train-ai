import { readFile } from "node:fs/promises";
import { expect, test } from "@playwright/test";
import { expectAccessible } from "./accessible.ts";
import { LOGIN_NAME, PASSWORD, registerCustomer } from "./keycloak.ts";

test("hesap: verisini indirir, hesabını siler, bir daha giremez (ADR-0108)", async ({ page }) => {
  test.setTimeout(120_000);
  const email = await registerCustomer(page, "Deniz", "Silinen");

  await page.getByRole("link", { name: "Hesabım" }).click();
  await expect(page.getByTestId("account")).toContainText(email);
  await expect(page.getByTestId("account"), "koşulların kabul anı kayıtlı").not.toContainText("Kayıt yok");
  await expectAccessible(page);

  const downloading = page.waitForEvent("download");
  await page.getByRole("button", { name: "Verilerimi indir" }).click();
  const data = JSON.parse(await readFile(await (await downloading).path(), "utf8"));
  expect(data.account.email).toBe(email);
  expect(data.bookings).toEqual([]);
  expect(data.memberships).toEqual([]);

  await page.getByRole("button", { name: "Hesabımı sil" }).click();
  await expect(page.getByRole("button", { name: "Vazgeç" })).toBeFocused();
  await expectAccessible(page);
  await page.getByRole("button", { name: "Hesabı kalıcı olarak sil" }).click();
  await expect(page.getByTestId("account-deleted")).toBeVisible();

  // Silmeyi zamanlanmış iş yapar (10 saniyede bir): bitince Keycloak'taki kullanıcı yoktur.
  await expect.poll(async () => (await page.request.get("/api/v1/account")).status(), { timeout: 60_000 }).toBe(404);
  await page.getByRole("main").getByRole("button", { name: "Çıkış" }).click();

  await page.goto("/");
  await expect(page).toHaveURL(/openid-connect\/auth/);
  await page.getByRole("textbox", { name: LOGIN_NAME }).fill(email);
  await page.getByRole("textbox", { name: /^(parola|şifre|password)$/i }).fill(PASSWORD);
  await page.getByRole("button", { name: /giriş|sign in/i }).click();
  await expect(page).toHaveURL(/realms\/reservation/);
  await expect(page.getByRole("textbox", { name: LOGIN_NAME })).toBeVisible();
});
