import { formatDateTime, formatMoney } from "@reservation/i18n";
import { Badge, Button, Card, CardDescription, CardTitle } from "@reservation/ui";
import { Link } from "@tanstack/react-router";
import { useTranslation } from "react-i18next";
import { type Event, lowestPrice, type Resource, resourceKinds } from "../inventory.ts";

/** Keşfet listesinde bir etkinlik: ad, zaman, kaynağın bölüm türleri, en düşük fiyat, iptal rozeti. */
export function EventCard({ event, resource }: { event: Event; resource: Resource | undefined }) {
  const { t, i18n } = useTranslation();
  const price = lowestPrice(event);
  const kinds = resource ? [...resourceKinds(resource)].filter((kind) => kind !== "range") : [];
  return (
    <Card data-testid="event-card" className="flex flex-col gap-2">
      <CardTitle>{event.name}</CardTitle>
      <CardDescription className="mt-0">
        {t("event.when", {
          start: formatDateTime(event.startsAt, i18n.language),
          end: formatDateTime(event.endsAt, i18n.language),
        })}
      </CardDescription>
      {/* Kaynak ayrı istekle gelir; satırın yeri baştan ayrılır, kart sonradan uzamaz (ADR-0100). */}
      <div className="flex min-h-5.5 flex-wrap items-center gap-2">
        {event.status === "CANCELLED" ? (
          <Badge className="border-red-300 bg-red-50 text-red-800">{t("discover.cancelled")}</Badge>
        ) : null}
        {kinds.map((kind) => (
          <Badge key={kind}>{kind === "slot" ? t("discover.kindSlot") : t("discover.kindQuantity")}</Badge>
        ))}
        {resource ? <span className="text-sm text-muted-foreground">{resource.name}</span> : null}
      </div>
      <div className="mt-2 flex items-center justify-between">
        <span className="text-sm">
          {price ? t("discover.from", { price: formatMoney(price.amount, price.currency, i18n.language) }) : null}
        </span>
        <Button asChild size="sm" variant={event.status === "PUBLISHED" ? "default" : "outline"}>
          <Link to="/events/$eventId" params={{ eventId: event.id }} search={{}}>
            {t("discover.open")}
          </Link>
        </Button>
      </div>
    </Card>
  );
}
