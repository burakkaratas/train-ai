import { fireEvent, screen, waitFor, within } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import { afterEach, describe, expect, it, vi } from "vitest";
import type { PersonalData } from "../account.ts";
import { discoverHandlers, installServer, origin, problem, renderAt, server } from "../test-utils.tsx";

installServer();
afterEach(() => vi.restoreAllMocks());

const ACCOUNT = {
  email: "ayse@reservation.test",
  firstName: "Ayşe",
  lastName: "Yılmaz",
  locale: "tr",
  registeredAt: "2026-12-01T10:00:00Z",
  termsAcceptedAt: null,
};
const accountHandler = http.get(`${origin}/api/v1/account`, () => HttpResponse.json(ACCOUNT));

/** İndirilen dosyayı yakalar: jsdom'da nesne adresi ve indirme yok. */
function captureDownload() {
  const files: Blob[] = [];
  URL.createObjectURL = vi.fn((file: Blob) => {
    files.push(file);
    return "blob:test";
  }) as typeof URL.createObjectURL;
  URL.revokeObjectURL = vi.fn();
  vi.spyOn(HTMLAnchorElement.prototype, "click").mockImplementation(() => {});
  return files;
}

/** jsdom'un Blob'unda `text()` yok. */
function textOf(file: Blob | undefined): Promise<string> {
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onload = () => resolve(String(reader.result));
    reader.onerror = () => reject(reader.error);
    reader.readAsText(file ?? new Blob());
  });
}

/** İki sayfalık liste: `after` verilince ikincisi. */
const paged = (path: string) =>
  http.get(`${origin}${path}`, ({ request }) =>
    HttpResponse.json(
      new URL(request.url).searchParams.get("after")
        ? { items: [{ id: `${path}-2` }], next: null }
        : { items: [{ id: `${path}-1` }], next: "0193a000-0000-7000-8000-0000000000f1" },
    ),
  );

describe("hesabım", () => {
  it("kişisel veriyi gösterir; kabul anı yoksa boş değil, açıkça yok", async () => {
    server.use(...discoverHandlers(), accountHandler);
    renderAt("/account");

    const card = await screen.findByTestId("account");
    expect(card).toHaveTextContent("Ayşe Yılmaz");
    expect(card).toHaveTextContent("ayse@reservation.test");
    expect(within(card).getByText("Kayıt yok")).toBeInTheDocument();
  });

  it("bütün sayfalar tek dosyada iner", async () => {
    const files = captureDownload();
    server.use(...discoverHandlers(), accountHandler, paged("/api/v1/bookings"), paged("/api/v1/memberships"));
    renderAt("/account");

    fireEvent.click(await screen.findByRole("button", { name: "Verilerimi indir" }));
    await waitFor(() => expect(files).toHaveLength(1));

    const data = JSON.parse(await textOf(files[0])) as PersonalData;
    expect(data.account).toEqual(ACCOUNT);
    expect(data.bookings.map((booking) => booking.id)).toEqual(["/api/v1/bookings-1", "/api/v1/bookings-2"]);
    expect(data.memberships.map((item) => item.id)).toEqual(["/api/v1/memberships-1", "/api/v1/memberships-2"]);
  });

  it("bir parça okunamazsa dosya inmez, hata görünür", async () => {
    const files = captureDownload();
    server.use(
      ...discoverHandlers(),
      accountHandler,
      paged("/api/v1/bookings"),
      http.get(`${origin}/api/v1/memberships`, () => problem(500, "PLT-SYS-0001", "Beklenmeyen hata")),
    );
    renderAt("/account");

    fireEvent.click(await screen.findByRole("button", { name: "Verilerimi indir" }));

    expect(await screen.findByTestId("problem")).toHaveAttribute("data-error-code", "PLT-SYS-0001");
    expect(files).toHaveLength(0);
  });

  it("silme onay ister; istenince geriye yalnızca çıkış kalır", async () => {
    let requests = 0;
    server.use(
      ...discoverHandlers(),
      accountHandler,
      http.delete(`${origin}/api/v1/account`, () => {
        requests++;
        return new HttpResponse(null, { status: 202 });
      }),
    );
    renderAt("/account");

    fireEvent.click(await screen.findByRole("button", { name: "Hesabımı sil" }));
    expect(requests).toBe(0);
    fireEvent.click(within(screen.getByRole("dialog")).getByRole("button", { name: "Hesabı kalıcı olarak sil" }));

    expect(await screen.findByTestId("account-deleted")).toBeInTheDocument();
    expect(requests).toBe(1);
    expect(screen.queryByRole("button", { name: "Hesabımı sil" })).not.toBeInTheDocument();
    expect(screen.queryByTestId("account")).not.toBeInTheDocument();
  });

  it("sağlayıcı hesabı silinmez, nedeni görünür", async () => {
    server.use(
      ...discoverHandlers(),
      accountHandler,
      http.delete(`${origin}/api/v1/account`, () => problem(409, "MBR-BUS-0010", "Sağlayıcı hesabı")),
    );
    renderAt("/account");

    fireEvent.click(await screen.findByRole("button", { name: "Hesabımı sil" }));
    fireEvent.click(within(screen.getByRole("dialog")).getByRole("button", { name: "Hesabı kalıcı olarak sil" }));

    expect(await screen.findByTestId("problem")).toHaveAttribute("data-error-code", "MBR-BUS-0010");
    expect(screen.getByTestId("account")).toBeInTheDocument();
  });
});
