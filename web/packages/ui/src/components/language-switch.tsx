export interface LanguageSwitchProps<L extends string> {
  locales: readonly L[];
  current: L;
  onChange: (locale: L) => void;
  /** Ekran okuyucu etiketi. */
  label: string;
  /** Görünen adlar; yoksa kod büyük harfle. */
  names?: Partial<Record<L, string>>;
}

export function LanguageSwitch<L extends string>({ locales, current, onChange, label, names }: LanguageSwitchProps<L>) {
  return (
    <select
      aria-label={label}
      className="h-8 rounded-md border border-border bg-background px-2 text-sm"
      value={current}
      onChange={(event) => onChange(event.target.value as L)}
    >
      {locales.map((locale) => (
        <option key={locale} value={locale}>
          {names?.[locale] ?? locale.toUpperCase()}
        </option>
      ))}
    </select>
  );
}
