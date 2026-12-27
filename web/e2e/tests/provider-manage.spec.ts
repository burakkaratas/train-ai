import AxeBuilder from "@axe-core/playwright";
import { expect, type Page, test } from "@playwright/test";
import { login } from "./keycloak.ts";
import { Seed } from "./seed.ts";

/** `datetime-local` değeri: `days` gün sonra, yerel saat. */
function localInput(days: number, time: string): string {
  const date = new Date(Date.now() + days * 24 * 60 * 60_000);
  const pad = (n: number) => String(n).padStart(2, "0");
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}T${time}`;
}

async function expectNoViolations(page: Page) {
  const result = await new AxeBuilder({ page }).analyze();
  expect(result.violations).toEqual([]);
}

test.describe("sağlayıcı paneli: yönetim ve kapsam (ADR-0098)", () => {
  test("kaynak tanımla, taslak aç, yayınla, ertele, iptal et", async ({ page }) => {
    const stamp = Date.now();
    await login(page, "orhan", "/provider/resources/new");
    await page.getByLabel("Ad", { exact: true }).fill(`Salon ${stamp}`);
    await page.getByRole("button", { name: "Yer seçimli bölüm ekle" }).click();
    await page.getByLabel("Bölüm kodu").fill("A");
    await page.getByRole("button", { name: "Adetli bölüm ekle" }).click();
    await page.getByLabel("Bölüm kodu").nth(1).fill("SAHA");
    await page.getByRole("button", { name: "Zaman aralığıyla kiralama ekle" }).click();
    await page.getByLabel(/^Saatlik ücret/).fill("400");
    await expectNoViolations(page);
    await page.getByRole("button", { name: "Kaynağı tanımla" }).click();
    await expect(page.getByRole("heading", { name: `Salon ${stamp}` })).toBeVisible();

    await page.goto("/provider/events/new");
    await page.getByLabel("Ad", { exact: true }).fill(`Konser ${stamp}`);
    await page.getByLabel("Kaynak", { exact: true }).selectOption({ label: `Salon ${stamp}` });
    await page.getByLabel(/^Başlangıç/).fill(localInput(10, "20:00"));
    await page.getByLabel(/^Bitiş/).fill(localInput(10, "22:00"));
    await page.getByLabel(/^A bölümünün fiyatı/).fill("750");
    await page.getByLabel(/^SAHA bölümünün fiyatı/).fill("300");
    await page.getByRole("button", { name: "Taslağı kaydet" }).click();
    const status = page.getByTestId("event-status");
    await expect(status).toHaveText("Taslak");

    // Taslak yalnızca sahibinin listesinde, en üstte.
    await page.getByRole("link", { name: "Etkinlikler", exact: true }).click();
    await expect(page.getByRole("list", { name: "Etkinlikler" }).getByRole("listitem").first()).toContainText(
      `Konser ${stamp}`,
    );
    await page.getByRole("link", { name: `Konser ${stamp}` }).click();

    await page.getByRole("button", { name: "Yayınla" }).click();
    await expect(status).toHaveText("Yayında");
    await expectNoViolations(page);

    await page.getByLabel(/^Yeni başlangıç/).fill(localInput(11, "18:30"));
    await page.getByRole("button", { name: "Ertele" }).click();
    await expect(page.getByTestId("event-when")).toContainText("18:30");

    // Onay penceresi: ilk odak "Vazgeç"te, Escape kapatır, hiçbir şey olmaz.
    await page.getByRole("button", { name: "Etkinliği iptal et" }).click();
    const dialog = page.getByRole("dialog");
    await expect(dialog).toContainText("ücretleri iade edilir");
    await expect(dialog.getByRole("button", { name: "Vazgeç" })).toBeFocused();
    await expectNoViolations(page);
    await page.keyboard.press("Escape");
    await expect(dialog).toBeHidden();
    await expect(status).toHaveText("Yayında");
    await page.getByRole("button", { name: "Etkinliği iptal et" }).click();
    await dialog.getByRole("button", { name: "İptal et ve iadeleri başlat" }).click();
    await expect(status).toHaveText("İptal edildi");
  });

  test("iki sağlayıcı birbirinin etkinliğini, kaynağını ve raporunu göremez", async ({ page, browser }) => {
    const stamp = Date.now();
    await login(page, "orhan", "/provider/");
    const seed = await Seed.forLoggedIn(page);
    const hall = await seed.hall(`Orhan Salon ${stamp}`);
    const event = await seed.publishedEvent(`Orhan Konser ${stamp}`, hall);
    await page.goto("/provider/events");
    await expect(page.getByRole("link", { name: `Orhan Konser ${stamp}` })).toBeVisible();

    const other = await browser.newContext();
    const zeynep = await other.newPage();
    await login(zeynep, "zeynep", "/provider/events");
    const rivalSeed = await Seed.forLoggedIn(zeynep);
    await rivalSeed.hall(`Zeynep Salon ${stamp}`);
    await zeynep.goto("/provider/resources");
    await expect(zeynep.getByRole("link", { name: `Zeynep Salon ${stamp}` })).toBeVisible();
    await expect(zeynep.getByRole("link", { name: `Orhan Salon ${stamp}` })).toHaveCount(0);
    await zeynep.goto("/provider/events");
    await expect(zeynep.getByRole("link", { name: "Yeni etkinlik" })).toBeVisible();
    await expect(zeynep.getByText("Yükleniyor…")).toHaveCount(0);
    await expect(zeynep.getByRole("link", { name: `Orhan Konser ${stamp}` })).toHaveCount(0);

    // Adresi bilse de: komut 403 (sahiplik sunucuda), rapor 404 (kapsamda yok), başka sağlayıcının kapsamı 403.
    await zeynep.goto(`/provider/events/${event}`);
    await zeynep.getByRole("button", { name: "Etkinliği iptal et" }).click();
    await zeynep.getByRole("button", { name: "İptal et ve iadeleri başlat" }).click();
    await expect(zeynep.getByTestId("problem")).toHaveAttribute("data-error-code", "INV-BUS-0004");
    const occupancy = await zeynep.request.get(`/api/v1/reports/occupancy/events/${event}`);
    expect(occupancy.status()).toBe(404);
    const orhanId = ((await (await page.request.get(`/api/v1/events/${event}`)).json()) as { providerId: string })
      .providerId;
    const revenue = await zeynep.request.get(
      `/api/v1/reports/revenue?from=2026-12-01&to=2026-12-31&providerId=${orhanId}`,
    );
    expect(revenue.status()).toBe(403);
    expect(((await revenue.json()) as { errorCode: string }).errorCode).toBe("RPT-BUS-0001");
    await other.close();
  });

  test("raporlar: dönem değişir, asOf görünür, erişilebilirlik ihlali yok (axe)", async ({ page }) => {
    await login(page, "orhan", "/provider/");
    await expect(page.getByTestId("funnel")).toBeVisible();
    await expect(page.getByTestId("occupancy")).toBeVisible();
    await expect(page.getByTestId("as-of").first()).toContainText(/UTC itibarıyla|henüz veri gelmedi/);
    await expectNoViolations(page);
    await page.getByRole("link", { name: "Son 7 gün" }).click();
    await expect(page).toHaveURL(/\/provider\/?\?days=7$/);
    await expect(page.getByRole("link", { name: "Son 7 gün" })).toHaveAttribute("aria-current", "page");
    await expect(page.getByRole("link", { name: "Son 30 gün" })).not.toHaveAttribute("aria-current");
  });
});
