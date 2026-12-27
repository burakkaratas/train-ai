import { formatUtcInstant } from "@reservation/i18n";
import { useTranslation } from "react-i18next";

/** Raporun verisi hangi ana kadar (ADR-0078): okuma modeli birkaç saniye, görünümler bir dakika geride olabilir. */
export function AsOf({ value }: { value: string | null | undefined }) {
  const { t, i18n } = useTranslation();
  return (
    <p data-testid="as-of" className="text-xs text-muted-foreground">
      {value ? t("report.asOf", { time: formatUtcInstant(value, i18n.language) }) : t("report.noAsOf")}
    </p>
  );
}
