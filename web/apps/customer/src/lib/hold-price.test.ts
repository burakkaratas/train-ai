import { describe, expect, it } from "vitest";
import { holdPrice } from "./hold-price.ts";

const lira = (amount: number) => ({ amount, currency: "TRY" });

describe("tutmanın fiyatı", () => {
  it("üyelik indirimi liste fiyatıyla farktır", () => {
    expect(holdPrice(lira(1500), lira(1350))).toEqual({ price: lira(1350), discount: lira(150) });
    expect(holdPrice(lira(59.97), lira(53.97)).discount).toEqual(lira(6));
  });

  it("indirim yoksa satır da yok; yuvarlama farkı indirim sayılmaz", () => {
    expect(holdPrice(lira(1500), lira(1500)).discount).toBeNull();
    expect(holdPrice(lira(100 / 3), lira(33.33))).toEqual({ price: lira(33.33), discount: null });
  });

  it("eski tutmanın yanıtında tutar yoksa liste fiyatı", () => {
    expect(holdPrice(lira(900), null)).toEqual({ price: lira(900), discount: null });
  });
});
