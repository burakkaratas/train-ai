import { type MembershipPaths, retryDelayMs, retryIdempotent, toProblem } from "@reservation/api-client";
import { useMutation, useQuery } from "@tanstack/react-query";
import { api } from "./api.ts";
import type { Booking } from "./bookings.ts";
import { unwrap } from "./lib/unwrap.ts";
import type { Membership } from "./memberships.ts";

export type Account = MembershipPaths["/api/v1/account"]["get"]["responses"][200]["content"]["application/json"];

/** İndirilen dosyanın içeriği: servislerin kullanıcıya zaten verdiği kayıtlar, olduğu gibi. */
export interface PersonalData {
  exportedAt: string;
  account: Account;
  bookings: Booking[];
  memberships: Membership[];
}

const PAGE = 100;

export function useAccount() {
  return useQuery({
    queryKey: ["account"],
    queryFn: () => unwrap(api.membership.GET("/api/v1/account")),
    staleTime: 0,
  });
}

async function all<T>(read: (after?: string) => Promise<{ items: T[]; next?: string | null }>): Promise<T[]> {
  const items: T[] = [];
  let after: string | undefined;
  do {
    const page = await read(after);
    items.push(...page.items);
    after = page.next ?? undefined;
  } while (after);
  return items;
}

/** Bir parça okunamazsa dosya hiç inmez: eksik dosya tam sanılırdı. */
export async function readPersonalData(): Promise<PersonalData> {
  const [account, bookings, memberships] = await Promise.all([
    unwrap(api.membership.GET("/api/v1/account")),
    all<Booking>((after) =>
      unwrap(api.booking.GET("/api/v1/bookings", { params: { query: { limit: PAGE, after, newestFirst: true } } })),
    ),
    all<Membership>((after) =>
      unwrap(api.membership.GET("/api/v1/memberships", { params: { query: { limit: PAGE, after } } })),
    ),
  ]);
  return { exportedAt: new Date().toISOString(), account, bookings, memberships };
}

function download(data: PersonalData) {
  const url = URL.createObjectURL(new Blob([JSON.stringify(data, null, 2)], { type: "application/json" }));
  const link = document.createElement("a");
  link.href = url;
  link.download = `reservation-${data.exportedAt.slice(0, 10)}.json`;
  link.click();
  URL.revokeObjectURL(url);
}

export function useExport() {
  return useMutation({ mutationFn: readPersonalData, onSuccess: download });
}

/** Silme isteği durumla tekrarlanabilir (ADR-0108): anahtar gerekmez. Yanıtın gövdesi yok. */
export function useDeleteAccount() {
  return useMutation({
    mutationFn: async () => {
      const { error, response } = await api.membership.DELETE("/api/v1/account");
      if (!response.ok) {
        throw toProblem(error, response.status, response.headers);
      }
    },
    retry: retryIdempotent,
    retryDelay: retryDelayMs,
  });
}
