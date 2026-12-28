import * as React from "react";
import { useTranslation } from "react-i18next";
import { cn } from "../lib/utils.ts";

export interface AppShellProps extends Omit<React.ComponentProps<"div">, "title"> {
  /** Üst çubuğun sol tarafı: uygulamanın adı. */
  title: React.ReactNode;
  /** Üst çubuğun sağ tarafı: dil, kullanıcı, çıkış. */
  actions?: React.ReactNode;
  /** Açık sayfanın yolu; değişince odak içeriğe geçer. Süzgeçler (`?q=`) yola girmez, yazarken odak kaymaz. */
  path?: string;
}

/**
 * İki uygulamanın ortak düzeni: başlık çubuğu ve içerik. Erişilebilirlik (ADR-0100): `header`, `main` işaretçileri; belgenin
 * dili arayüzün dili (WCAG 3.1.1); sayfa değişince odak `main`'e. Tıklanan bağlantı ekrandan kalkınca odak `body`'ye düşerdi:
 * klavye kullanıcısı her sayfada baştan başlar, ekran okuyucu yeni sayfayı duyurmazdı.
 */
export function AppShell({ title, actions, path, className, children, ...props }: AppShellProps) {
  const { t, i18n } = useTranslation();
  const main = React.useRef<HTMLElement>(null);
  const shown = React.useRef(path);

  React.useEffect(() => {
    document.documentElement.lang = i18n.language;
  }, [i18n.language]);

  React.useEffect(() => {
    if (shown.current !== path) {
      shown.current = path;
      main.current?.focus();
    }
  }, [path]);

  return (
    <div className={cn("flex min-h-screen flex-col", className)} {...props}>
      <header className="flex flex-wrap items-center justify-between gap-3 border-b border-border px-6 py-3">
        <h1 className="text-base font-semibold">{title}</h1>
        <nav aria-label={t("app.account")} className="flex flex-wrap items-center gap-3 text-sm">
          {actions}
        </nav>
      </header>
      <main ref={main} tabIndex={-1} className="mx-auto w-full max-w-5xl flex-1 px-6 py-8 outline-none">
        {children}
      </main>
    </div>
  );
}
