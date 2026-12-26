import { describe, expect, it, vi } from "vitest";
import { createClients, isProblem, PollTimeoutError, pollUntil, readCookie, toProblem } from "./index.ts";

function fakeFetch(handler: (request: Request) => Response) {
  const calls: Request[] = [];
  const fetch = vi.fn(async (input: Request | string | URL, init?: RequestInit) => {
    const request = input instanceof Request ? input : new Request(input, init);
    calls.push(request);
    return handler(request);
  });
  return { fetch: fetch as unknown as typeof globalThis.fetch, calls };
}

const json = (body: unknown, status = 200) =>
  new Response(JSON.stringify(body), { status, headers: { "content-type": "application/json" } });

describe("createClients", () => {
  it("yazan isteğe CSRF başlığını çerezden koyar, okuyan isteğe koymaz", async () => {
    const { fetch, calls } = fakeFetch(() => json({ items: [] }));
    const api = createClients({
      baseUrl: "http://localhost",
      onUnauthorized: () => {},
      cookies: () => "other=1; XSRF-TOKEN=abc%2Fdef",
      fetch,
    });

    await api.booking.GET("/api/v1/bookings/{id}", { params: { path: { id: "b1" } } });
    await api.booking.POST("/api/v1/bookings", { body: { kind: "SLOT", eventId: "e1", holdId: "h1" } });

    expect(calls[0]?.headers.get("X-XSRF-TOKEN")).toBeNull();
    expect(calls[1]?.headers.get("X-XSRF-TOKEN")).toBe("abc/def");
  });

  it("401'de onUnauthorized çağrılır", async () => {
    const onUnauthorized = vi.fn();
    const { fetch } = fakeFetch(() => json({ status: 401, title: "Unauthorized" }, 401));
    const api = createClients({ baseUrl: "http://localhost", onUnauthorized, cookies: () => "", fetch });

    const { response } = await api.bff.GET("/api/me");

    expect(response.status).toBe(401);
    expect(onUnauthorized).toHaveBeenCalledOnce();
  });

  it("ProblemDetail gövdesi error olarak döner", async () => {
    const { fetch } = fakeFetch(
      () =>
        new Response(
          JSON.stringify({ status: 409, errorCode: "INV-BUS-0011", detail: "Yer başkasında", traceId: "t1" }),
          {
            status: 409,
            headers: { "content-type": "application/problem+json" },
          },
        ),
    );
    const api = createClients({ baseUrl: "http://localhost", onUnauthorized: () => {}, cookies: () => "", fetch });

    const { error, response } = await api.booking.POST("/api/v1/bookings", {
      body: { kind: "SLOT", eventId: "e1", holdId: "h1" },
    });

    expect(response.status).toBe(409);
    expect(isProblem(error)).toBe(true);
    expect(toProblem(error, 409).errorCode).toBe("INV-BUS-0011");
  });
});

describe("toProblem", () => {
  it("düz metin gövdeden durum koduyla bir problem kurar", () => {
    expect(toProblem("upstream request timeout", 504)).toEqual({ status: 504, title: "upstream request timeout" });
    expect(toProblem(undefined, 502)).toEqual({ status: 502, title: "HTTP 502" });
  });
});

describe("readCookie", () => {
  it("adı eşleşen çerezi çözer", () => {
    expect(readCookie("XSRF-TOKEN", "a=1; XSRF-TOKEN=x%3Dy; b=2")).toBe("x=y");
    expect(readCookie("SESSION", "a=1")).toBeUndefined();
  });
});

describe("pollUntil", () => {
  it("ara durumdan çıkınca döner", async () => {
    const states = ["PAYING", "PAYING", "CONFIRMED"];
    let index = 0;
    const read = vi.fn(async () => states[index++] ?? "CONFIRMED");
    const sleep = vi.fn(async () => {});

    const result = await pollUntil(read, (state) => state !== "PAYING", { intervalMs: 1000, sleep });

    expect(result).toBe("CONFIRMED");
    expect(read).toHaveBeenCalledTimes(3);
    expect(sleep).toHaveBeenCalledTimes(2);
  });

  it("süre dolunca PollTimeoutError", async () => {
    let clock = 0;
    const sleep = vi.fn(async (ms: number) => {
      clock += ms;
    });

    await expect(
      pollUntil(
        async () => "PAYING",
        (state) => state !== "PAYING",
        { intervalMs: 1000, timeoutMs: 2500, sleep, now: () => clock },
      ),
    ).rejects.toBeInstanceOf(PollTimeoutError);
    expect(sleep).toHaveBeenCalledTimes(2);
  });
});
