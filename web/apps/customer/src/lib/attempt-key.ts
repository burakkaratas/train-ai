import { isOutcomeUnknown } from "@reservation/api-client";
import { useRef } from "react";

/**
 * Bir denemenin `Idempotency-Key`'i. Aynı iş (`subject`) için, sonucu öğrenilene kadar aynı anahtar: çift tıklama,
 * yeniden deneme ve kopan bağlantı sunucuda tek iş kalır (ADR-0047). Kesin yanıttan sonra yeni deneme yeni anahtar alır.
 */
export function useAttemptKey() {
  const attempt = useRef<{ subject: string; key: string } | null>(null);
  return {
    keyFor(subject: string): string {
      if (attempt.current?.subject !== subject) {
        attempt.current = { subject, key: crypto.randomUUID() };
      }
      return attempt.current.key;
    },
    settle(error?: unknown) {
      if (error === undefined || !isOutcomeUnknown(error)) {
        attempt.current = null;
      }
    },
  };
}
