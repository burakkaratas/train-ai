export interface BarRow {
  key: string;
  label: string;
  /** Çubuğun boyu, 0 ile 1 arası. */
  ratio: number;
  /** Çubuğun ucundaki tek sayı. */
  value: string;
  detail?: string;
}

/**
 * Yatay çubuklar bir `table`'ın içinde: her değer zaten metin olarak yanında, çubuk yalnızca görsel (`aria-hidden`).
 * Ayrı bir tablo görünümüne ve ipucuna gerek kalmaz.
 */
export function BarTable({ caption, columns, rows }: { caption: string; columns: string[]; rows: BarRow[] }) {
  const hasDetail = columns.length > 2;
  return (
    <table className="w-full text-sm">
      <caption className="sr-only">{caption}</caption>
      <thead className="sr-only">
        <tr>
          {columns.map((column) => (
            <th key={column} scope="col">
              {column}
            </th>
          ))}
        </tr>
      </thead>
      <tbody>
        {rows.map((row) => (
          <tr key={row.key} data-key={row.key}>
            <th scope="row" className="w-24 py-1.5 pr-2 text-left sm:w-40 sm:pr-4 font-normal">
              {row.label}
            </th>
            <td className="py-1.5">
              <div className="flex items-center gap-2">
                <div aria-hidden="true" className="h-3 flex-1 rounded-r bg-chart-track/40">
                  <div
                    className="h-3 rounded-r bg-chart"
                    style={{ width: `${Math.min(1, Math.max(0, row.ratio)) * 100}%` }}
                  />
                </div>
                <span className="w-12 text-right font-medium sm:w-16 tabular-nums">{row.value}</span>
              </div>
            </td>
            {hasDetail ? (
              <td className="w-20 py-1.5 pl-2 text-right sm:w-32 sm:pl-4 text-muted-foreground tabular-nums">
                {row.detail}
              </td>
            ) : null}
          </tr>
        ))}
      </tbody>
    </table>
  );
}
