import type { CreateEvent, DefineResource } from "../inventory.ts";
import type { Plan, PlanTermsBody } from "../membership.ts";

/** Formların durumu metindir (boş alan "0" olmasın); gövde gönderirken kurulur. Kuralların sahibi sunucu (ADR-0016). */

export interface SectionDraft {
  key: number;
  kind: "slot" | "quantity";
  code: string;
  rows: string;
  slotsPerRow: string;
  capacity: string;
}

export interface RentalDraft {
  hourly: string;
  increment: string;
  min: string;
  max: string;
}

export interface ResourceDraft {
  name: string;
  turnover: string;
  sections: SectionDraft[];
  rental: RentalDraft | null;
}

export const CURRENCY = "TRY";

export function newSection(key: number, kind: SectionDraft["kind"]): SectionDraft {
  return { key, kind, code: "", rows: "5", slotsPerRow: "10", capacity: "100" };
}

export const NEW_RENTAL: RentalDraft = { hourly: "", increment: "30", min: "60", max: "480" };

export function toResource(draft: ResourceDraft): DefineResource {
  return {
    name: draft.name.trim(),
    turnoverMinutes: Number(draft.turnover),
    sections: draft.sections.map((section) =>
      section.kind === "quantity"
        ? { code: section.code.trim(), capacity: Number(section.capacity) }
        : {
            code: section.code.trim(),
            rows: Array.from({ length: Number(section.rows) }, (_, index) => ({
              label: String(index + 1),
              slots: Number(section.slotsPerRow),
            })),
          },
    ),
    ...(draft.rental
      ? {
          rental: {
            hourlyPrice: { amount: Number(draft.rental.hourly), currency: CURRENCY },
            incrementMinutes: Number(draft.rental.increment),
            minMinutes: Number(draft.rental.min),
            maxMinutes: Number(draft.rental.max),
          },
        }
      : {}),
  };
}

export interface EventDraft {
  name: string;
  resourceId: string;
  /** `datetime-local`: tarayıcının saat diliminde, dilimsiz. */
  startsAt: string;
  endsAt: string;
  /** Bölüm kodu → fiyat. */
  prices: Record<string, string>;
}

export function toEvent(draft: EventDraft, sections: readonly string[]): CreateEvent {
  return {
    name: draft.name.trim(),
    resourceId: draft.resourceId,
    startsAt: new Date(draft.startsAt).toISOString(),
    endsAt: new Date(draft.endsAt).toISOString(),
    prices: sections.map((section) => ({
      section,
      amount: Number(draft.prices[section]),
      currency: CURRENCY,
    })),
  };
}

export interface TermsDraft {
  amount: string;
  period: string;
  discount: string;
  earlyAccess: string;
  /** Boş: sistemin taban sınırı. */
  maxOpenHolds: string;
}

export const NEW_TERMS: TermsDraft = { amount: "", period: "1", discount: "0", earlyAccess: "0", maxOpenHolds: "" };

/** Yeni sürümün formu yürürlükteki koşullarla başlar: verilmeyen avantaj önceki sürümden alınmaz (ADR-0103). */
export function toTermsDraft(current: Plan["current"]): TermsDraft {
  return {
    amount: String(current.amount),
    period: String(current.periodMonths),
    discount: String(current.discountPercent),
    earlyAccess: String(current.earlyAccessHours),
    maxOpenHolds: current.maxOpenHolds ? String(current.maxOpenHolds) : "",
  };
}

export function toTerms(draft: TermsDraft): PlanTermsBody {
  return {
    amount: Number(draft.amount),
    currency: CURRENCY,
    periodMonths: Number(draft.period),
    discountPercent: Number(draft.discount),
    earlyAccessHours: Number(draft.earlyAccess),
    ...(draft.maxOpenHolds ? { maxOpenHolds: Number(draft.maxOpenHolds) } : {}),
  };
}

/** ISO an → `datetime-local` değeri (yerel, dakika). */
export function toLocalInput(iso: string): string {
  const date = new Date(iso);
  return new Date(date.getTime() - date.getTimezoneOffset() * 60_000).toISOString().slice(0, 16);
}
