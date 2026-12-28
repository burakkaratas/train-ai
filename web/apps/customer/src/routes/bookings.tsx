import { formatDateTime, formatMoney } from "@reservation/i18n";
import { Badge, Button, Card, CardDescription, ProblemAlert, usePageTitle } from "@reservation/ui";
import { Link } from "@tanstack/react-router";
import { useTranslation } from "react-i18next";
import { type Booking, useBookings, useBookingTarget } from "../bookings.ts";
import { describeItems } from "../lib/booking-items.ts";

/** Rezervasyonlarım: yeniden eskiye, sayfa sayfa. Sonucu bekleyen varsa liste kendiliğinden yenilenir. */
export function BookingsPage() {
  const { t } = useTranslation();
  usePageTitle(t("app.customer"), t("booking.mine"));
  const bookings = useBookings();
  if (bookings.isPending) {
    return <p>{t("app.loading")}</p>;
  }
  if (!bookings.data) {
    return <ProblemAlert problem={bookings.error} />;
  }
  const items = bookings.data.pages.flatMap((page) => page.items);
  return (
    <div className="flex flex-col gap-4">
      <h2 className="text-lg font-semibold">{t("booking.mine")}</h2>
      {items.length === 0 ? <p>{t("booking.empty")}</p> : null}
      <ul className="flex flex-col gap-3">
        {items.map((booking) => (
          <BookingRow key={booking.id} booking={booking} />
        ))}
      </ul>
      <ProblemAlert problem={bookings.error} />
      {bookings.hasNextPage ? (
        <div>
          <Button
            type="button"
            variant="outline"
            disabled={bookings.isFetchingNextPage}
            onClick={() => bookings.fetchNextPage()}
          >
            {t("booking.more")}
          </Button>
        </div>
      ) : null}
    </div>
  );
}

function BookingRow({ booking }: { booking: Booking }) {
  const { t, i18n } = useTranslation();
  const target = useBookingTarget(booking);
  return (
    <li>
      <Card data-testid="booking" data-booking-id={booking.id} className="flex flex-wrap justify-between gap-3">
        <div>
          <Link
            to="/bookings/$bookingId"
            params={{ bookingId: booking.id }}
            className="font-semibold underline underline-offset-4"
          >
            {target.name ?? t("booking.untitled")}
          </Link>
          {target.startsAt && booking.kind !== "RANGE" ? (
            <CardDescription>
              {t("booking.startsAt", { at: formatDateTime(target.startsAt, i18n.language) })}
            </CardDescription>
          ) : null}
          {describeItems(booking, t, i18n.language).map((line) => (
            <CardDescription key={line}>{line}</CardDescription>
          ))}
        </div>
        <div className="flex flex-col items-end gap-1">
          <Badge>{t(`booking.status.${booking.status}`)}</Badge>
          <span className="text-sm tabular-nums">
            {formatMoney(booking.price.amount, booking.price.currency, i18n.language)}
          </span>
        </div>
      </Card>
    </li>
  );
}
