import { formatCountdown } from "@reservation/i18n";
import { Alert } from "@reservation/ui";
import { useEffect, useEffectEvent, useState } from "react";
import { useTranslation } from "react-i18next";

/**
 * Tutmanın geri sayımı, sunucunun verdiği bitişe göre. `role="timer"`: ekran okuyucu istenince okur, her saniye araya
 * girmez; süre dolunca uyarı duyurulur ve `onExpire` bir kez çağrılır.
 */
export function Countdown({ expiresAt, onExpire }: { expiresAt: string; onExpire?: () => void }) {
  const { t } = useTranslation();
  const [now, setNow] = useState(() => new Date());
  const expired = new Date(expiresAt) <= now;
  const notify = useEffectEvent(() => onExpire?.());
  useEffect(() => {
    if (expired) {
      notify();
      return;
    }
    const timer = setInterval(() => setNow(new Date()), 1000);
    return () => clearInterval(timer);
  }, [expired]);

  return expired ? (
    <Alert tone="info" className="mt-3">
      {t("hold.expired")}
    </Alert>
  ) : (
    <p className="mt-3 text-sm tabular-nums" role="timer">
      {t("hold.expiresIn", { time: formatCountdown(expiresAt, now) })}
    </p>
  );
}
