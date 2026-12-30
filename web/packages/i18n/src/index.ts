import i18next, { type i18n } from "i18next";
import { initReactI18next } from "react-i18next";
import en from "./locales/en.json" with { type: "json" };
import tr from "./locales/tr.json" with { type: "json" };

export * from "./format.ts";
export * from "./plan.ts";

/** Desteklenen diller; sunucuyla aynı (ADR-0017: `messages_tr`, `messages_en`). İlki varsayılan. */
export const supportedLocales = ["tr", "en"] as const;
export type Locale = (typeof supportedLocales)[number];

export const resources = {
  tr: { translation: tr },
  en: { translation: en },
} as const;

function isLocale(value: string): value is Locale {
  return (supportedLocales as readonly string[]).includes(value);
}

/**
 * Dil sırası sunucuyla aynı (ADR-0017, ADR-0095): kullanıcının Keycloak `locale`'i (`/api/me`), yoksa tarayıcının dilleri,
 * yoksa `tr`. `en-US` gibi bölgeli değer dil koduna indirgenir.
 */
export function resolveLocale(preferred: ReadonlyArray<string | null | undefined>): Locale {
  for (const candidate of preferred) {
    const language = candidate?.toLowerCase().split("-")[0];
    if (language && isLocale(language)) {
      return language;
    }
  }
  return supportedLocales[0];
}

/** Uygulama başına bir örnek: metinler paketten, dil `resolveLocale` ile. */
export function createI18n(locale: Locale): i18n {
  const instance = i18next.createInstance();
  void instance.use(initReactI18next).init({
    resources,
    lng: locale,
    fallbackLng: supportedLocales[0],
    interpolation: { escapeValue: false },
  });
  return instance;
}
