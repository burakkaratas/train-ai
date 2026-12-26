import { type ClassValue, clsx } from "clsx";
import { twMerge } from "tailwind-merge";

/** shadcn/ui'ın `cn`'i: koşullu sınıflar ve çakışan Tailwind sınıflarının birleştirilmesi. */
export function cn(...inputs: ClassValue[]) {
  return twMerge(clsx(inputs));
}
