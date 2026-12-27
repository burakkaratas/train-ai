import { type BrowserContext, expect, type Page, test } from "@playwright/test";
import { login } from "./keycloak.ts";
import { localDay, Seed } from "./seed.ts";

/** İkinci tarayıcı: ayrı bağlam, ayrı çerez kavanozu, başka müşteri (ayse). */
async function secondCustomer(context: BrowserContext): Promise<Page> {
  const page = await context.newPage();
  await login(page, "ayse");
  return page;
}

test.describe("tutma: üç ayırma türü ve yarış (ADR-0097)", () => {
  test("iki tarayıcı aynı yeri ister: biri tutar, diğeri uyarı görür ve harita tazelenir", async ({
    page,
    browser,
  }) => {
    await login(page, "orhan");
    const seed = await Seed.forLoggedIn(page);
    const stamp = Date.now();
    const event = await seed.publishedEvent(`Yarış ${stamp}`, await seed.hall(`Salon ${stamp}`));

    const other = await browser.newContext();
    const rival = await secondCustomer(other);
    for (const p of [page, rival]) {
      await p.goto(`/events/${event}`);
      await expect(p.getByRole("table", { name: "A bölümünün yer haritası" })).toBeVisible();
      await p.getByRole("button", { name: /^Sıra 1, yer 1, boş/ }).click();
      await expect(p.getByTestId("selection")).toHaveText("Seçilen yerler: 1 / 10");
    }

    await Promise.all([
      page.getByRole("button", { name: "Tut" }).click(),
      rival.getByRole("button", { name: "Tut" }).click(),
    ]);

    // Tam olarak biri kazanır (INV-BUS-0011, ADR-0032: slot kilidi); kaybeden sunucunun ayrıntısını ve tazelenen haritayı görür.
    const outcomes = await Promise.all(
      [page, rival].map(async (p) => {
        const summary = p.getByTestId("hold-summary");
        const problem = p.getByTestId("problem");
        await expect(summary.or(problem)).toBeVisible();
        return (await summary.isVisible()) ? "won" : "lost";
      }),
    );
    // sort() yerinde sıralar: kazananı sıralamadan ÖNCE oku (ilk CI koşusunda kaybeden diye kazanana bakıldı).
    const [pageOutcome] = outcomes;
    expect([...outcomes].sort()).toEqual(["lost", "won"]);
    const loser = pageOutcome === "lost" ? page : rival;
    const winner = loser === page ? rival : page;
    await expect(loser.getByTestId("problem")).toHaveAttribute("data-error-code", "INV-BUS-0011");
    await expect(loser.getByTestId("problem")).toContainText("Seçimin tazelendi:");
    await expect(loser.getByRole("button", { name: /^Sıra 1, yer 1, tutulmuş/ })).toHaveAttribute(
      "aria-disabled",
      "true",
    );
    await expect(loser.getByTestId("selection")).toHaveText("Henüz yer seçmedin.");
    await expect(winner.getByTestId("hold-summary")).toContainText("1 yer");
    await expect(winner.getByTestId("hold-summary")).toContainText(/Süre: \d\d:\d\d/);

    // Kazanan bırakınca kaybedenin haritası yeniden boşalır (yenileme).
    await winner.getByRole("button", { name: "Bırak" }).click();
    await expect(winner.getByTestId("hold-summary")).toHaveCount(0);
    await loser.reload();
    await expect(loser.getByRole("button", { name: /^Sıra 1, yer 1, boş/ })).toBeVisible();
    await other.close();
  });

  test("adetli bölüm: kalan yer ve adet tutma", async ({ page }) => {
    await login(page, "orhan");
    const seed = await Seed.forLoggedIn(page);
    const stamp = Date.now();
    const event = await seed.publishedEvent(`Adet ${stamp}`, await seed.hall(`Salon ${stamp}`));

    await page.goto(`/events/${event}?section=SAHA`);
    await expect(page.getByTestId("remaining")).toHaveText("Kalan yer: 20 / 20");
    await page.getByRole("button", { name: "Artır" }).click();
    await page.getByRole("button", { name: "Artır" }).click();
    await expect(page.getByLabel("Adet")).toHaveValue("3");
    await page.getByRole("button", { name: "Tut" }).click();
    await expect(page.getByTestId("hold-summary")).toContainText("3 adet, SAHA bölümü");
    await expect(page.getByTestId("hold-summary")).toContainText(/900,00/);
    await expect(page.getByTestId("remaining")).toHaveText("Kalan yer: 17 / 20");
  });

  test("zaman aralığı: adımlara hizalı tutma; çakışan ikinci istek 409 ve program tazelenir", async ({
    page,
    browser,
  }) => {
    await login(page, "orhan");
    const seed = await Seed.forLoggedIn(page);
    const stamp = Date.now();
    const room = await seed.room(`Oda ${stamp}`);
    const day = localDay(new Date(Date.now() + 2 * 24 * 60 * 60_000));
    const cell = (p: Page, time: string) => p.getByRole("button", { name: new RegExp(`^${time} – `) });

    await page.goto(`/resources/${room}?day=${day}`);
    const grid = page.getByRole("table", { name: /zaman aralıkları/ });
    await expect(grid.getByRole("button")).toHaveCount(48);
    await cell(page, "10:00").click();
    await expect(page.getByTestId("range-status")).toContainText("Başlangıç 10:00; bitişi seç.");
    await cell(page, "11:30").click();
    await expect(page.getByTestId("range-status")).toContainText(/10:00 – 12:00 \(120 dk\), .*800,00/);
    await page.getByRole("button", { name: "Tut" }).click();
    await expect(page.getByTestId("hold-summary")).toContainText("10:00 – 12:00");
    await expect(page.getByTestId("hold-summary")).toContainText(/800,00/);
    await expect(cell(page, "10:00")).toHaveAttribute("aria-disabled", "true");

    // Başka müşteri, eski (tutmadan önce yüklenmiş) programla aynı aralığı kesen bir istek atar.
    const other = await browser.newContext();
    const rival = await secondCustomer(other);
    await rival.goto(`/resources/${room}?day=${day}`);
    await expect(cell(rival, "11:00")).toHaveAttribute("aria-disabled", "true");
    await cell(rival, "12:00").click();
    await cell(rival, "13:30").click();
    await expect(rival.getByTestId("range-status")).toContainText(/12:00 – 14:00/);
    // Tutma anında kazanan hâlâ 10:00–12:00'yi tutuyor; 12:00 başlangıcı serbest, istek geçer.
    await rival.getByRole("button", { name: "Tut" }).click();
    await expect(rival.getByTestId("hold-summary")).toContainText("12:00 – 14:00");

    // İlk müşteri, programı tazelenmeden 12:30–13:30 isterse sunucu 409 (INV-BUS-0013) döner, program tazelenir.
    await cell(page, "12:30").click();
    await cell(page, "13:00").click();
    await expect(page.getByTestId("range-status")).toContainText(/12:30 – 13:30/);
    await page.getByRole("button", { name: "Tut" }).click();
    await expect(page.getByTestId("problem")).toHaveAttribute("data-error-code", "INV-BUS-0013");
    await expect(page.getByTestId("problem")).toContainText("Program tazelendi:");
    await expect(cell(page, "12:30")).toHaveAttribute("aria-disabled", "true");
    await other.close();
  });
});
