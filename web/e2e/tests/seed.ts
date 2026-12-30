import { expect, type Page } from "@playwright/test";

/**
 * Tarayıcı testlerinin verisi web-bff üzerinden, giriş yapmış sağlayıcının oturumuyla (orhan: CUSTOMER+PROVIDER) ekilir:
 * `page.request` sayfanın çerezlerini paylaşır; CSRF belirteci XSRF-TOKEN çerezinden okunup X-XSRF-TOKEN başlığına yazılır
 * (ADR-0095). Böylece testin gateway'e ya da Keycloak'a ayrı bir yolu olmaz, kullanıcının gördüğü yoldan gider.
 */
export class Seed {
  private readonly page: Page;
  private readonly csrf: string;

  private constructor(page: Page, csrf: string) {
    this.page = page;
    this.csrf = csrf;
  }

  static async forLoggedIn(page: Page): Promise<Seed> {
    const cookies = await page.context().cookies(page.url());
    const token = cookies.find((cookie) => cookie.name === "XSRF-TOKEN")?.value;
    expect(token, "XSRF-TOKEN çerezi").toBeTruthy();
    return new Seed(page, decodeURIComponent(token ?? ""));
  }

  private async post<T>(path: string, data: unknown): Promise<T> {
    const response = await this.page.request.post(path, { data, headers: { "X-XSRF-TOKEN": this.csrf } });
    expect(response.status(), `${path} → ${await response.text()}`).toBeLessThan(300);
    const text = await response.text();
    return (text ? JSON.parse(text) : undefined) as T;
  }

  /** Salon: A bölümü 2 sıra × 3 yer (yer seçimli), SAHA ayakta 20 kişi (adetli). */
  async hall(name: string): Promise<string> {
    const created = await this.post<{ id: string }>("/api/v1/resources", {
      name,
      sections: [
        {
          code: "A",
          rows: [
            { label: "1", slots: 3 },
            { label: "2", slots: 3 },
          ],
        },
        { code: "SAHA", capacity: 20 },
      ],
    });
    return created.id;
  }

  /** Toplantı odası: saatlik 400 TRY, 30 dakikalık adımlar, en az 60 en çok 480 dakika. */
  async room(name: string): Promise<string> {
    const created = await this.post<{ id: string }>("/api/v1/resources", {
      name,
      turnoverMinutes: 0,
      rental: { hourlyPrice: { amount: 400, currency: "TRY" }, incrementMinutes: 30, minMinutes: 60, maxMinutes: 480 },
    });
    return created.id;
  }

  /** Aylık 150 TRY'lik, %10 indirimli açık plan. */
  async plan(name: string): Promise<string> {
    const created = await this.post<{ id: string }>("/api/v1/plans", {
      name,
      terms: { amount: 150, currency: "TRY", periodMonths: 1, discountPercent: 10 },
    });
    return created.id;
  }

  /** Beş gün sonra başlayan, yayımlanmış etkinlik: A 750 TRY, SAHA 300 TRY. */
  async publishedEvent(name: string, resourceId: string): Promise<string> {
    const startsAt = new Date(Date.now() + 5 * 24 * 60 * 60_000);
    startsAt.setMilliseconds(0);
    const created = await this.post<{ id: string }>("/api/v1/events", {
      name,
      resourceId,
      startsAt: startsAt.toISOString(),
      endsAt: new Date(startsAt.getTime() + 2 * 60 * 60_000).toISOString(),
      prices: [
        { section: "A", amount: 750, currency: "TRY" },
        { section: "SAHA", amount: 300, currency: "TRY" },
      ],
    });
    await this.post(`/api/v1/events/${created.id}/publish`, {});
    return created.id;
  }
}

/** Yerel saat dilimine göre `YYYY-MM-DD`; tarayıcı ve test aynı makinede koşar, aynı günü görür. */
export function localDay(date: Date): string {
  const pad = (n: number) => String(n).padStart(2, "0");
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}`;
}
