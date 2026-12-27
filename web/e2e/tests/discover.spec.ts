import AxeBuilder from "@axe-core/playwright";
import { expect, test } from "@playwright/test";
import { login } from "./keycloak.ts";
import { Seed } from "./seed.ts";

test.describe("keşfet ve etkinlik (ADR-0097)", () => {
  test("yayımlanan etkinlik ve kiralık kaynak keşfette; süzgeç URL'de; yer haritası erişilebilir", async ({ page }) => {
    await login(page, "orhan");
    const seed = await Seed.forLoggedIn(page);
    // Rakamlardan oluşan bir arama metnini TanStack Router URL'de JSON olarak tırnaklar (q=%22123%22); harf önekiyle.
    const stamp = `k${Date.now()}`;
    const hall = await seed.hall(`Salon ${stamp}`);
    await seed.publishedEvent(`Caz Gecesi ${stamp}`, hall);
    await seed.room(`Oda ${stamp}`);

    await page.goto("/");
    await page.getByLabel("Ara").fill(stamp);
    await expect(page).toHaveURL(new RegExp(`q=${stamp}`));
    const eventCard = page.getByTestId("event-card").filter({ hasText: `Caz Gecesi ${stamp}` });
    await expect(eventCard).toBeVisible();
    await expect(eventCard.getByText("Yer seçimli")).toBeVisible();
    await expect(eventCard.getByText("Adetli")).toBeVisible();
    await expect(eventCard.getByText(/300,00/)).toBeVisible();
    const resourceCard = page.getByTestId("resource-card").filter({ hasText: `Oda ${stamp}` });
    await expect(resourceCard).toBeVisible();
    await expect(resourceCard.getByText("Zaman aralığı")).toBeVisible();

    // Tür süzgeci: zaman aralığı yalnızca kaynakları bırakır.
    await page.getByLabel("Tür").selectOption("range");
    await expect(page).toHaveURL(/kind=range/);
    await expect(eventCard).toHaveCount(0);
    await expect(resourceCard).toBeVisible();
    await page.getByRole("button", { name: "Süzgeçleri temizle" }).click();
    await expect(page).not.toHaveURL(/kind=/);

    // Etkinlik sayfası: harita tablo, her yer adı + durumu + fiyatıyla; klavyeyle gezilir; axe ihlali yok.
    await eventCard.getByRole("link", { name: "Aç" }).click();
    await expect(page).toHaveURL(/\/events\//);
    const map = page.getByRole("table", { name: "A bölümünün yer haritası" });
    await expect(map).toBeVisible();
    await expect(map.getByRole("button")).toHaveCount(6);
    const first = map.getByRole("button", { name: /^Sıra 1, yer 1, boş, .*750,00/ });
    await first.focus();
    await page.keyboard.press("ArrowRight");
    await expect(map.getByRole("button", { name: /^Sıra 1, yer 2, / })).toBeFocused();
    await page.keyboard.press("ArrowDown");
    await expect(map.getByRole("button", { name: /^Sıra 2, yer 2, / })).toBeFocused();
    await page.keyboard.press("Space");
    await expect(map.getByRole("button", { name: /^Sıra 2, yer 2, / })).toHaveAttribute("aria-pressed", "true");
    await expect(page.getByTestId("selection")).toHaveText("Seçilen yerler: 1 / 10");

    const results = await new AxeBuilder({ page }).analyze();
    expect(results.violations).toEqual([]);
  });
});
