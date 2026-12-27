import { Button, Input } from "@reservation/ui";
import { useId } from "react";
import { useTranslation } from "react-i18next";

export interface QuantityPickerProps {
  value: number;
  max: number;
  onChange: (value: number) => void;
}

/** Adet seçici: 1 ile `max` arasında (bölümdeki boş yer ve bir tutmanın üst sınırı, hangisi küçükse). */
export function QuantityPicker({ value, max, onChange }: QuantityPickerProps) {
  const { t } = useTranslation();
  const id = useId();
  const clamp = (next: number) => Math.max(1, Math.min(max, Math.trunc(next) || 1));
  return (
    <div className="flex items-center gap-2">
      <label htmlFor={id} className="text-sm font-medium">
        {t("event.quantity")}
      </label>
      <Button
        type="button"
        variant="outline"
        size="sm"
        aria-label={t("event.decrease")}
        disabled={value <= 1}
        onClick={() => onChange(clamp(value - 1))}
      >
        −
      </Button>
      <Input
        id={id}
        type="number"
        inputMode="numeric"
        min={1}
        max={max}
        value={value}
        onChange={(event) => onChange(clamp(Number(event.target.value)))}
        className="w-20 text-center"
      />
      <Button
        type="button"
        variant="outline"
        size="sm"
        aria-label={t("event.increase")}
        disabled={value >= max}
        onClick={() => onChange(clamp(value + 1))}
      >
        +
      </Button>
    </div>
  );
}
