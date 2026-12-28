// @vitest-environment jsdom
import { beforeEach, describe, expect, it, vi } from "vitest";

const vital = vi.hoisted(() => ({ listeners: new Map<string, (metric: { name: string; value: number }) => void>() }));
vi.mock("web-vitals", () => {
  const on = (name: string) => (listener: (metric: { name: string; value: number }) => void) =>
    vital.listeners.set(name, listener);
  return { onCLS: on("CLS"), onFCP: on("FCP"), onINP: on("INP"), onLCP: on("LCP"), onTTFB: on("TTFB") };
});

import { describeError, MAX_ERRORS, startTelemetry } from "./index.ts";

const fetchMock = vi.fn<typeof fetch>();
const bodies = () => fetchMock.mock.calls.map(([, init]) => JSON.parse(String(init?.body)));

function hide() {
  Object.defineProperty(document, "visibilityState", { value: "hidden", configurable: true });
  document.dispatchEvent(new Event("visibilitychange"));
}

beforeEach(() => {
  fetchMock.mockReset().mockResolvedValue(new Response(null, { status: 204 }));
  vi.stubGlobal("fetch", fetchMock);
  // biome-ignore lint/suspicious/noDocumentCookie: CSRF çerezini sunucu yerine test yazar.
  document.cookie = "XSRF-TOKEN=belirtec";
});

describe("ölçümler", () => {
  it("sayfa gizlenince son değerler tek istekte, CSRF başlığı ve keepalive ile gider", () => {
    startTelemetry({ app: "CUSTOMER", page: () => "/" });
    vital.listeners.get("CLS")?.({ name: "CLS", value: 0.01 });
    vital.listeners.get("CLS")?.({ name: "CLS", value: 0.04 });
    vital.listeners.get("LCP")?.({ name: "LCP", value: 1200 });
    expect(fetchMock).not.toHaveBeenCalled();

    hide();

    expect(bodies()).toEqual([
      {
        app: "CUSTOMER",
        vitals: [
          { name: "CLS", value: 0.04 },
          { name: "LCP", value: 1200 },
        ],
        errors: [],
      },
    ]);
    const init = fetchMock.mock.calls[0]?.[1];
    expect(init?.keepalive).toBe(true);
    expect(init?.headers).toMatchObject({ "X-XSRF-TOKEN": "belirtec" });
    hide();
    expect(fetchMock, "aynı ölçüm ikinci kez gitmez").toHaveBeenCalledTimes(1);
  });
});

describe("hatalar", () => {
  it("aynı hata bir kez, sayfa başına en çok on hata", () => {
    const report = startTelemetry({ app: "PROVIDER", page: () => "/events/$eventId" });
    report(new TypeError("aynı"));
    report(new TypeError("aynı"));
    expect(bodies()).toEqual([
      {
        app: "PROVIDER",
        vitals: [],
        errors: [expect.objectContaining({ type: "TypeError", message: "aynı", page: "/events/$eventId" })],
      },
    ]);

    for (let i = 0; i < 2 * MAX_ERRORS; i++) {
      report(new Error(`hata ${i}`));
    }
    expect(fetchMock).toHaveBeenCalledTimes(MAX_ERRORS);
  });

  it("yakalanmamış hata ve reddedilen söz dinlenir", () => {
    startTelemetry({ app: "CUSTOMER", page: () => "/" });
    window.dispatchEvent(new ErrorEvent("error", { error: new RangeError("pencere") }));
    window.dispatchEvent(Object.assign(new Event("unhandledrejection"), { reason: "söz" }));
    expect(bodies().map((body) => body.errors[0].type)).toEqual(expect.arrayContaining(["RangeError", "string"]));
  });

  it("gönderilemeyen ölçüm yeni bir hata doğurmaz", async () => {
    fetchMock.mockRejectedValue(new TypeError("Failed to fetch"));
    startTelemetry({ app: "CUSTOMER", page: () => "/" })(new Error("asıl"));
    // Yakalanmayan söz Vitest koşusunu düşürür; ayrıca ikinci bir istek de olmamalı.
    await new Promise((resolve) => setTimeout(resolve, 20));
    expect(fetchMock).toHaveBeenCalledTimes(1);
  });

  it("sunucunun sınırlarına kısaltılır", () => {
    const error = new Error("m".repeat(2000));
    error.stack = "s".repeat(9000);
    const described = describeError(error, "/");
    expect(described.message).toHaveLength(500);
    expect(described.stack).toHaveLength(2000);
    expect(describeError({ a: 1 }, "/")).toEqual({ type: "object", message: "[object Object]", page: "/" });
  });
});
