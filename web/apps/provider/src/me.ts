import { type BffPaths, toProblem } from "@reservation/api-client";
import { useQuery } from "@tanstack/react-query";
import { api } from "./api.ts";

/** `GET /api/me` (web-bff): ad, etkin roller (hiyerarşi açılmış), Keycloak'taki dil. */
export type Me = NonNullable<BffPaths["/api/me"]["get"]["responses"][200]["content"]["application/json"]>;

export async function fetchMe(): Promise<Me> {
  const { data, error, response } = await api.bff.GET("/api/me");
  if (!data) {
    throw toProblem(error, response.status);
  }
  return data;
}

export function useMe() {
  return useQuery({ queryKey: ["me"], queryFn: fetchMe, staleTime: 5 * 60_000 });
}

/** Sağlayıcı ya da yönetici (hiyerarşi `/api/me`'de açılmış: ADMIN her ikisini taşır). */
export function isProvider(roles: readonly string[]): boolean {
  return roles.includes("PROVIDER");
}
