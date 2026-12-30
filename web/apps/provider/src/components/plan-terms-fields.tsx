import { useTranslation } from "react-i18next";
import { CURRENCY, type TermsDraft } from "../lib/drafts.ts";
import { NumberField } from "./number-field.tsx";

/** Planın koşulları; yeni planda ve yeni sürümde aynı alanlar. Sınırlar sunucunun (MBR-VAL-0003…0006). */
export function PlanTermsFields({ terms, onChange }: { terms: TermsDraft; onChange: (terms: TermsDraft) => void }) {
  const { t } = useTranslation();
  return (
    <div className="flex flex-wrap items-end gap-4">
      <NumberField
        label={t("manage.fee", { currency: CURRENCY })}
        min={0.01}
        step="0.01"
        value={terms.amount}
        onChange={(amount) => onChange({ ...terms, amount })}
      />
      <NumberField
        label={t("manage.period")}
        min={1}
        max={12}
        value={terms.period}
        onChange={(period) => onChange({ ...terms, period })}
      />
      <NumberField
        label={t("manage.discount")}
        min={0}
        max={99}
        value={terms.discount}
        onChange={(discount) => onChange({ ...terms, discount })}
      />
      <NumberField
        label={t("manage.earlyAccess")}
        min={0}
        max={720}
        value={terms.earlyAccess}
        onChange={(earlyAccess) => onChange({ ...terms, earlyAccess })}
      />
      <NumberField
        label={t("manage.maxOpenHolds")}
        min={1}
        max={100}
        required={false}
        value={terms.maxOpenHolds}
        onChange={(maxOpenHolds) => onChange({ ...terms, maxOpenHolds })}
      />
    </div>
  );
}
