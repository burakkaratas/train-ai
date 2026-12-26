import { expect, test } from "@playwright/test";
import { login, USERS } from "./keycloak.ts";

test.describe("giriş ve oturum (ADR-0095)", () => {
  test("girişsiz sayfa Keycloak'a gider, girişsiz /api/me 401 döner", async ({ page, request }) => {
    const api = await request.get("/api/me", { maxRedirects: 0 });
    expect(api.status()).toBe(401);
    expect(api.headers()["content-type"]).toContain("application/problem+json");

    await page.goto("/");
    await expect(page).toHaveURL(/openid-connect\/auth.*client_id=reservation-web-bff.*code_challenge_method=S256/);
  });

  test("girişten sonra ad görünür; token tarayıcıya inmez", async ({ page, context }) => {
    // Çerezler host başına tutulur, port bakılmaz: compose'da Keycloak (localhost:8180) ile uygulama (localhost:8088) aynı
    // çerez kavanozunu paylaşır. Keycloak'ın kendi SSO çerezleri (KEYCLOAK_IDENTITY imzalı bir token) uygulamanın değil;
    // yalnızca uygulamanın kökeninden Set-Cookie ile gelen çerezler incelenir (BrowserSession.appCookies ile aynı yaklaşım).
    const appOrigin = new URL(test.info().project.use.baseURL ?? "http://localhost:8088").origin;
    const appCookieNames = new Set<string>();
    page.on("response", (response) => {
      if (new URL(response.url()).origin !== appOrigin) return;
      for (const header of response.headers()["set-cookie"]?.split("\n") ?? []) {
        appCookieNames.add(header.slice(0, header.indexOf("=")));
      }
    });

    await login(page, "ayse");
    await expect(page.getByTestId("user-name")).toHaveText(USERS.ayse.name);

    // Çerezler: oturum HttpOnly ve SameSite=Lax; JavaScript onu okuyamaz. Hiçbir çerez JWT taşımaz.
    const cookies = (await context.cookies()).filter((cookie) => appCookieNames.has(cookie.name));
    expect(cookies.map((cookie) => cookie.name).sort(), "uygulamanın çerezleri").toEqual(["SESSION", "XSRF-TOKEN"]);
    const session = cookies.find((cookie) => cookie.name === "SESSION");
    expect(session, "SESSION çerezi").toBeDefined();
    expect(session?.httpOnly).toBe(true);
    expect(session?.sameSite).toBe("Lax");
    for (const cookie of cookies) {
      expect(cookie.value, `${cookie.name} bir JWT gibi görünüyor`).not.toMatch(/^eyJ/);
    }

    // Sayfanın JavaScript'inin görebildiği her şey: document.cookie ve depolar. Token yok, oturum kimliği yok.
    const visible = await page.evaluate(() => ({
      cookie: document.cookie,
      local: Object.keys(localStorage),
      session: Object.keys(sessionStorage),
    }));
    expect(visible.cookie).not.toContain("SESSION=");
    expect(visible.cookie).not.toMatch(/eyJ[\w-]+\.[\w-]+\.[\w-]+/);
    expect(visible.cookie).toContain("XSRF-TOKEN=");
    expect(visible.local).toEqual([]);
    expect(visible.session).toEqual([]);
  });

  test("dil kullanıcının Keycloak locale'inden", async ({ page }) => {
    await login(page, "john");
    await expect(page.getByText("Hello, John Smith")).toBeVisible();
    await expect(page.getByRole("button", { name: "Sign out" })).toBeVisible();
  });

  test("çıkış Keycloak oturumunu da kapatır", async ({ page }) => {
    await login(page, "ayse");
    await page.getByRole("button", { name: "Çıkış" }).click();
    // Keycloak'ın çıkış ucu uygulamanın köküne döner; kök girişsiz olduğu için yeniden Keycloak'ın formu açılır.
    await expect(page).toHaveURL(/openid-connect\/auth/);
    await expect(page.getByLabel(/kullanıcı adı|username/i)).toBeVisible();
  });
});
