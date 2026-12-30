import { useTranslation } from "react-i18next";
import { PAYMENT_METHODS, type PaymentMethod } from "../bookings.ts";

export interface PaymentMethodsProps {
  value: PaymentMethod;
  onChange: (method: PaymentMethod) => void;
  disabled: boolean;
}

/** Sahte sağlayıcının ödeme yöntemleri (ADR-0047): rezervasyonun ve üyeliğin ödemesi aynı seçimle. */
export function PaymentMethods({ value, onChange, disabled }: PaymentMethodsProps) {
  const { t } = useTranslation();
  return (
    <>
      <fieldset className="flex flex-col gap-2" disabled={disabled}>
        <legend className="mb-1 text-sm font-medium">{t("booking.method")}</legend>
        {PAYMENT_METHODS.map((option) => (
          <label key={option} className="flex items-center gap-2 text-sm">
            <input
              type="radio"
              name="payment-method"
              value={option}
              checked={value === option}
              onChange={() => onChange(option)}
            />
            {t(`booking.methods.${option}`)}
          </label>
        ))}
      </fieldset>
      <p className="text-sm text-muted-foreground">{t("booking.testNotice")}</p>
    </>
  );
}
