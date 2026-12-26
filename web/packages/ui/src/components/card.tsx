import type * as React from "react";
import { cn } from "../lib/utils.ts";

export function Card({ className, ...props }: React.ComponentProps<"section">) {
  return (
    <section
      data-slot="card"
      className={cn("rounded-lg border border-border bg-card p-6 text-card-foreground shadow-sm", className)}
      {...props}
    />
  );
}

/** Başlık metni zorunlu: boş başlık ekran okuyucuya bir şey söylemez (Sonar S6850). */
export function CardTitle({
  className,
  children,
  ...props
}: React.ComponentProps<"h2"> & { children: React.ReactNode }) {
  return (
    <h2 data-slot="card-title" className={cn("text-lg font-semibold leading-none", className)} {...props}>
      {children}
    </h2>
  );
}

export function CardDescription({ className, ...props }: React.ComponentProps<"p">) {
  return <p data-slot="card-description" className={cn("mt-2 text-sm text-muted-foreground", className)} {...props} />;
}
