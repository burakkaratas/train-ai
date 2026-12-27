import type * as React from "react";
import { cn } from "../lib/utils.ts";

export interface AppShellProps extends Omit<React.ComponentProps<"div">, "title"> {
  /** Üst çubuğun sol tarafı: uygulamanın adı. */
  title: React.ReactNode;
  /** Üst çubuğun sağ tarafı: dil, kullanıcı, çıkış. */
  actions?: React.ReactNode;
}

/** İki uygulamanın ortak düzeni: başlık çubuğu ve içerik. Erişilebilirlik: `header`, `main` işaretçileri. */
export function AppShell({ title, actions, className, children, ...props }: AppShellProps) {
  return (
    <div className={cn("flex min-h-screen flex-col", className)} {...props}>
      <header className="flex flex-wrap items-center justify-between gap-3 border-b border-border px-6 py-3">
        <h1 className="text-base font-semibold">{title}</h1>
        <nav aria-label="Hesap" className="flex flex-wrap items-center gap-3 text-sm">
          {actions}
        </nav>
      </header>
      <main className="mx-auto w-full max-w-5xl flex-1 px-6 py-8">{children}</main>
    </div>
  );
}
