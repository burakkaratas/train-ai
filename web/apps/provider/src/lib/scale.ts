/** Eksen basamakları: 1, 2 ya da 5 × 10ⁿ adımlarla, sıfırı ve bütün değerleri içeren en çok beş aralık. */
export function niceTicks(values: readonly number[]): number[] {
  const low = Math.min(0, ...values);
  const high = Math.max(0, ...values);
  if (low === high) {
    return [0, 1];
  }
  const raw = (high - low) / 4;
  const magnitude = 10 ** Math.floor(Math.log10(raw));
  const step = ([1, 2, 5, 10].find((factor) => factor * magnitude >= raw) ?? 10) * magnitude;
  const ticks: number[] = [];
  for (let index = Math.floor(low / step); index <= Math.ceil(high / step); index++) {
    ticks.push(index * step);
  }
  return ticks;
}
