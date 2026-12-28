import { formatDateTime } from "@reservation/i18n";
import { Button, Card, ProblemAlert, usePageTitle } from "@reservation/ui";
import { Link } from "@tanstack/react-router";
import { useTranslation } from "react-i18next";
import { EventStatusBadge } from "../components/status-badge.tsx";
import { useOwnEvents } from "../inventory.ts";

/** Sağlayıcının kendi etkinlikleri, yeniden eskiye; taslaklar ve iptal edilenler dahil. */
export function Events() {
  const { t, i18n } = useTranslation();
  usePageTitle(t("app.provider"), t("manage.events"));
  const events = useOwnEvents();
  const items = events.data?.pages.flatMap((page) => page.items) ?? [];
  return (
    <div className="flex flex-col gap-4">
      <div className="flex items-center justify-between">
        <h2 className="text-xl font-semibold">{t("manage.events")}</h2>
        <Button asChild>
          <Link to="/events/new">{t("manage.newEvent")}</Link>
        </Button>
      </div>
      {events.isPending ? <p>{t("app.loading")}</p> : null}
      <ProblemAlert problem={events.error} />
      {events.isSuccess && items.length === 0 ? <p>{t("manage.noEvents")}</p> : null}
      {items.length > 0 ? (
        <Card className="p-0">
          <ul aria-label={t("manage.events")} className="divide-y divide-border">
            {items.map((event) => (
              <li key={event.id} className="flex items-center justify-between gap-4 px-4 py-3">
                <div className="min-w-0">
                  <Link
                    to="/events/$eventId"
                    params={{ eventId: event.id }}
                    className="block truncate font-medium underline"
                  >
                    {event.name}
                  </Link>
                  <span className="text-sm text-muted-foreground">{formatDateTime(event.startsAt, i18n.language)}</span>
                </div>
                <EventStatusBadge status={event.status} />
              </li>
            ))}
          </ul>
        </Card>
      ) : null}
      {events.hasNextPage ? (
        <Button variant="outline" disabled={events.isFetchingNextPage} onClick={() => void events.fetchNextPage()}>
          {t("discover.more")}
        </Button>
      ) : null}
    </div>
  );
}
