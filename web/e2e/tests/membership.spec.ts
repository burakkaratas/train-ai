import { expect, type Page, test } from "@playwright/test";
import { expectAccessible } from "./accessible.ts";
import { login, registerCustomer } from "./keycloak.ts";
import { Seed } from "./seed.ts";

/** Ücretin sonucu ve üyeliğin kopyaları Kafka'dan gelir: soğuk başlangıçta birkaç saniye sürebilir. */
const EVENTS = { timeout: 30_000 };

const membership = (page: Page) => page.getByTestId("membership-detail");

test("üyelik: plan aç, üye ol, indirimle tut, iptal et; öbür sağlayıcı görmez (ADR-0107)", async ({
  page,
  browser,
}) => {
  test.setTimeout(240_000);
  const stamp = Date.now();
  const name = `Altın ${stamp}`;

  // Sağlayıcı: plan açar, koşulunu yeni sürümle değiştirir.
  await login(page, "orhan", "/provider/plans/new");
  await page.getByLabel("Ad", { exact: true }).fill(name);
  await page.getByLabel(/^Ücret/).fill("150");
  await page.getByLabel(/^İndirim/).fill("10");
  await expectAccessible(page);
  await page.getByRole("button", { name: "Planı aç" }).click();
  await expect(page.getByTestId("plan-terms")).toContainText("Sürüm 1: ₺150,00 / 1 ay");
  await expect(page.getByText("Bu planın üyesi yok.")).toBeVisible();
  await page.getByLabel(/^İndirim/).fill("20");
  await page.getByRole("button", { name: "Sürümü yayınla" }).click();
  await expect(page.getByTestId("plan-terms")).toContainText("Sürüm 2");
  await expectAccessible(page);
  const planUrl = new URL(page.url()).pathname;
  const planId = planUrl.split("/").at(-1);
  const seed = await Seed.forLoggedIn(page);
  const event = await seed.publishedEvent(`Üye ${stamp}`, await seed.hall(`Salon ${stamp}`));

  // Müşteri: yeni kayıt (iptal edilen üyelik dönem sonuna kadar açık kalır, tohum kullanıcı ikinci koşuda üye olamazdı).
  const customers = await browser.newContext();
  const member = await customers.newPage();
  await registerCustomer(member, "Deniz", "Üye");
  await member.goto(`/events/${event}`);
  await member.getByRole("link", { name: "Bu sağlayıcının üyelik planları" }).click();
  await member.getByRole("link", { name }).click();
  await expect(member.getByTestId("plan-detail")).toContainText("Rezervasyonlarda %20 indirim");
  await expectAccessible(member);

  await member.getByLabel("Bakiyesi yetersiz kart").check();
  await member.getByRole("button", { name: /öde ve üye ol$/ }).click();
  await expect(member.getByTestId("payment-failure")).toHaveAttribute("data-reason", "INSUFFICIENT_FUNDS", EVENTS);
  await member.getByLabel("Onaylanan kart").check();
  await member.getByRole("button", { name: /öde$/ }).click();
  await expect(membership(member)).toHaveAttribute("data-status", "ACTIVE", EVENTS);
  await expect(member.getByTestId("membership-status")).toContainText("yenilenir");
  await expectAccessible(member);
  const membershipId = member.url().split("/").at(-1) ?? "";

  // İndirim inventory'nin kopyasından gelir (ADR-0105): gelene kadar tutma bırakılıp yinelenir.
  await member.goto(`/events/${event}?section=SAHA`);
  const summary = member.getByTestId("hold-summary");
  await expect(async () => {
    await member.getByRole("button", { name: "Tut", exact: true }).click();
    await expect(summary).toBeVisible();
    if ((await member.getByTestId("hold-discount").count()) === 0) {
      await summary.getByRole("button", { name: "Bırak" }).click();
      await expect(summary).toBeHidden();
    }
    await expect(member.getByTestId("hold-discount")).toHaveText("Üyelik indirimi: −₺60,00", { timeout: 1000 });
  }).toPass(EVENTS);
  await expect(summary).toContainText("Toplam: ₺240,00");
  await expectAccessible(member);

  await member.getByRole("link", { name: "Üyeliklerim", exact: true }).click();
  await member.locator(`[data-membership-id="${membershipId}"]`).getByRole("link", { name }).click();
  await member.getByRole("button", { name: "Üyeliği iptal et" }).click();
  await expect(member.getByRole("button", { name: "Vazgeç" })).toBeFocused();
  await member.getByRole("button", { name: "Üyeliği bitir" }).click();
  await expect(member.getByTestId("membership-status")).toContainText("yenilenmez");
  await expect(membership(member)).toHaveAttribute("data-status", "ACTIVE");
  await customers.close();

  // Sağlayıcı üyeyi numarasıyla görür, kim olduğunu görmez; rapor üyeyi ve ücretini sayar.
  await page.goto(planUrl);
  const row = page.locator(`[data-member-id="${membershipId}"]`);
  await expect(row).toContainText("dönem sonunda ayrılıyor");
  await expect(page.getByTestId("members")).not.toContainText("Deniz");
  const report = page.getByTestId("memberships");
  await expect(async () => {
    await page.goto("/provider/");
    await expect(report.getByRole("row", { name: new RegExp(`${name} 1 \\+1 / −0`) })).toBeVisible({ timeout: 5000 });
    // Rapor önbellekte 30 saniye kalır (ADR-0085): az önce okunmuş eski sayfa o kadar daha döner.
  }).toPass({ timeout: 75_000 });
  await expect(report.getByTestId("plan-revenue-TRY")).toContainText("dahil değil");
  await expectAccessible(page);

  // Öbür sağlayıcı: listesinde yok, adresini bilse de üyeler 404; raporu kendi kapsamı.
  const others = await browser.newContext();
  const zeynep = await others.newPage();
  await login(zeynep, "zeynep", "/provider/plans");
  await expect(zeynep.getByRole("link", { name: "Yeni plan" })).toBeVisible();
  await expect(zeynep.getByText("Yükleniyor…")).toHaveCount(0);
  await expect(zeynep.getByRole("link", { name })).toHaveCount(0);
  await zeynep.goto(planUrl);
  await expect(zeynep.getByTestId("members").getByTestId("problem")).toHaveAttribute("data-error-code", "MBR-BUS-0001");
  await expect(zeynep.getByTestId("member")).toHaveCount(0);
  const day = (offset: number) => new Date(Date.now() + offset * 24 * 60 * 60_000).toISOString().slice(0, 10);
  const counts = await zeynep.request.get(`/api/v1/reports/memberships?from=${day(-1)}&to=${day(1)}`);
  expect(counts.status()).toBe(200);
  expect(await counts.text()).not.toContain(planId);
  await others.close();

  // Kapatılan plan listeden düşer: ortamda her koşudan bir açık plan kalmaz.
  await page.goto(planUrl);
  await page.getByRole("button", { name: "Planı kapat" }).click();
  await page.getByRole("dialog").getByRole("button", { name: "Planı kapat" }).click();
  await expect(page.getByTestId("plan-status")).toContainText("Kapatıldı");
});
