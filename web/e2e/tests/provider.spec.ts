import { expect, test } from "@playwright/test";
import { expectAccessible } from "./accessible.ts";
import { login } from "./keycloak.ts";

test.describe("sağlayıcı paneli", () => {
  test("müşteri 403 ekranı görür, sağlayıcı paneli", async ({ page }) => {
    await login(page, "ayse", "/provider/");
    await expect(page.getByRole("heading", { name: "Bu alan sağlayıcılar için" })).toBeVisible();
    await expectAccessible(page);

    await page.context().clearCookies();
    await login(page, "orhan", "/provider/");
    await expect(page.getByText("Merhaba, Orhan Demir")).toBeVisible();
  });
});
