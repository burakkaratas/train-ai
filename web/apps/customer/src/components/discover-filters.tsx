import { Button, Input } from "@reservation/ui";
import { useId } from "react";
import { useTranslation } from "react-i18next";
import { DISCOVER_KINDS, type DiscoverSearch } from "../search.ts";

export interface DiscoverFiltersProps {
  value: DiscoverSearch;
  onChange: (next: DiscoverSearch) => void;
}

/** Süzgeçler URL'de (ADR-0095): her değişiklik arama parametrelerine yazılır; boş değer parametreyi siler. */
export function DiscoverFilters({ value, onChange }: DiscoverFiltersProps) {
  const { t } = useTranslation();
  const id = useId();
  const kindLabel = {
    slot: t("discover.kindSlot"),
    quantity: t("discover.kindQuantity"),
    range: t("discover.kindRange"),
  } as const;
  const active = Boolean(value.q || value.kind || value.date);
  return (
    <form
      className="flex flex-wrap items-end gap-3"
      onSubmit={(event) => event.preventDefault()}
      aria-label={t("discover.title")}
    >
      <div className="flex flex-col gap-1">
        <label htmlFor={`${id}-q`} className="text-sm font-medium">
          {t("discover.search")}
        </label>
        <Input
          id={`${id}-q`}
          type="search"
          placeholder={t("discover.searchPlaceholder")}
          value={value.q ?? ""}
          onChange={(event) => onChange({ ...value, q: event.target.value || undefined })}
          className="w-64"
        />
      </div>
      <div className="flex flex-col gap-1">
        <label htmlFor={`${id}-date`} className="text-sm font-medium">
          {t("discover.date")}
        </label>
        <Input
          id={`${id}-date`}
          type="date"
          value={value.date ?? ""}
          onChange={(event) => onChange({ ...value, date: event.target.value || undefined })}
        />
      </div>
      <div className="flex flex-col gap-1">
        <label htmlFor={`${id}-kind`} className="text-sm font-medium">
          {t("discover.kind")}
        </label>
        <select
          id={`${id}-kind`}
          value={value.kind ?? ""}
          onChange={(event) =>
            onChange({ ...value, kind: (event.target.value || undefined) as DiscoverSearch["kind"] })
          }
          className="h-9 rounded-md border border-border bg-background px-3 text-sm"
        >
          <option value="">{t("discover.kindAll")}</option>
          {DISCOVER_KINDS.map((kind) => (
            <option key={kind} value={kind}>
              {kindLabel[kind]}
            </option>
          ))}
        </select>
      </div>
      {active ? (
        <Button type="button" variant="ghost" onClick={() => onChange({})}>
          {t("discover.clear")}
        </Button>
      ) : null}
    </form>
  );
}
