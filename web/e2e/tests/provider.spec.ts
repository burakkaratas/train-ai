import AxeBuilder from "@axe-core/playwright";
import { expect, test } from "@playwright/test";
import { login } from "./keycloak.ts";

test.describe("sağlayıcı paneli", () => {
  test("müşteri 403 ekranı görür, sağlayıcı paneli", async ({ page }) => {
    await login(page, "ayse", "/provider/");
    await expect(page.getByRole("heading", { name: "Bu alan sağlayıcılar için" })).toBeVisible();

    await page.context().clearCookies();
    await login(page, "orhan", "/provider/");
    await expect(page.getByText("Merhaba, Orhan Demir")).toBeVisible();
  });

  test("iki uygulamanın ilk ekranı erişilebilirlik ihlali taşımaz (axe)", async ({ page }) => {
    await login(page, "orhan");
    const customer = await new AxeBuilder({ page }).analyze();
    expect(customer.violations).toEqual([]);

    await page.goto("/provider/");
    await expect(page.getByText("Merhaba, Orhan Demir")).toBeVisible();
    const provider = await new AxeBuilder({ page }).analyze();
    expect(provider.violations).toEqual([]);
  });
});
