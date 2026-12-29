import { expect, type Page, test } from "@playwright/test";

const MAILPIT = process.env.MAILPIT_URL ?? "http://localhost:8025";
const PASSWORD = "uzun-bir-sifre-1";

/** Adrese gelen son e-postadaki bağlantı; e-posta gelene kadar bekler. */
async function linkMailedTo(page: Page, address: string): Promise<string> {
  let link = "";
  await expect
    .poll(
      async () => {
        const found = await page.request.get(`${MAILPIT}/api/v1/search`, { params: { query: `to:"${address}"` } });
        const [message] = (await found.json()).messages;
        if (!message) {
          return "";
        }
        const text: string = (await (await page.request.get(`${MAILPIT}/api/v1/message/${message.ID}`)).json()).Text;
        link = text.match(/https?:\/\/\S+/)?.[0] ?? "";
        return link;
      },
      { timeout: 20_000 },
    )
    .not.toBe("");
  return link;
}

test("kayıt: e-posta doğrulanır, şifre belirlenir, müşteri olarak girilir (ADR-0102)", async ({ page }) => {
  const email = `deniz-${Date.now()}@example.test`;
  await page.goto("/");
  await page.getByRole("link", { name: /kayıt|kaydol|register/i }).click();
  await page.locator("#email").fill(email);
  await page.locator("#firstName").fill("Deniz");
  await page.locator("#lastName").fill("Er");
  await page.locator("#kc-register-form").locator("[type=submit]").click();

  await page.goto(await linkMailedTo(page, email));
  await page.locator("#password-new").fill(PASSWORD);
  await page.locator("#password-confirm").fill(PASSWORD);
  await page.locator("[type=submit]").first().click();

  // CUSTOMER rolü varsayılan rolden gelir: müşteri uygulaması açılır ve rezervasyonları okuyabilir (rol yoksa 403).
  await expect(page.getByTestId("user-name")).toHaveText("Deniz Er");
  expect((await page.request.get("/api/v1/bookings?limit=1")).status()).toBe(200);
});
