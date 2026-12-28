import { formatCount, formatDateTime, formatMoney } from "@reservation/i18n";
import {
  Button,
  Card,
  CardDescription,
  CardTitle,
  ConfirmDialog,
  Field,
  Input,
  ProblemAlert,
  usePageTitle,
} from "@reservation/ui";
import { getRouteApi, Link } from "@tanstack/react-router";
import { type FormEvent, useState } from "react";
import { useTranslation } from "react-i18next";
import { EventOccupancyTable } from "../components/event-occupancy.tsx";
import { EventStatusBadge } from "../components/status-badge.tsx";
import { type Event, useEvent, useEventCommand, useResource } from "../inventory.ts";
import { toLocalInput } from "../lib/drafts.ts";
import { type EventOccupancy, useEventOccupancy } from "../reporting.ts";

const route = getRouteApi("/events/$eventId");

export function EventPage() {
  const { t } = useTranslation();
  const { eventId } = route.useParams();
  const event = useEvent(eventId);
  usePageTitle(t("app.provider"), event.data?.name);
  if (event.isPending) {
    return <p>{t("app.loading")}</p>;
  }
  if (event.isError) {
    return <ProblemAlert problem={event.error} />;
  }
  return <EventDetail event={event.data} />;
}

function EventDetail({ event }: { event: Event }) {
  const { t, i18n } = useTranslation();
  const resource = useResource(event.resourceId);
  const occupancy = useEventOccupancy(event.id, event.status === "PUBLISHED");
  const command = useEventCommand(event);
  const [confirming, setConfirming] = useState(false);
  return (
    <div className="flex flex-col gap-6">
      <Link to="/events" className="text-sm underline">
        {t("manage.backToEvents")}
      </Link>
      <Card className="flex flex-col gap-3">
        <div className="flex items-center justify-between gap-4">
          <CardTitle>{event.name}</CardTitle>
          <EventStatusBadge status={event.status} />
        </div>
        <CardDescription className="mt-0" data-testid="event-when">
          {t("event.when", {
            start: formatDateTime(event.startsAt, i18n.language),
            end: formatDateTime(event.endsAt, i18n.language),
          })}
        </CardDescription>
        {resource.data ? (
          <Link to="/resources/$resourceId" params={{ resourceId: event.resourceId }} className="text-sm underline">
            {resource.data.name}
          </Link>
        ) : null}
        <ul className="text-sm">
          {event.prices.map(({ section, price }) => (
            <li key={section}>
              {t("event.section", { code: section })}: {formatMoney(price.amount, price.currency, i18n.language)}
            </li>
          ))}
        </ul>
        {event.status === "CANCELLED" ? null : (
          <div className="flex flex-wrap gap-2">
            {event.status === "DRAFT" ? (
              <Button disabled={command.isPending} onClick={() => command.mutate({ type: "publish" })}>
                {t("manage.publish")}
              </Button>
            ) : null}
            <Button variant="destructive" disabled={command.isPending} onClick={() => setConfirming(true)}>
              {t("manage.cancelEvent")}
            </Button>
          </div>
        )}
        <ProblemAlert problem={command.error} />
      </Card>
      {event.status === "CANCELLED" ? null : (
        <Reschedule
          // Sürüm değişince form yeni başlangıçla baştan kurulur.
          key={event.version}
          event={event}
          pending={command.isPending}
          onSubmit={(startsAt) => command.mutate({ type: "reschedule", startsAt })}
        />
      )}
      {event.status === "PUBLISHED" ? (
        <Card data-testid="event-occupancy">
          <CardTitle className="mb-4">{t("report.occupancy")}</CardTitle>
          {occupancy.data ? <EventOccupancyTable name={event.name} occupancy={occupancy.data} /> : null}
          {occupancy.isError ? <p className="text-sm text-muted-foreground">{t("report.notYet")}</p> : null}
        </Card>
      ) : null}
      <ConfirmDialog
        open={confirming}
        title={t("manage.cancelTitle", { name: event.name })}
        confirmLabel={t("manage.cancelConfirm")}
        cancelLabel={t("manage.keep")}
        pending={command.isPending}
        onClose={() => setConfirming(false)}
        onConfirm={() => command.mutate({ type: "cancel" }, { onSettled: () => setConfirming(false) })}
      >
        <CancelConsequence event={event} occupancy={occupancy.data} />
      </ConfirmDialog>
    </div>
  );
}

/** İptalin sonucu (ADR-0094): onaylı rezervasyonlar iptal saga'sına girer ve iade edilir. Taslakta satış yok. */
function CancelConsequence({ event, occupancy }: { event: Event; occupancy: EventOccupancy | undefined }) {
  const { t, i18n } = useTranslation();
  if (event.status === "DRAFT") {
    return <p>{t("manage.cancelDraft")}</p>;
  }
  const sold = occupancy?.sections.reduce((sum, section) => sum + section.sold, 0);
  return (
    <>
      <p>{t("manage.cancelPublished")}</p>
      {sold === undefined ? null : (
        <p data-testid="cancel-sold">{t("manage.cancelSold", { sold: formatCount(sold, i18n.language) })}</p>
      )}
    </>
  );
}

function Reschedule({
  event,
  pending,
  onSubmit,
}: {
  event: Event;
  pending: boolean;
  onSubmit: (startsAt: string) => void;
}) {
  const { t } = useTranslation();
  const current = toLocalInput(event.startsAt);
  const [startsAt, setStartsAt] = useState(current);
  function submit(form: FormEvent) {
    form.preventDefault();
    onSubmit(new Date(startsAt).toISOString());
  }
  return (
    <Card>
      <CardTitle>{t("manage.reschedule")}</CardTitle>
      <CardDescription>{t("manage.rescheduleHint")}</CardDescription>
      <form aria-label={t("manage.reschedule")} onSubmit={submit} className="mt-4 flex flex-wrap items-end gap-3">
        <Field label={t("manage.newStart")}>
          {(id) => (
            <Input
              id={id}
              type="datetime-local"
              required
              value={startsAt}
              onChange={(change) => setStartsAt(change.target.value)}
            />
          )}
        </Field>
        <Button type="submit" variant="outline" disabled={pending || startsAt === current}>
          {t("manage.reschedule")}
        </Button>
      </form>
    </Card>
  );
}
