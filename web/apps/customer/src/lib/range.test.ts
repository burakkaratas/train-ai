import { describe, expect, it } from "vitest";
import { cellsOf, checkRange, isOccupied } from "./range.ts";

describe("kiralama adımları", () => {
  const cells = cellsOf("2027-03-01", 30);
  const at = (index: number) => {
    const found = cells[index];
    if (!found) {
      throw new Error(`adım yok: ${index}`);
    }
    return found;
  };

  it("gün 30 dakikalık 48 adıma bölünür, adımlar bitişiktir", () => {
    expect(cells).toHaveLength(48);
    expect(at(0).start.getHours()).toBe(0);
    expect(at(1).start.getTime()).toBe(at(0).end.getTime());
    expect(at(47).end.getDate()).toBe(2);
  });

  it("yarı açık aralıklar: dolu aralığın bittiği adım boştur", () => {
    const occupied = [{ from: at(20).start, until: at(22).start }];
    expect(isOccupied(at(20), occupied)).toBe(true);
    expect(isOccupied(at(21), occupied)).toBe(true);
    expect(isOccupied(at(22), occupied)).toBe(false);
    expect(isOccupied(at(19), occupied)).toBe(false);
  });

  it("aralık kuralları: en az, en çok, arada dolu adım yok; ters seçim düzeltilir", () => {
    const occupied = [{ from: at(24).start, until: at(26).start }];
    expect(checkRange(cells, 10, 10, occupied, 60, 480)).toEqual({ ok: false, reason: "tooShort" });
    expect(checkRange(cells, 0, 16, occupied, 60, 480)).toEqual({ ok: false, reason: "tooLong" });
    expect(checkRange(cells, 22, 27, occupied, 60, 480)).toEqual({ ok: false, reason: "blocked" });
    const ok = checkRange(cells, 11, 10, occupied, 60, 480);
    expect(ok).toMatchObject({ ok: true, minutes: 60, from: at(10).start, to: at(11).end });
  });

  it("ızgara dışındaki indeks engellenmiş sayılır", () => {
    expect(checkRange(cells, 0, 99, [], 60, 480)).toEqual({ ok: false, reason: "blocked" });
  });
});
