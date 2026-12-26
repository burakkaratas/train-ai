import { expect, type Page } from "@playwright/test";

/** Realm'deki test kullanıcıları (infra/keycloak/reservation-realm.json); parola hepsinde `test`. */
export const USERS = {
  ayse: { name: "Ayşe Yılmaz", roles: ["CUSTOMER"] },
  john: { name: "John Smith", roles: ["CUSTOMER"] },
  orhan: { name: "Orhan Demir", roles: ["CUSTOMER", "PROVIDER"] },
  ada: { name: "Ada Aydın", roles: ["ADMIN", "CUSTOMER", "PROVIDER"] },
} as const;

/** Uygulamanın yolunu açar: web-bff Keycloak'a yönlendirir, form doldurulur, Keycloak uygulamaya döner. */
export async function login(page: Page, username: keyof typeof USERS, path = "/") {
  await page.goto(path);
  await expect(page).toHaveURL(/\/realms\/reservation\/protocol\/openid-connect\/auth/);
  await page.getByLabel(/kullanıcı adı|username/i).fill(username);
  await page.getByLabel(/^(parola|şifre|password)$/i).fill("test");
  await page.getByRole("button", { name: /giriş|sign in/i }).click();
  await expect(page).not.toHaveURL(/openid-connect/);
}
