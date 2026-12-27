import { describe, expect, it } from "vitest";
import { validateDiscoverSearch, validateEventSearch, validateResourceSearch } from "./search.ts";

describe("URL'deki arama parametreleri", () => {
  it("bilinen değerler kalır, bozuk ve bilinmeyenler düşer", () => {
    expect(validateDiscoverSearch({ q: "  caz ", kind: "slot", date: "2027-03-01", x: 1 })).toEqual({
      q: "caz",
      kind: "slot",
      date: "2027-03-01",
    });
    expect(validateDiscoverSearch({ q: "   ", kind: "seat", date: "1 Mart" })).toEqual({});
  });

  it("etkinlik ve kaynak sayfalarının tek alanı", () => {
    expect(validateEventSearch({ section: "A" })).toEqual({ section: "A" });
    expect(validateEventSearch({ section: "" })).toEqual({});
    expect(validateResourceSearch({ day: "2027-03-01" })).toEqual({ day: "2027-03-01" });
    expect(validateResourceSearch({ day: "yarın" })).toEqual({});
  });
});
