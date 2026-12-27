import { dayStart } from "@reservation/i18n";
import { fireEvent, screen, waitFor, within } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import { describe, expect, it } from "vitest";
import { discoverHandlers, installServer, origin, problem, ROOM_ID, renderAt, server } from "../test-utils.tsx";

installServer();

const DAY = "2027-03-01";
const at = (hour: number, minute = 0) => new Date(dayStart(DAY).getTime() + (hour * 60 + minute) * 60_000);
/** Adım düğmesi indeksinden (rol sorgusu 48 düğmede erişilebilir adı her seferinde hesaplar, testleri yavaşlatır). */
const cell = (hour: number, minute = 0) => {
  const found = document.querySelector(`button[data-index="${hour * 2 + minute / 30}"]`);
  if (!(found instanceof HTMLButtonElement)) {
    throw new Error(`adım yok: ${hour}:${minute}`);
  }
  return found;
};

function resourceHandlers(entries: { startsAt: Date; endsAt: Date; occupiedUntil?: Date }[] = []) {
  return [
    ...discoverHandlers(),
    http.get(`${origin}/api/v1/resources/${ROOM_ID}/schedule`, () =>
      HttpResponse.json({
        resourceId: ROOM_ID,
        entries: entries.map((entry) => ({
          kind: "HOLD",
          eventId: null,
          name: null,
          startsAt: entry.startsAt.toISOString(),
          endsAt: entry.endsAt.toISOString(),
          occupiedUntil: (entry.occupiedUntil ?? entry.endsAt).toISOString(),
        })),
      }),
    ),
  ];
}

describe("kiralık kaynak: zaman aralığı", () => {
  it("günün adımları ızgarada; dolu adımlar seçilemez, aralık dolu adımı kesemez", async () => {
    server.use(...resourceHandlers([{ startsAt: at(10), endsAt: at(11), occupiedUntil: at(11, 30) }]));
    renderAt(`/resources/${ROOM_ID}?day=${DAY}`);

    const table = await screen.findByRole("table", { name: /zaman aralıkları/ });
    expect(within(table).getAllByRole("button")).toHaveLength(48);
    expect(cell(10)).toHaveAttribute("aria-disabled", "true");
    expect(cell(11)).toHaveAttribute("aria-disabled", "true");
    expect(cell(11, 30)).not.toHaveAttribute("aria-disabled");
    expect(screen.getByTestId("range-status")).toHaveTextContent("Bir başlangıç seç.");

    fireEvent.click(cell(9));
    expect(screen.getByTestId("range-status")).toHaveTextContent(/Başlangıç 09:00; bitişi seç\./);
    expect(screen.getByRole("button", { name: "Tut" })).toBeDisabled();

    fireEvent.click(cell(12));
    expect(screen.getByTestId("range-status")).toHaveTextContent("Aralık dolu bir adımı kesiyor.");

    fireEvent.click(cell(13));
    fireEvent.click(cell(13, 30));
    expect(screen.getByTestId("range-status")).toHaveTextContent(/13:00 – 14:00 \(60 dk\), .*400,00/);
    expect(screen.getByRole("button", { name: "Tut" })).toBeEnabled();
  });

  it("en az ve en çok süre kuralları", async () => {
    server.use(...resourceHandlers());
    renderAt(`/resources/${ROOM_ID}?day=${DAY}`);
    await screen.findByRole("table", { name: /zaman aralıkları/ });

    fireEvent.click(cell(8));
    fireEvent.click(cell(17));
    expect(screen.getByTestId("range-status")).toHaveTextContent("En çok 480 dakika seçebilirsin.");
    fireEvent.click(cell(8));
    fireEvent.click(cell(8, 30));
    expect(screen.getByTestId("range-status")).toHaveTextContent(/08:00 – 09:00 \(60 dk\)/);
  });

  it("tutma: istek adımlara hizalı, özet fiyat sunucudan; 409'da program tazelenir", async () => {
    let attempts = 0;
    // msw: ilk eşleşen işleyici kazanır, özel program işleyicisi ortak olanlardan önce.
    server.use(
      http.get(`${origin}/api/v1/resources/${ROOM_ID}/schedule`, () =>
        HttpResponse.json({
          resourceId: ROOM_ID,
          entries:
            attempts === 0
              ? []
              : [
                  {
                    kind: "HOLD",
                    startsAt: at(14).toISOString(),
                    endsAt: at(15).toISOString(),
                    occupiedUntil: at(15).toISOString(),
                  },
                ],
        }),
      ),
      http.post(`${origin}/api/v1/resources/${ROOM_ID}/holds`, async ({ request }) => {
        const body = (await request.json()) as { from: string; to: string };
        attempts++;
        if (attempts === 1) {
          expect(new Date(body.from).getTime()).toBe(at(14).getTime());
          expect(new Date(body.to).getTime()).toBe(at(16).getTime());
          return HttpResponse.json(
            {
              id: "hold-3",
              resourceId: ROOM_ID,
              from: body.from,
              to: body.to,
              price: { amount: 800, currency: "TRY" },
              expiresAt: new Date(Date.now() + 600_000).toISOString(),
            },
            { status: 201 },
          );
        }
        return problem(409, "INV-BUS-0013", "Kaynak bu aralıkta dolu.");
      }),
      ...resourceHandlers(),
    );
    renderAt(`/resources/${ROOM_ID}?day=${DAY}`);
    await screen.findByRole("table", { name: /zaman aralıkları/ });

    fireEvent.click(cell(14));
    fireEvent.click(cell(15, 30));
    fireEvent.click(screen.getByRole("button", { name: "Tut" }));
    const summary = await screen.findByTestId("hold-summary");
    expect(within(summary).getByText("14:00 – 16:00")).toBeInTheDocument();
    expect(within(summary).getByText(/Toplam: .*800,00/)).toBeInTheDocument();

    // İkinci deneme çakışır: uyarı ve tazelenen programda 14:00 artık dolu.
    fireEvent.click(cell(16));
    fireEvent.click(cell(16, 30));
    fireEvent.click(screen.getByRole("button", { name: "Tut" }));
    expect(await screen.findByTestId("problem")).toHaveTextContent("Program tazelendi: Kaynak bu aralıkta dolu.");
    await waitFor(() => expect(cell(14)).toHaveAttribute("aria-disabled", "true"));
    expect(screen.getByTestId("range-status")).toHaveTextContent("Bir başlangıç seç.");
  });
});
