import type * as React from "react";
import { cn } from "../lib/utils.ts";

/** Küçük etiket: tür (yer seçimli, adetli, zaman aralığı), durum (iptal). */
export function Badge({ className, ...props }: React.ComponentProps<"span">) {
  return (
    <span
      data-slot="badge"
      className={cn(
        "inline-flex items-center rounded-md border border-border bg-secondary px-2 py-0.5 text-xs font-medium text-secondary-foreground",
        className,
      )}
      {...props}
    />
  );
}
