import AxeBuilder from "@axe-core/playwright";
import { expect, type Locator, type Page } from "@playwright/test";

/** WCAG 2.2 AA'ya kadar her düzey ve axe'ın iyi uygulamaları. `wcag22aa` (hedef boyutu) axe'ın varsayılanında kapalıdır. */
const TAGS = ["wcag2a", "wcag2aa", "wcag21a", "wcag21aa", "wcag22aa", "best-practice"];

/**
 * Ekranda axe ihlali yok (ADR-0100). Hedef boyutunda axe'ın "gözden geçir" sonucu da ihlal sayılır: ok tuşlarıyla gezilen
 * ızgarada (tek düğme Tab sırasında) küçük düğmelere ihlal demez, kararı insana bırakır.
 */
export async function expectAccessible(page: Page) {
  const { violations, incomplete } = await new AxeBuilder({ page }).withTags(TAGS).analyze();
  expect
    .soft(
      [...violations, ...incomplete.filter(({ id }) => id === "target-size")].map(({ id, nodes }) => ({
        id,
        nodes: nodes.map((node) => node.html),
      })),
      page.url(),
    )
    .toEqual([]);
}

/** WCAG 1.4.10: 320 px genişlikte sayfa yana kaymaz (axe bunu ölçmez). Kendi içinde kayan tablo serbest. */
export async function expectReflow(page: Page) {
  const before = page.viewportSize();
  await page.setViewportSize({ width: 320, height: 640 });
  const { content, view } = await page.evaluate(() => ({
    content: document.documentElement.scrollWidth,
    view: document.documentElement.clientWidth,
  }));
  expect.soft(content, `320 px'te sayfa taşıyor: ${new URL(page.url()).pathname}`).toBeLessThanOrEqual(view);
  if (before) {
    await page.setViewportSize(before);
  }
}

/** Tab ile hedefe varır ve odağın göründüğünü denetler (WCAG 2.1.1, 2.4.7); fare ve `focus()` kullanılmaz. */
export async function tabTo(page: Page, target: Locator) {
  await expect(target).toBeEnabled();
  for (let presses = 0; presses < 60; presses++) {
    await page.keyboard.press("Tab");
    if (await target.evaluate((element) => element === document.activeElement)) {
      const { outline, shadow } = await target.evaluate((element) => {
        const style = getComputedStyle(element);
        return { outline: style.outlineStyle, shadow: style.boxShadow };
      });
      expect(outline !== "none" || shadow !== "none", "odak göstergesi görünür").toBe(true);
      return;
    }
  }
  throw new Error(`Tab ile ulaşılamadı: ${target}`);
}
