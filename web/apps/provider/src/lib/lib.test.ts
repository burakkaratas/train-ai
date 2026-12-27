import { describe, expect, it } from "vitest";
import { revenueSeries } from "../components/revenue-chart.tsx";
import { toEvent, toLocalInput, toResource } from "./drafts.ts";
import { daysOf, lastDays, validateReportSearch } from "./period.ts";
import { niceTicks } from "./scale.ts";

describe("dönem", () => {
  it("bugün dahil son N gün, UTC, üst sınır hariç", () => {
    const range = lastDays(7, new Date("2026-12-27T23:30:00Z"));
    expect(range).toEqual({ from: "2026-12-21", to: "2026-12-28" });
    expect(daysOf(range)).toHaveLength(7);
    expect(daysOf(range).at(-1)).toBe("2026-12-27");
  });

  it("bilinmeyen dönem ve varsayılan URL'den düşer", () => {
    expect(validateReportSearch({ days: 90 })).toEqual({ days: 90 });
    expect(validateReportSearch({ days: 30 })).toEqual({});
    expect(validateReportSearch({ days: "abc" })).toEqual({});
  });
});

describe("eksen", () => {
  it("yuvarlak basamaklar, sıfır her zaman içinde", () => {
    expect(niceTicks([0, 1500])).toEqual([0, 500, 1000, 1500]);
    expect(niceTicks([-300, 700])).toEqual([-500, 0, 500, 1000]);
    expect(niceTicks([0, 0])).toEqual([0, 1]);
  });
});

describe("gelir serisi", () => {
  it("raporda olmayan gün sıfır, başka para birimi karışmaz", () => {
    const row = { day: "2026-12-02", captured: 2, refunded: 1 };
    const series = revenueSeries(
      [
        { ...row, net: 750, currency: "TRY" },
        { ...row, net: 99, currency: "EUR" },
      ],
      ["2026-12-01", "2026-12-02"],
      "TRY",
    );
    expect(series.map((point) => point.net)).toEqual([0, 750]);
  });
});

describe("form gövdeleri", () => {
  it("üç ayırma türü tek kaynakta", () => {
    const body = toResource({
      name: " Salon ",
      turnover: "30",
      sections: [
        { key: 1, kind: "slot", code: "A", rows: "2", slotsPerRow: "3", capacity: "" },
        { key: 2, kind: "quantity", code: "SAHA", rows: "", slotsPerRow: "", capacity: "20" },
      ],
      rental: { hourly: "400.50", increment: "30", min: "60", max: "480" },
    });
    expect(body).toEqual({
      name: "Salon",
      turnoverMinutes: 30,
      sections: [
        {
          code: "A",
          rows: [
            { label: "1", slots: 3 },
            { label: "2", slots: 3 },
          ],
        },
        { code: "SAHA", capacity: 20 },
      ],
      rental: {
        hourlyPrice: { amount: 400.5, currency: "TRY" },
        incrementMinutes: 30,
        minMinutes: 60,
        maxMinutes: 480,
      },
    });
  });

  it("yerel saat ISO ana çevrilir ve geri gelir", () => {
    const local = "2027-03-01T20:00";
    const body = toEvent({ name: "X", resourceId: "r", startsAt: local, endsAt: local, prices: { A: "5" } }, ["A"]);
    expect(toLocalInput(body.startsAt)).toBe(local);
    expect(body.prices).toEqual([{ section: "A", amount: 5, currency: "TRY" }]);
  });
});
