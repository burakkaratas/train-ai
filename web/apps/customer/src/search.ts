/** Keşfet süzgeçleri URL'de durur (ADR-0095): paylaşılabilir, geri tuşuyla geri alınır. */

export const DISCOVER_KINDS = ["slot", "quantity", "range"] as const;
export type DiscoverKind = (typeof DISCOVER_KINDS)[number];

export interface DiscoverSearch {
  /** Ad içinde geçen metin. */
  q?: string;
  /** Ayırma türü: yer seçimli, adetli, zaman aralığı. */
  kind?: DiscoverKind;
  /** Yerel gün `YYYY-MM-DD`; etkinlikler o gün başlayanlara süzülür. */
  date?: string;
}

const DAY = /^\d{4}-\d{2}-\d{2}$/;

function isKind(value: unknown): value is DiscoverKind {
  return typeof value === "string" && (DISCOVER_KINDS as readonly string[]).includes(value);
}

/** Bilinmeyen ya da bozuk değerler sessizce düşer; şema kütüphanesi yok, üç alan için elle doğrulama yeter. */
export function validateDiscoverSearch(search: Record<string, unknown>): DiscoverSearch {
  const result: DiscoverSearch = {};
  if (typeof search.q === "string" && search.q.trim()) {
    result.q = search.q.trim();
  }
  if (isKind(search.kind)) {
    result.kind = search.kind;
  }
  if (typeof search.date === "string" && DAY.test(search.date)) {
    result.date = search.date;
  }
  return result;
}

export interface EventSearch {
  section?: string;
}

export function validateEventSearch(search: Record<string, unknown>): EventSearch {
  return typeof search.section === "string" && search.section ? { section: search.section } : {};
}

export interface PlansSearch {
  /** Yalnızca bu sağlayıcının planları. */
  provider?: string;
}

const UUID = /^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i;

export function validatePlansSearch(search: Record<string, unknown>): PlansSearch {
  return typeof search.provider === "string" && UUID.test(search.provider) ? { provider: search.provider } : {};
}

export interface ResourceSearch {
  day?: string;
}

export function validateResourceSearch(search: Record<string, unknown>): ResourceSearch {
  return typeof search.day === "string" && DAY.test(search.day) ? { day: search.day } : {};
}
