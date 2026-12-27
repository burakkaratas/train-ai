import { formatCount, formatPercent } from "@reservation/i18n";
import { useTranslation } from "react-i18next";
import type { EventOccupancy } from "../reporting.ts";
import { AsOf } from "./as-of.tsx";
import { BarTable } from "./bar-table.tsx";

/** Bir etkinliğin bölüm başına doluluğu: satılan / kapasite. */
export function EventOccupancyTable({ name, occupancy }: { name: string; occupancy: EventOccupancy }) {
  const { t, i18n } = useTranslation();
  const count = (value: number) => formatCount(value, i18n.language);
  return (
    <div className="flex flex-col gap-1">
      <BarTable
        caption={t("report.occupancyOf", { name })}
        columns={[t("report.section"), t("report.ratio"), t("report.sold")]}
        rows={occupancy.sections.map((section) => ({
          key: section.section,
          label: t("event.section", { code: section.section }),
          ratio: section.ratio,
          value: formatPercent(section.ratio, i18n.language),
          detail: `${count(section.sold)} / ${count(section.capacity)}`,
        }))}
      />
      <AsOf value={occupancy.asOf} />
    </div>
  );
}
