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
