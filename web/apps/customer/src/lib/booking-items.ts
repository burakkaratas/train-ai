import { formatDateTime, formatTime, localDay } from "@reservation/i18n";
import type { useTranslation } from "react-i18next";
import type { Booking } from "../bookings.ts";

type TFunction = ReturnType<typeof useTranslation>["t"];

/** Ne rezerve edildi, satır satır; eski rezervasyonda (ADR-0099'dan önce) boş. */
export function describeItems(booking: Booking, t: TFunction, locale: string): string[] {
  switch (booking.kind) {
    case "SLOT": {
      const rows = new Map<string, { section: string; row: string; numbers: number[] }>();
      for (const { section, row, number } of booking.slots ?? []) {
        const key = `${section}/${row}`;
        const entry = rows.get(key) ?? { section, row, numbers: [] };
        entry.numbers.push(number);
        rows.set(key, entry);
      }
      return [...rows.values()].map(({ section, row, numbers }) =>
        t("booking.items.slots", { section, row, numbers: numbers.sort((a, b) => a - b).join(", ") }),
      );
    }
    case "QUANTITY":
      return booking.quantity
        ? [t("booking.items.quantity", { count: booking.quantity, section: booking.section })]
        : [];
    case "RANGE": {
      if (!booking.from || !booking.to) {
        return [];
      }
      const to = new Date(booking.to);
      const sameDay = localDay(new Date(booking.from)) === localDay(to);
      return [
        t("booking.items.range", {
          start: formatDateTime(booking.from, locale),
          end: sameDay ? formatTime(to, locale) : formatDateTime(booking.to, locale),
        }),
      ];
    }
  }
}
