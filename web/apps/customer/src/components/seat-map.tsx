import { formatMoney } from "@reservation/i18n";
import { cn } from "@reservation/ui";
import { useTranslation } from "react-i18next";
import type { Price, Slot } from "../inventory.ts";
import { useRovingGrid } from "./use-roving-grid.ts";

export interface SeatMapProps {
  sectionCode: string;
  slots: readonly Slot[];
  price: Price;
  selected: ReadonlySet<string>;
  max: number;
  onToggle: (slotId: string) => void;
}

/** Sıra × yer tablosu (sıra başlıkları `th`): boş yer seçilebilir (`aria-pressed`), tutulmuş ve satılmış olanlar `aria-disabled`; klavye ok tuşlarıyla (tek sekme durağı). */
export function SeatMap({ sectionCode, slots, price, selected, max, onToggle }: SeatMapProps) {
  const { t, i18n } = useTranslation();
  const rows = groupRows(slots);
  const grid = useRovingGrid(rows.map((row) => row.slots.length));
  const full = selected.size >= max;
  const label = formatMoney(price.amount, price.currency, i18n.language);
  const statusText = { AVAILABLE: t("event.available"), HELD: t("event.held"), SOLD: t("event.sold") } as const;

  return (
    // Dar ekranda sayfa değil tablo kayar (WCAG 1.4.10); boşluk, odak halkası kesilmesin diye.
    <div className="-m-1 overflow-x-auto p-1">
      <table
        aria-label={t("event.seatMap", { code: sectionCode })}
        className="border-separate border-spacing-1"
        onKeyDown={grid.onKeyDown}
      >
        <tbody>
          {rows.map((row, rowIndex) => (
            <tr key={row.label}>
              <th scope="row" className="w-14 text-left text-xs font-normal text-muted-foreground">
                {t("event.row", { row: row.label })}
              </th>
              {row.slots.map((slot, colIndex) => {
                const taken = slot.status !== "AVAILABLE";
                const pressed = selected.has(slot.id);
                const blocked = taken || (full && !pressed);
                return (
                  <td key={slot.id} className="p-0">
                    <button
                      type="button"
                      ref={grid.register(rowIndex, colIndex)}
                      tabIndex={grid.tabIndex(rowIndex, colIndex)}
                      aria-pressed={pressed}
                      aria-disabled={blocked || undefined}
                      aria-label={t("event.seat", {
                        row: slot.row,
                        number: slot.number,
                        status: statusText[slot.status],
                        price: label,
                      })}
                      data-status={slot.status}
                      data-slot-id={slot.id}
                      onFocus={() => grid.setFocused(rowIndex, colIndex)}
                      onClick={() => {
                        if (!blocked) {
                          onToggle(slot.id);
                        }
                      }}
                      className={cn(
                        "h-8 w-8 rounded-md border text-xs focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring",
                        slot.status === "AVAILABLE" && !pressed && "border-border bg-background hover:bg-secondary",
                        pressed && "border-primary bg-primary text-primary-foreground",
                        slot.status === "HELD" && "border-dashed bg-muted text-muted-foreground",
                        slot.status === "SOLD" && "bg-muted text-muted-foreground line-through",
                        full && !pressed && !taken && "opacity-50",
                      )}
                    >
                      {slot.number}
                    </button>
                  </td>
                );
              })}
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

interface Row {
  label: string;
  slots: Slot[];
}

/** Slotlar sunucudan sıra ve numara sırasıyla gelir; sıra etiketine göre gruplanır, sıra korunur. */
export function groupRows(slots: readonly Slot[]): Row[] {
  const rows = new Map<string, Row>();
  for (const slot of slots) {
    let row = rows.get(slot.row);
    if (!row) {
      row = { label: slot.row, slots: [] };
      rows.set(slot.row, row);
    }
    row.slots.push(slot);
  }
  return [...rows.values()];
}
