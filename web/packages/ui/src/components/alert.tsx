import type * as React from "react";
import { cn } from "../lib/utils.ts";

export interface AlertProps extends React.ComponentProps<"div"> {
  /** `error` kırmızı, `info` nötr. */
  tone?: "error" | "info";
}

/** Anında duyurulan uyarı: `role="alert"` ekran okuyucuya hemen okunur (409'da "yer alındı", süre doldu). */
export function Alert({ tone = "error", className, ...props }: AlertProps) {
  return (
    <div
      role="alert"
      data-slot="alert"
      className={cn(
        "rounded-md border px-4 py-3 text-sm",
        tone === "error" ? "border-destructive/40 bg-destructive/10 text-foreground" : "border-border bg-secondary",
        className,
      )}
      {...props}
    />
  );
}
