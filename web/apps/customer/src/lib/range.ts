import { dayStart } from "@reservation/i18n";

/** Bir günün kiralama adımları: `[start, end)`, hepsi aynı uzunlukta (kaynağın `incrementMinutes`'ı). */
export interface Cell {
  start: Date;
  end: Date;
}

/** Programdaki dolu aralık; `until` kaynağın yeniden boşaldığı an (hazırlık süresi dahil, ADR-0036). */
export interface Occupied {
  from: Date;
  until: Date;
}

export function cellsOf(day: string, incrementMinutes: number): Cell[] {
  const start = dayStart(day);
  const cells: Cell[] = [];
  for (let minute = 0; minute < 24 * 60; minute += incrementMinutes) {
    cells.push({
      start: new Date(start.getTime() + minute * 60_000),
      end: new Date(start.getTime() + (minute + incrementMinutes) * 60_000),
    });
  }
  return cells;
}

/** Yarı açık aralıklar kesişir mi: `[a, b)` ile `[c, d)` → `a < d && c < b`. */
export function isOccupied(cell: Cell, occupied: readonly Occupied[]): boolean {
  return occupied.some((entry) => cell.start < entry.until && entry.from < cell.end);
}

export type RangeCheck =
  { ok: true; from: Date; to: Date; minutes: number } | { ok: false; reason: "tooShort" | "tooLong" | "blocked" };

/**
 * Başlangıç ve bitiş adımı (ikisi de dahil) seçildiğinde aralık: adımlara hizalı, en az `minMinutes`, en çok
 * `maxMinutes`, arada dolu adım yok. Kaynağın kuralları sunucuda da denetlenir (INV-VAL-0024, INV-BUS-0013).
 */
export function checkRange(
  cells: readonly Cell[],
  startIndex: number,
  endIndex: number,
  occupied: readonly Occupied[],
  minMinutes: number,
  maxMinutes: number,
): RangeCheck {
  const [low, high] = startIndex <= endIndex ? [startIndex, endIndex] : [endIndex, startIndex];
  const first = cells[low];
  const last = cells[high];
  if (!first || !last) {
    return { ok: false, reason: "blocked" };
  }
  for (let index = low; index <= high; index++) {
    const cell = cells[index];
    if (cell && isOccupied(cell, occupied)) {
      return { ok: false, reason: "blocked" };
    }
  }
  const minutes = Math.round((last.end.getTime() - first.start.getTime()) / 60_000);
  if (minutes < minMinutes) {
    return { ok: false, reason: "tooShort" };
  }
  if (minutes > maxMinutes) {
    return { ok: false, reason: "tooLong" };
  }
  return { ok: true, from: first.start, to: last.end, minutes };
}
