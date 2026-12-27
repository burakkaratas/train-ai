import { formatCountdown, formatMoney } from "@reservation/i18n";
import { Alert, Button, Card, CardDescription, CardTitle } from "@reservation/ui";
import { useEffect, useState } from "react";
import { useTranslation } from "react-i18next";
import type { ActiveHold } from "../inventory.ts";

export interface HoldSummaryProps {
  hold: ActiveHold;
  onRelease: () => void;
  releasing: boolean;
}

/** Tutma özeti: ne tutuldu, kaç dakika kaldı (saniyede bir, `aria-live`), toplam; bırakma ve ödeme (step-17.4) adımı. */
export function HoldSummary({ hold, onRelease, releasing }: HoldSummaryProps) {
  const { t, i18n } = useTranslation();
  const [now, setNow] = useState(() => new Date());
  useEffect(() => {
    const timer = setInterval(() => setNow(new Date()), 1000);
    return () => clearInterval(timer);
  }, []);
  const expired = new Date(hold.expiresAt) <= now;

  return (
    <Card data-testid="hold-summary" className="mt-6">
      <CardTitle>{t("hold.title")}</CardTitle>
      <CardDescription>{hold.description}</CardDescription>
      <CardDescription>
        {t("hold.price", { price: formatMoney(hold.price.amount, hold.price.currency, i18n.language) })}
      </CardDescription>
      {expired ? (
        <Alert tone="info" className="mt-3">
          {t("hold.expired")}
        </Alert>
      ) : (
        <p className="mt-3 text-sm tabular-nums" aria-live="polite">
          {t("hold.expiresIn", { time: formatCountdown(hold.expiresAt, now) })}
        </p>
      )}
      <div className="mt-4 flex gap-3">
        <Button type="button" variant="outline" onClick={onRelease} disabled={releasing || expired}>
          {releasing ? t("hold.releasing") : t("hold.release")}
        </Button>
        <Button type="button" disabled title={t("hold.checkout")}>
          {t("hold.checkout")}
        </Button>
      </div>
    </Card>
  );
}
