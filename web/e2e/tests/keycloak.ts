import { expect, type Page } from "@playwright/test";

/** Realm'deki test kullanıcıları (infra/keycloak/reservation-realm.json); parola hepsinde `test`. */
export const USERS = {
  ayse: { name: "Ayşe Yılmaz", roles: ["CUSTOMER"] },
  john: { name: "John Smith", roles: ["CUSTOMER"] },
  orhan: { name: "Orhan Demir", roles: ["CUSTOMER", "PROVIDER"] },
  zeynep: { name: "Zeynep Kaya", roles: ["CUSTOMER", "PROVIDER"] },
  ada: { name: "Ada Aydın", roles: ["ADMIN", "CUSTOMER", "PROVIDER"] },
} as const;

/** Giriş formunun ilk alanı. */
export const LOGIN_NAME = /kullanıcı adı|e-?posta|username|e-?mail/i;

/** Uygulamanın yolunu açar: web-bff Keycloak'a yönlendirir, form doldurulur, Keycloak uygulamaya döner. */
export async function login(page: Page, username: keyof typeof USERS, path = "/") {
  await page.goto(path);
  await expect(page).toHaveURL(/\/realms\/reservation\/protocol\/openid-connect\/auth/);
  // getByLabel düzenli ifadeyi etiketin ham metniyle ("\n Şifre\n ") eşler, çapalar tutmaz; erişilebilir ad kırpılmıştır.
  // Kayıtta e-posta kullanıcı adıdır (ADR-0102): alanın etiketi "E-posta"; tohum kullanıcılar adlarıyla da girer.
  await page.getByRole("textbox", { name: LOGIN_NAME }).fill(username);
  await page.getByRole("textbox", { name: /^(parola|şifre|password)$/i }).fill("test");
  await page.getByRole("button", { name: /giriş|sign in/i }).click();
  await expect(page).not.toHaveURL(/openid-connect/);
}

const MAILPIT = process.env.MAILPIT_URL ?? "http://localhost:8025";
export const PASSWORD = "uzun-bir-sifre-1";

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

/** Yeni müşteri: kayıt formu, e-postadaki bağlantı, şifre; sonunda uygulamada giriş yapılmış olur (ADR-0102). E-postasını döner. */
export async function registerCustomer(page: Page, firstName: string, lastName: string) {
  const email = `deniz-${Date.now()}@example.test`;
  await page.goto("/");
  await page.getByRole("link", { name: /kayıt|kaydol|register/i }).click();
  await page.locator("#email").fill(email);
  await page.locator("#firstName").fill(firstName);
  await page.locator("#lastName").fill(lastName);
  const register = page.locator("#kc-register-form").locator("[type=submit]");
  // Koşullar kabul edilmeden hesap açılmaz (ADR-0108): form hatayla geri gelir.
  await register.click();
  await expect(page.locator("#input-error-terms-accepted")).toBeVisible();
  await page.locator("#termsAccepted").check();
  await register.click();

  await page.goto(await linkMailedTo(page, email));
  await page.locator("#password-new").fill(PASSWORD);
  await page.locator("#password-confirm").fill(PASSWORD);
  await page.locator("[type=submit]").first().click();
  await expect(page.getByTestId("user-name")).toHaveText(`${firstName} ${lastName}`);
  return email;
}
