import { localDay } from "@reservation/i18n";
import { Button, Card, CardDescription, CardTitle, ProblemAlert, usePageTitle } from "@reservation/ui";
import { getRouteApi } from "@tanstack/react-router";
import { useTranslation } from "react-i18next";
import { DiscoverFilters } from "../components/discover-filters.tsx";
import { EventCard } from "../components/event-card.tsx";
import { ResourceCard } from "../components/resource-card.tsx";
import {
  type Event,
  isProblemWithStatus,
  type Resource,
  resourceKinds,
  useEvents,
  useRentableResources,
  useResources,
} from "../inventory.ts";
import { useMe } from "../me.ts";
import type { DiscoverSearch } from "../search.ts";

const route = getRouteApi("/");

/**
 * Keşfet: yayımlanmış etkinlikler ve doğrudan kiralanabilen kaynaklar. Süzgeçler istemcide uygulanır; liste
 * anahtar kümeli sayfalarla iner (ADR-0025), "Daha fazla" bir sonraki sayfayı ister. İki liste birlikte görünür (ADR-0100):
 * önce kaynaklar gelseydi, etkinlikler onları aşağı iterdi (CLS).
 */
export function Discover() {
  const { t } = useTranslation();
  usePageTitle(t("app.customer"), t("discover.title"));
  const me = useMe();
  const search = route.useSearch();
  const navigate = route.useNavigate();
  const events = useEvents();
  const resources = useRentableResources();

  const allEvents = (events.data?.pages ?? []).flatMap((page) => page.items);
  const eventResources = useResources(allEvents.map((event) => event.resourceId));
  const resourceById = new Map<string, Resource>();
  for (const query of eventResources) {
    if (query.data) {
      resourceById.set(query.data.id, query.data);
    }
  }
  const allResources = (resources.data?.pages ?? []).flatMap((page) => page.items);

  const visibleEvents = allEvents.filter((event) => matchesEvent(event, resourceById.get(event.resourceId), search));
  const visibleResources =
    search.kind && search.kind !== "range" ? [] : allResources.filter((resource) => matchesResource(resource, search));
  const showEvents = search.kind !== "range";
  const loading = events.isPending || resources.isPending;
  const empty = !loading && visibleEvents.length === 0 && visibleResources.length === 0;

  return (
    <div className="flex flex-col gap-6">
      <Card>
        <CardTitle>{me.data ? t("home.greeting", { name: me.data.name }) : t("app.loading")}</CardTitle>
        {me.data ? <CardDescription>{t("home.roles", { roles: me.data.roles.join(", ") })}</CardDescription> : null}
      </Card>

      <section aria-labelledby="discover-title" className="flex flex-col gap-4">
        <h2 id="discover-title" className="text-xl font-semibold">
          {t("discover.title")}
        </h2>
        <DiscoverFilters value={search} onChange={(next) => navigate({ search: next, replace: true })} />
        <ProblemAlert problem={events.error ?? resources.error} />
        {loading ? <p>{t("app.loading")}</p> : null}
        {empty ? <p data-testid="discover-empty">{t("discover.empty")}</p> : null}

        {!loading && showEvents && visibleEvents.length > 0 ? (
          <section aria-labelledby="discover-events" className="flex flex-col gap-3">
            <h3 id="discover-events" className="text-lg font-medium">
              {t("discover.events")}
            </h3>
            <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-3">
              {visibleEvents.map((event) => (
                <EventCard key={event.id} event={event} resource={resourceById.get(event.resourceId)} />
              ))}
            </div>
            {events.hasNextPage ? (
              <Button
                type="button"
                variant="outline"
                onClick={() => events.fetchNextPage()}
                disabled={events.isFetchingNextPage}
              >
                {t("discover.more")}
              </Button>
            ) : null}
          </section>
        ) : null}

        {!loading && visibleResources.length > 0 ? (
          <section aria-labelledby="discover-resources" className="flex flex-col gap-3">
            <h3 id="discover-resources" className="text-lg font-medium">
              {t("discover.resources")}
            </h3>
            <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-3">
              {visibleResources.map((resource) => (
                <ResourceCard key={resource.id} resource={resource} />
              ))}
            </div>
            {resources.hasNextPage ? (
              <Button
                type="button"
                variant="outline"
                onClick={() => resources.fetchNextPage()}
                disabled={resources.isFetchingNextPage}
              >
                {t("discover.more")}
              </Button>
            ) : null}
          </section>
        ) : null}
      </section>
    </div>
  );
}

function matchesText(name: string, q: string | undefined): boolean {
  return !q || name.toLocaleLowerCase().includes(q.toLocaleLowerCase());
}

/** Taslaklar listede yok (sunucu zaten vermez); iptal edilenler rozetle kalır. Tür süzgeci kaynağın bölümlerinden. */
export function matchesEvent(event: Event, resource: Resource | undefined, search: DiscoverSearch): boolean {
  if (event.status === "DRAFT" || !matchesText(event.name, search.q)) {
    return false;
  }
  if (search.date && localDay(new Date(event.startsAt)) !== search.date) {
    return false;
  }
  if (search.kind === "range") {
    return false;
  }
  if (search.kind) {
    return resource !== undefined && resourceKinds(resource).has(search.kind);
  }
  return true;
}

/** Kiralık kaynağın günü yok; tarih süzgeci onu etkilemez (her gün kiralanabilir). */
export function matchesResource(resource: Resource, search: DiscoverSearch): boolean {
  return resource.rental !== null && matchesText(resource.name, search.q);
}

/** Durum kodu için okunur ad; 409 yarışı için ayrı mesaj kullanan sayfalarda paylaşılır. */
export function isConflict(error: unknown): boolean {
  return isProblemWithStatus(error, 409);
}
