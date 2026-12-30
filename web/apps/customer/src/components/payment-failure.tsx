import { Alert } from "@reservation/ui";
import { useTranslation } from "react-i18next";

/** Ödemenin neden alınamadığı; tanınmayan neden koduyla yazılır. */
export function PaymentFailure({ reason }: { reason: string }) {
  const { t, i18n } = useTranslation();
  const key = `booking.failure.${reason}`;
  return (
    <Alert data-testid="payment-failure" data-reason={reason}>
      {i18n.exists(key) ? t(key) : t("booking.failure.other", { reason })}
    </Alert>
  );
}
