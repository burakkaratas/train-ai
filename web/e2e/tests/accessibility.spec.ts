import { expect, type Page, test } from "@playwright/test";
import { expectAccessible, expectReflow, tabTo } from "./accessible.ts";
import { login } from "./keycloak.ts";
import { Seed } from "./seed.ts";

async function expectScreen(page: Page, path: string, title: string) {
  await page.goto(path);
  await expect(page, path).toHaveTitle(title);
  await expect(page.getByText("Yükleniyor…")).toHaveCount(0);
  await expectAccessible(page);
  await expectReflow(page);
}

test.describe("erişilebilirlik: WCAG 2.2 AA (ADR-0100)", () => {
  test("her ekran: başlık, axe, 320 px", async ({ page }) => {
    test.setTimeout(120_000);
    await login(page, "orhan");
    const seed = await Seed.forLoggedIn(page);
    const stamp = Date.now();
    const hall = await seed.hall(`Salon ${stamp}`);
    const room = await seed.room(`Oda ${stamp}`);
    const event = await seed.publishedEvent(`Konser ${stamp}`, hall);
    const plan = await seed.plan(`Plan ${stamp}`);

    await expectScreen(page, "/", "Keşfet · Rezervasyon");
    await expectScreen(page, `/events/${event}`, `Konser ${stamp} · Rezervasyon`);
    await expectScreen(page, `/events/${event}?section=SAHA`, `Konser ${stamp} · Rezervasyon`);
    await expectScreen(page, `/resources/${room}`, `Oda ${stamp} · Rezervasyon`);
    await expectScreen(page, "/bookings", "Rezervasyonlarım · Rezervasyon");

    await expectScreen(page, "/plans", "Üyelik planları · Rezervasyon");
    await expectScreen(page, `/plans/${plan}`, `Plan ${stamp} · Rezervasyon`);
    await expectScreen(page, "/memberships", "Üyeliklerim · Rezervasyon");
    await expectScreen(page, "/account", "Hesabım · Rezervasyon");

    await expectScreen(page, "/provider/", "Raporlar · Sağlayıcı paneli");
    await expectScreen(page, "/provider/events", "Etkinlikler · Sağlayıcı paneli");
    await expectScreen(page, "/provider/events/new", "Yeni etkinlik · Sağlayıcı paneli");
    await expectScreen(page, `/provider/events/${event}`, `Konser ${stamp} · Sağlayıcı paneli`);
    await expectScreen(page, "/provider/resources", "Kaynaklar · Sağlayıcı paneli");
    await expectScreen(page, "/provider/resources/new", "Yeni kaynak · Sağlayıcı paneli");
    await expectScreen(page, `/provider/resources/${hall}`, `Salon ${stamp} · Sağlayıcı paneli`);
    await expectScreen(page, "/provider/plans", "Üyelik planları · Sağlayıcı paneli");
    await expectScreen(page, "/provider/plans/new", "Yeni plan · Sağlayıcı paneli");
    await expectScreen(page, `/provider/plans/${plan}`, `Plan ${stamp} · Sağlayıcı paneli`);
    await page.getByRole("button", { name: "Planı kapat" }).click();
    await expectAccessible(page);
    await page.getByRole("dialog").getByRole("button", { name: "Planı kapat" }).click();
    await expect(page.getByTestId("plan-status")).toContainText("Kapatıldı");
  });

  test("yalnızca klavye: ara, yer seç, tut, öde, iptal et", async ({ page }) => {
    test.setTimeout(120_000);
    await login(page, "orhan");
    const seed = await Seed.forLoggedIn(page);
    const stamp = `k${Date.now()}`;
    await seed.publishedEvent(`Klavye ${stamp}`, await seed.hall(`Salon ${stamp}`));
    await page.goto("/");
    const main = page.getByRole("main");
    const detail = page.getByTestId("booking-detail");

    await tabTo(page, page.getByLabel("Ara"));
    await page.keyboard.type(stamp);
    await tabTo(page, page.getByTestId("event-card").getByRole("link", { name: "Aç" }));
    await page.keyboard.press("Enter");
    await expect(main).toBeFocused();

    const first = page.getByRole("button", { name: /^Sıra 1, yer 1, boş/ });
    await tabTo(page, first);
    await page.keyboard.press("Space");
    await expect(first).toHaveAttribute("aria-pressed", "true");
    await tabTo(page, page.getByRole("button", { name: "Tut" }));
    await page.keyboard.press("Enter");
    await tabTo(page, page.getByRole("button", { name: "Ödemeye geç" }));
    await page.keyboard.press("Enter");
    await expect(page).toHaveURL(/\/bookings\/[0-9a-f-]{36}$/);
    await expect(main).toBeFocused();

    await tabTo(page, page.getByRole("button", { name: /öde$/ }));
    await page.keyboard.press("Enter");
    await expect(detail).toHaveAttribute("data-status", "CONFIRMED", { timeout: 30_000 });
    await tabTo(page, page.getByRole("button", { name: "Rezervasyonu iptal et" }));
    await page.keyboard.press("Enter");
    await expect(page.getByRole("button", { name: "Vazgeç" })).toBeFocused();
    await tabTo(page, page.getByRole("button", { name: "İptal et ve iade al" }));
    await page.keyboard.press("Enter");
    await expect(detail).toHaveAttribute("data-status", "CANCELLED", { timeout: 30_000 });
  });
});
