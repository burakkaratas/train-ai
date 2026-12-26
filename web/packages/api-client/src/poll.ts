export interface PollOptions {
  /** Sorgular arası bekleme (ms). Varsayılan 1 s (ADR-0074). */
  intervalMs?: number;
  /** Toplam bekleme (ms). Varsayılan 30 s; aşılırsa `PollTimeoutError`. */
  timeoutMs?: number;
  /** Testlerde gerçek bekleme yerine. */
  sleep?: (ms: number) => Promise<void>;
  now?: () => number;
}

export class PollTimeoutError extends Error {
  constructor(timeoutMs: number) {
    super(`Sonuç ${timeoutMs} ms içinde gelmedi`);
    this.name = "PollTimeoutError";
  }
}

const defaultSleep = (ms: number) => new Promise<void>((resolve) => setTimeout(resolve, ms));

/**
 * 202 + sorgu (ADR-0074): ödeme ve iptal 202 döner, sonuç `Location`'dan okunur. `read` kaynağı okur, `done` ara
 * durumdan (`PAYING`, `CANCELLING`) çıkıldığını söyler.
 */
export async function pollUntil<T>(
  read: () => Promise<T>,
  done: (value: T) => boolean,
  options: PollOptions = {},
): Promise<T> {
  const { intervalMs = 1000, timeoutMs = 30_000, sleep = defaultSleep, now = Date.now } = options;
  const deadline = now() + timeoutMs;
  for (;;) {
    const value = await read();
    if (done(value)) {
      return value;
    }
    if (now() + intervalMs > deadline) {
      throw new PollTimeoutError(timeoutMs);
    }
    await sleep(intervalMs);
  }
}
