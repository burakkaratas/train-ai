import AxeBuilder from "@axe-core/playwright";
import { expect, type Page, test } from "@playwright/test";
import { login } from "./keycloak.ts";
import { Seed } from "./seed.ts";

/** Sonucu saga yazar (Kafka, dört servis): soğuk başlangıçta birkaç saniye sürebilir. */
const SAGA = { timeout: 30_000 };

const detail = (page: Page) => page.getByTestId("booking-detail");
const pay = (page: Page) => page.getByRole("button", { name: /öde$/ });

async function expectStatus(page: Page, status: string) {
  await expect(detail(page)).toHaveAttribute("data-status", status, SAGA);
}

async function expectNoViolations(page: Page) {
  const { violations } = await new AxeBuilder({ page }).analyze();
  expect(violations.map(({ id, nodes }) => ({ id, nodes: nodes.map((node) => node.html) }))).toEqual([]);
}

/** Yeni etkinlikte 1. sıranın 1. yerini tutar ve ödeme sayfasına geçer. */
async function holdAndCheckout(page: Page, name: string): Promise<string> {
  const seed = await Seed.forLoggedIn(page);
  const stamp = Date.now();
  const event = await seed.publishedEvent(`${name} ${stamp}`, await seed.hall(`Salon ${stamp}`));
  await page.goto(`/events/${event}`);
  await page.getByRole("button", { name: /^Sıra 1, yer 1, boş/ }).click();
  await page.getByRole("button", { name: "Tut" }).click();
  await page.getByRole("button", { name: "Ödemeye geç" }).click();
  await expect(page).toHaveURL(/\/bookings\/[0-9a-f-]{36}$/);
  await expect(detail(page)).toContainText("Bölüm A, sıra 1: 1");
  return event;
}

test.describe("ödeme, rezervasyon durumu ve iptal (ADR-0099)", () => {
  test("ret, onay, Rezervasyonlarım, iptal ve iade", async ({ page, browser }) => {
    test.setTimeout(120_000);
    await login(page, "orhan");
    const event = await holdAndCheckout(page, "Ödeme");
    await expect(page.getByRole("timer")).toHaveText(/Süre: \d\d:\d\d/);
    await expectNoViolations(page);

    // Ret: nedeni görünür, yer süre dolana kadar müşteride kalır; başkası alamaz.
    await page.getByLabel("Reddedilen kart").check();
    await pay(page).click();
    await expect(page.getByTestId("payment-failure")).toHaveAttribute("data-reason", "CARD_DECLINED", SAGA);
    const other = await browser.newContext();
    const rival = await other.newPage();
    await login(rival, "ayse");
    await rival.goto(`/events/${event}`);
    await expect(rival.getByRole("button", { name: /^Sıra 1, yer 1, tutulmuş/ })).toBeVisible();

    // Onay: sayfa beklerken yenilense de sonuç gelir.
    await page.getByLabel("Onaylanan kart").check();
    await pay(page).click();
    await expect(detail(page)).toHaveAttribute("data-status", /PAYING|CONFIRMED/);
    await page.reload();
    await expectStatus(page, "CONFIRMED");
    const id = page.url().split("/").at(-1);

    await page.getByRole("link", { name: "Rezervasyonlarım", exact: true }).click();
    const row = page.locator(`[data-booking-id="${id}"]`);
    await expect(page.getByTestId("booking").first()).toHaveAttribute("data-booking-id", id ?? "");
    await expect(row).toContainText("Onaylandı");
    await expect(row).toContainText("Bölüm A, sıra 1: 1");
    await expectNoViolations(page);

    await row.getByRole("link").click();
    await page.getByRole("button", { name: "Rezervasyonu iptal et" }).click();
    await expect(page.getByRole("button", { name: "Vazgeç" })).toBeFocused();
    await page.getByRole("button", { name: "İptal et ve iade al" }).click();
    await expectStatus(page, "CANCELLED");
    await expect(page.getByTestId("booking-status")).toContainText("ödemen iade edildi");

    await rival.reload();
    await expect(rival.getByRole("button", { name: /^Sıra 1, yer 1, boş/ })).toBeVisible();
    await other.close();
  });

  test("yanıt yolda kaybolur: aynı anahtarla yeniden denenir, ikinci ödeme açılmaz", async ({ page }) => {
    await login(page, "orhan");
    await holdAndCheckout(page, "Kopan");
    const keys: (string | undefined)[] = [];
    await page.route("**/payment", async (route) => {
      keys.push(route.request().headers()["idempotency-key"]);
      if (keys.length === 1) {
        // Sunucu isteği işledi, yanıt tarayıcıya ulaşmadı.
        expect((await route.fetch()).status()).toBe(202);
        await route.abort("connectionreset");
      } else {
        await route.continue();
      }
    });
    const replay = page.waitForResponse((response) => response.url().endsWith("/payment"));
    await pay(page).click();

    const response = await replay;
    expect(response.status()).toBe(202);
    expect(response.headers()["idempotent-replayed"]).toBe("true");
    expect(keys).toHaveLength(2);
    expect(keys[1]).toBe(keys[0]);
    await expectStatus(page, "CONFIRMED");
  });

  test("çevrimdışı: istek bekler, bağlanınca bir kez gider", async ({ page, context }) => {
    await login(page, "orhan");
    await holdAndCheckout(page, "Çevrimdışı");
    let sent = 0;
    page.on("request", (request) => {
      sent += request.url().endsWith("/payment") ? 1 : 0;
    });
    await context.setOffline(true);
    await pay(page).click();
    await expect(page.getByTestId("offline")).toBeVisible();
    expect(sent).toBe(0);
    await context.setOffline(false);
    await expectStatus(page, "CONFIRMED");
    expect(sent).toBe(1);
  });
});
