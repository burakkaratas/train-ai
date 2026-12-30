import { useTranslation } from "react-i18next";

/** Planın avantajları; hiç yoksa bunu söyler. */
export function PerkList({ perks }: { perks: string[] }) {
  const { t } = useTranslation();
  return perks.length === 0 ? (
    <p className="text-sm">{t("plan.noPerks")}</p>
  ) : (
    <ul className="list-disc pl-5 text-sm">
      {perks.map((perk) => (
        <li key={perk}>{perk}</li>
      ))}
    </ul>
  );
}
