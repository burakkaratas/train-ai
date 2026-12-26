import { CSRF_COOKIE, readCookie } from "@reservation/api-client";
import { type Locale, supportedLocales } from "@reservation/i18n";
import { LanguageSwitch, LogoutForm } from "@reservation/ui";
import { useTranslation } from "react-i18next";

const LOCALE_NAMES: Record<Locale, string> = { tr: "Türkçe", en: "English" };

/** Üst çubuğun sağı: dil, kullanıcının adı, çıkış. Çıkış formu CSRF belirtecini çerezden alır (ADR-0096). */
export function AccountActions({ name }: { name: string }) {
  const { t, i18n } = useTranslation();
  return (
    <>
      <LanguageSwitch
        locales={supportedLocales}
        current={i18n.language as Locale}
        onChange={(locale) => void i18n.changeLanguage(locale)}
        label={t("app.language")}
        names={LOCALE_NAMES}
      />
      <span data-testid="user-name">{name}</span>
      <LogoutForm action="/logout" csrfToken={readCookie(CSRF_COOKIE, document.cookie)} label={t("app.logout")} />
    </>
  );
}
