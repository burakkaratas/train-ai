import { Field, Input } from "@reservation/ui";

export interface NumberFieldProps {
  label: string;
  value: string;
  min: number;
  max?: number;
  step?: string;
  /** Boş bırakılabilir alan `false`. */
  required?: boolean;
  onChange: (value: string) => void;
}

/** Sayı alanı; değer metindir, boş alan "0" olmaz. */
export function NumberField({ label, value, min, max, step, required = true, onChange }: NumberFieldProps) {
  return (
    <Field label={label}>
      {(id) => (
        <Input
          id={id}
          type="number"
          required={required}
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
