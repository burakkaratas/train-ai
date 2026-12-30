import type { Price } from "../inventory.ts";

/** Ödenecek tutar ve varsa üyelik indirimi. */
export interface HoldPrice {
  price: Price;
  discount: Price | null;
}

/**
 * Ödenecek tutar tutmanın yanıtından (ADR-0105); indirim, ekrandaki liste fiyatıyla farkı (ADR-0107). Liste tutarı
 * sunucudaki gibi iki haneye yuvarlanır: yoksa 33,333 ile 33,33'ün farkı indirim sanılırdı.
 */
export function holdPrice(list: Price, paid: Price | null | undefined): HoldPrice {
  const cents = Math.round(list.amount * 100);
  const saved = paid ? cents - Math.round(paid.amount * 100) : 0;
  return {
    price: paid ?? { amount: cents / 100, currency: list.currency },
    discount: saved > 0 ? { amount: saved / 100, currency: list.currency } : null,
  };
}
