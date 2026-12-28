import { formatDay, formatTime } from "@reservation/i18n";
import { cn } from "@reservation/ui";
import { useTranslation } from "react-i18next";
import { type Cell, isOccupied, type Occupied } from "../lib/range.ts";
import { useRovingGrid } from "./use-roving-grid.ts";

export interface TimeRangeGridProps {
  day: string;
  cells: readonly Cell[];
  occupied: readonly Occupied[];
  now: Date;
  /** Seçili adımlar (başlangıç ve bitiş dahil); yalnızca başlangıç seçiliyse ikisi aynı. */
  selection: { start: number; end: number } | null;
  onPick: (index: number) => void;
}

/** Bir satırda dört saat: 30 dakikalık adımlarla 8 hücre, 6 satır. */
const MINUTES_PER_ROW = 240;

/** Günün kiralama adımları tablosu (satır başlığı satırın ilk saati): geçmiş ve dolu adımlar `aria-disabled`, seçili aralık `aria-pressed`. */
export function TimeRangeGrid({ day, cells, occupied, now, selection, onPick }: TimeRangeGridProps) {
  const { t, i18n } = useTranslation();
  const first = cells[0];
  const perRow = first
    ? Math.max(1, Math.round(MINUTES_PER_ROW / ((first.end.getTime() - first.start.getTime()) / 60_000)))
    : 1;
  const rows: Cell[][] = [];
  for (let index = 0; index < cells.length; index += perRow) {
    rows.push(cells.slice(index, index + perRow));
  }
  const grid = useRovingGrid(rows.map((row) => row.length));

  return (
    // Dar ekranda sayfa değil tablo kayar (WCAG 1.4.10); boşluk, odak halkası kesilmesin diye.
    <div className="-m-1 overflow-x-auto p-1">
      <table
        aria-label={t("range.grid", { day: formatDay(day, i18n.language) })}
        className="border-separate border-spacing-1"
        onKeyDown={grid.onKeyDown}
      >
        <tbody>
          {rows.map((row, rowIndex) => (
            <tr key={row[0]?.start.toISOString() ?? rowIndex}>
              <th scope="row" className="w-14 text-left text-xs font-normal text-muted-foreground">
                {row[0] ? formatTime(row[0].start, i18n.language) : ""}
              </th>
              {row.map((cell, colIndex) => {
                const index = rowIndex * perRow + colIndex;
                const past = cell.end <= now;
                const taken = isOccupied(cell, occupied);
                const blocked = past || taken;
                const pressed = selection !== null && index >= selection.start && index <= selection.end;
                const status = taken ? t("range.occupied") : past ? t("range.past") : t("range.free");
                return (
                  <td key={cell.start.toISOString()} className="p-0">
                    <button
                      type="button"
                      ref={grid.register(rowIndex, colIndex)}
                      tabIndex={grid.tabIndex(rowIndex, colIndex)}
                      aria-pressed={pressed}
                      aria-disabled={blocked || undefined}
                      aria-label={t("range.cell", {
                        start: formatTime(cell.start, i18n.language),
                        end: formatTime(cell.end, i18n.language),
                        status,
                      })}
                      data-index={index}
                      data-status={taken ? "OCCUPIED" : past ? "PAST" : "FREE"}
                      onFocus={() => grid.setFocused(rowIndex, colIndex)}
                      onClick={() => {
                        if (!blocked) {
                          onPick(index);
                        }
                      }}
                      className={cn(
                        "h-8 w-16 rounded-md border text-xs focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring",
                        !blocked && !pressed && "border-border bg-background hover:bg-secondary",
                        pressed && "border-primary bg-primary text-primary-foreground",
                        taken && "border-dashed bg-muted text-muted-foreground",
                        past && !taken && "bg-muted text-muted-foreground opacity-60",
                      )}
                    >
                      {formatTime(cell.start, i18n.language)}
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
