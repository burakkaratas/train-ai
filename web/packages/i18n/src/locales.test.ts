import { describe, expect, it } from "vitest";
import { createI18n, resolveLocale, resources, supportedLocales } from "./index.ts";

/** İç içe anahtarlar `a.b.c` biçiminde düzleştirilir. */
function keysOf(value: unknown, prefix = ""): string[] {
  if (typeof value !== "object" || value === null) {
    return [prefix];
  }
  return Object.entries(value).flatMap(([key, child]) => keysOf(child, prefix ? `${prefix}.${key}` : key));
}

/** `{{name}}` gibi yer tutucular. */
function placeholders(text: string): string[] {
  return [...text.matchAll(/\{\{(\w+)\}\}/g)].map((match) => match[1] ?? "").sort();
}

describe("katalog", () => {
  it("her dil aynı anahtarları taşır (sunucudaki messages_tr/en kuralı, ADR-0017)", () => {
    const [first, ...rest] = supportedLocales;
    const reference = keysOf(resources[first].translation).sort();
    for (const locale of rest) {
      expect(keysOf(resources[locale].translation).sort(), `${locale} anahtarları ${first} ile aynı olmalı`).toEqual(
        reference,
      );
    }
  });

  it("aynı anahtarın yer tutucuları her dilde aynı", () => {
    const flat = (locale: (typeof supportedLocales)[number]) =>
      new Map(
        keysOf(resources[locale].translation).map((key) => {
          const text = key
            .split(".")
            .reduce<unknown>((node, part) => (node as Record<string, unknown>)[part], resources[locale].translation);
          return [key, placeholders(String(text))];
        }),
      );
    const tr = flat("tr");
    const en = flat("en");
    for (const [key, names] of tr) {
      expect(en.get(key), key).toEqual(names);
    }
  });
});

describe("resolveLocale", () => {
  it("ilk desteklenen dili seçer, bölgeyi atar", () => {
    expect(resolveLocale(["de-DE", "en-US", "tr"])).toBe("en");
  });

  it("hiçbiri desteklenmiyorsa tr", () => {
    expect(resolveLocale([null, undefined, "fr"])).toBe("tr");
  });
});

describe("createI18n", () => {
  it("seçilen dilde çevirir", () => {
    expect(createI18n("en").t("home.greeting", { name: "Ayşe" })).toBe("Hello, Ayşe");
    expect(createI18n("tr").t("home.greeting", { name: "Ayşe" })).toBe("Merhaba, Ayşe");
  });
});
