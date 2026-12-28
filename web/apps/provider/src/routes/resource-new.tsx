import { Button, Card, CardDescription, CardTitle, Field, Input, ProblemAlert, usePageTitle } from "@reservation/ui";
import { useNavigate } from "@tanstack/react-router";
import { type FormEvent, useRef, useState } from "react";
import { useTranslation } from "react-i18next";
import { useDefineResource } from "../inventory.ts";
import {
  CURRENCY,
  NEW_RENTAL,
  newSection,
  type RentalDraft,
  type ResourceDraft,
  type SectionDraft,
  toResource,
} from "../lib/drafts.ts";

const EMPTY: ResourceDraft = { name: "", turnover: "0", sections: [], rental: null };

/**
 * Kaynak tanımı, üç ayırma türü (ADR-0040): yer seçimli bölüm (sıra × yer), adetli bölüm (kapasite), zaman aralığıyla
 * kiralama. Bir kaynak birden çoğunu taşıyabilir. Kaynak değişmez (ADR-0031): düzenleme yok, yenisi tanımlanır.
 */
export function NewResource() {
  const { t } = useTranslation();
  usePageTitle(t("app.provider"), t("manage.newResource"));
  const navigate = useNavigate();
  const define = useDefineResource();
  const [draft, setDraft] = useState(EMPTY);
  const nextKey = useRef(0);

  function addSection(kind: SectionDraft["kind"]) {
    nextKey.current += 1;
    setDraft({ ...draft, sections: [...draft.sections, newSection(nextKey.current, kind)] });
  }
  function changeSection(changed: SectionDraft) {
    setDraft({
      ...draft,
      sections: draft.sections.map((section) => (section.key === changed.key ? changed : section)),
    });
  }
  function submit(event: FormEvent) {
    event.preventDefault();
    define.mutate(toResource(draft), {
      onSuccess: (created) => void navigate({ to: "/resources/$resourceId", params: { resourceId: created.id } }),
    });
  }

  return (
    <Card>
      <CardTitle>{t("manage.newResource")}</CardTitle>
      <CardDescription>{t("manage.resourceHint")}</CardDescription>
      <form aria-label={t("manage.newResource")} onSubmit={submit} className="mt-4 flex flex-col gap-4">
        <div className="flex flex-wrap gap-4">
          <Field label={t("manage.name")} className="w-80">
            {(id) => (
              <Input
                id={id}
                required
                maxLength={200}
                value={draft.name}
                onChange={(event) => setDraft({ ...draft, name: event.target.value })}
              />
            )}
          </Field>
          <NumberField
            label={t("manage.turnover")}
            min={0}
            max={1440}
            value={draft.turnover}
            onChange={(turnover) => setDraft({ ...draft, turnover })}
          />
        </div>
        {draft.sections.map((section) => (
          <SectionFields
            key={section.key}
            section={section}
            onChange={changeSection}
            onRemove={() =>
              setDraft({ ...draft, sections: draft.sections.filter((other) => other.key !== section.key) })
            }
          />
        ))}
        {draft.rental ? (
          <RentalFields
            rental={draft.rental}
            onChange={(rental) => setDraft({ ...draft, rental })}
            onRemove={() => setDraft({ ...draft, rental: null })}
          />
        ) : null}
        <div className="flex flex-wrap gap-2">
          <Button type="button" variant="outline" onClick={() => addSection("slot")}>
            {t("manage.addSlotSection")}
          </Button>
          <Button type="button" variant="outline" onClick={() => addSection("quantity")}>
            {t("manage.addQuantitySection")}
          </Button>
          {draft.rental ? null : (
            <Button type="button" variant="outline" onClick={() => setDraft({ ...draft, rental: NEW_RENTAL })}>
              {t("manage.addRental")}
            </Button>
          )}
        </div>
        <ProblemAlert problem={define.error} />
        <Button
          type="submit"
          className="self-start"
          disabled={define.isPending || (draft.sections.length === 0 && !draft.rental)}
        >
          {t("manage.define")}
        </Button>
      </form>
    </Card>
  );
}

function NumberField({
  label,
  value,
  min,
  max,
  step,
  onChange,
}: {
  label: string;
  value: string;
  min: number;
  max?: number;
  step?: string;
  onChange: (value: string) => void;
}) {
  return (
    <Field label={label}>
      {(id) => (
        <Input
          id={id}
          type="number"
          required
          min={min}
          max={max}
          step={step}
          value={value}
          onChange={(event) => onChange(event.target.value)}
          className="w-32"
        />
      )}
    </Field>
  );
}

function SectionFields({
  section,
  onChange,
  onRemove,
}: {
  section: SectionDraft;
  onChange: (section: SectionDraft) => void;
  onRemove: () => void;
}) {
  const { t } = useTranslation();
  return (
    <fieldset className="flex flex-wrap items-end gap-4 rounded-md border border-border p-4">
      <legend className="px-1 text-sm font-medium">
        {section.kind === "slot" ? t("discover.kindSlot") : t("discover.kindQuantity")}
      </legend>
      <Field label={t("manage.sectionCode")}>
        {(id) => (
          <Input
            id={id}
            required
            maxLength={16}
            value={section.code}
            onChange={(event) => onChange({ ...section, code: event.target.value })}
            className="w-32"
          />
        )}
      </Field>
      {section.kind === "slot" ? (
        <>
          <NumberField
            label={t("manage.rows")}
            min={1}
            max={100}
            value={section.rows}
            onChange={(rows) => onChange({ ...section, rows })}
          />
          <NumberField
            label={t("manage.slotsPerRow")}
            min={1}
            max={200}
            value={section.slotsPerRow}
            onChange={(slotsPerRow) => onChange({ ...section, slotsPerRow })}
          />
        </>
      ) : (
        <NumberField
          label={t("manage.capacity")}
          min={1}
          value={section.capacity}
          onChange={(capacity) => onChange({ ...section, capacity })}
        />
      )}
      <Button type="button" variant="ghost" onClick={onRemove}>
        {t("manage.remove")}
      </Button>
    </fieldset>
  );
}

function RentalFields({
  rental,
  onChange,
  onRemove,
}: {
  rental: RentalDraft;
  onChange: (rental: RentalDraft) => void;
  onRemove: () => void;
}) {
  const { t } = useTranslation();
  return (
    <fieldset className="flex flex-wrap items-end gap-4 rounded-md border border-border p-4">
      <legend className="px-1 text-sm font-medium">{t("discover.kindRange")}</legend>
      <NumberField
        label={t("manage.hourly", { currency: CURRENCY })}
        min={0}
        step="0.01"
        value={rental.hourly}
        onChange={(hourly) => onChange({ ...rental, hourly })}
      />
      <NumberField
        label={t("manage.increment")}
        min={5}
        max={1440}
        value={rental.increment}
        onChange={(increment) => onChange({ ...rental, increment })}
      />
      <NumberField
        label={t("manage.minMinutes")}
        min={5}
        value={rental.min}
        onChange={(min) => onChange({ ...rental, min })}
      />
      <NumberField
        label={t("manage.maxMinutes")}
        min={5}
        value={rental.max}
        onChange={(max) => onChange({ ...rental, max })}
      />
      <Button type="button" variant="ghost" onClick={onRemove}>
        {t("manage.remove")}
      </Button>
    </fieldset>
  );
}
