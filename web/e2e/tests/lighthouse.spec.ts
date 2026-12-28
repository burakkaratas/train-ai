import { chromium, expect, test } from "@playwright/test";
import lighthouse from "lighthouse";
import { login } from "./keycloak.ts";

const PORT = 9333;
const RUNS = 3;
/**
 * İlk ziyarette en büyük içeriğin görünmesi (ms); yavaş 4G ve 4 kat yavaş işlemci benzetimi, telefon ekranı. Eşik puana değil
 * LCP'ye: puanın üçte biri işlemci süresi (TBT), makineden makineye oynar; JS'in sıkıştırılmadan gittiği sürümü puan
 * ayıramadı, LCP ayırdı (2,6 s → 3,8 s; ADR-0100).
 */
const MAX_LCP_MS = 3_200;
/**
 * Web Vitals'ın "iyi" sınırı; en kötü koşuya bakılır. Kayma makinenin hızına değil yanıtların geliş sırasına bağlı: ortanca,
 * üç koşudan birinde görülen 0,34'ü gizlemişti.
 */
const MAX_CLS = 0.1;

/**
 * Lighthouse (ADR-0100), girişli sayfada: Playwright kalıcı profille girer, Lighthouse aynı tarayıcıya hata ayıklama
 * portundan bağlanır; çerezler kalsın diye depolama sıfırlanmaz. O ayar HTTP önbelleğini de bırakır, bu yüzden önbellek her
 * koşudan önce elle boşaltılır: ölçülen ilk ziyaret olmalı. LCP koşudan koşuya oynar: üç koşunun ortancası alınır.
 */
for (const [app, path] of [
  ["müşteri", "/"],
  ["sağlayıcı", "/provider/"],
] as const) {
  test(`Lighthouse: ${app}`, async ({ baseURL }, info) => {
    test.setTimeout(180_000);
    const context = await chromium.launchPersistentContext(info.outputPath("profile"), {
      baseURL,
      locale: "tr-TR",
      args: [`--remote-debugging-port=${PORT}`],
    });
    try {
      const page = await context.newPage();
      await login(page, "orhan");
      const browser = await context.newCDPSession(page);
      const runs = [];
      for (let run = 0; run < RUNS; run++) {
        await browser.send("Network.clearBrowserCache");
        const result = await lighthouse(new URL(path, baseURL).href, {
          port: PORT,
          disableStorageReset: true,
          onlyCategories: ["performance", "accessibility"],
          logLevel: "error",
        });
        expect(result?.lhr.runtimeError, "Lighthouse sayfayı ölçemedi").toBeUndefined();
        expect(new URL(result?.lhr.finalDisplayedUrl ?? "").pathname, "girişe düşmedi").toBe(path);
        const score = (id: string) => Math.round((result?.lhr.categories[id]?.score ?? 0) * 100);
        const value = (id: string) => result?.lhr.audits[id]?.numericValue ?? Number.NaN;
        runs.push({
          performance: score("performance"),
          accessibility: score("accessibility"),
          lcp: value("largest-contentful-paint"),
          tbt: value("total-blocking-time"),
          cls: value("cumulative-layout-shift"),
        });
      }
      runs.sort((a, b) => a.lcp - b.lcp);
      const median = runs[Math.floor(RUNS / 2)];
      const lines = runs.map(
        ({ performance, lcp, tbt, cls }) =>
          `puan ${performance}, LCP ${(lcp / 1000).toFixed(1)} s, TBT ${tbt.toFixed(0)} ms, CLS ${cls.toFixed(3)}`,
      );
      console.log(`Lighthouse ${app}: ${lines.join(" | ")}`);
      expect(median?.lcp, "ortanca LCP (ms)").toBeLessThanOrEqual(MAX_LCP_MS);
      expect(Math.max(...runs.map((run) => run.cls)), "en kötü CLS").toBeLessThanOrEqual(MAX_CLS);
      expect(median?.accessibility, "erişilebilirlik puanı").toBe(100);
    } finally {
      await context.close();
    }
  });
}
