/** `Retry-After` (RFC 9110): saniye ya da HTTP tarihi. Okunamazsa yok. */
export function retryAfterSeconds(header: string | null, now: number = Date.now()): number | undefined {
  if (!header) {
    return undefined;
  }
  if (/^\d+$/.test(header)) {
    return Number(header);
  }
  const at = Date.parse(header);
  return Number.isNaN(at) ? undefined : Math.max(0, Math.ceil((at - now) / 1000));
}
