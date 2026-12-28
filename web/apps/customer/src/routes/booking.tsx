import { formatDateTime, formatMoney, localDay } from "@reservation/i18n";
import {
  Alert,
  Badge,
  Button,
  Card,
  CardDescription,
  CardTitle,
  ConfirmDialog,
  ProblemAlert,
  usePageTitle,
} from "@reservation/ui";
import { getRouteApi, Link } from "@tanstack/react-router";
import { useEffect, useState } from "react";
import { useTranslation } from "react-i18next";
import {
  type Booking,
  type BookingTarget,
  isInProgress,
  PAYMENT_METHODS,
  type PaymentMethod,
  useBooking,
  useBookingTarget,
  useCancelBooking,
  usePay,
  type VersionedBooking,
} from "../bookings.ts";
import { Countdown } from "../components/countdown.tsx";
import { RequestState } from "../components/request-state.tsx";
import { describeItems } from "../lib/booking-items.ts";

const route = getRouteApi("/bookings/$bookingId");

/** Bu kadar beklemeden sonra "uzun sürüyor" denir; sorgu yine sürer. */
const SLOW_AFTER_MS = 30_000;

/** Bir rezervasyon: ödeme, sonucu ve iptali aynı sayfada; ne gösterileceğini sunucudaki durum söyler. */
export function BookingPage() {
  const { t } = useTranslation();
  const { bookingId } = route.useParams();
  const booking = useBooking(bookingId);
  return (
    <div className="flex flex-col gap-6">
      <Link to="/bookings" className="text-sm underline">
        {t("booking.back")}
      </Link>
      {booking.isPending ? <p>{t("app.loading")}</p> : null}
      {booking.data ? (
        <BookingDetail key={bookingId} current={booking.data} onExpire={() => void booking.refetch()} />
      ) : (
        <ProblemAlert problem={booking.error} />
      )}
    </div>
  );
}

function BookingDetail({ current, onExpire }: { current: VersionedBooking; onExpire: () => void }) {
  const { t, i18n } = useTranslation();
  const { booking, etag } = current;
  const target = useBookingTarget(booking);
  usePageTitle(t("app.customer"), target.name ?? t("booking.untitled"));
  const price = formatMoney(booking.price.amount, booking.price.currency, i18n.language);
  const slow = useSlow(booking.status);

  return (
    <Card data-testid="booking-detail" data-status={booking.status}>
      <div className="flex items-start justify-between gap-3">
        <CardTitle>{target.name ?? t("booking.untitled")}</CardTitle>
        <Badge>{t(`booking.status.${booking.status}`)}</Badge>
      </div>
      {target.startsAt && booking.kind !== "RANGE" ? (
        <CardDescription>
          {t("booking.startsAt", { at: formatDateTime(target.startsAt, i18n.language) })}
        </CardDescription>
      ) : null}
      {describeItems(booking, t, i18n.language).map((line) => (
        <CardDescription key={line}>{line}</CardDescription>
      ))}
      <CardDescription>{t("booking.total", { price })}</CardDescription>
      <CardDescription>
        {t("booking.placedAt", { at: formatDateTime(booking.createdAt, i18n.language) })}
      </CardDescription>

      <div role="status" data-testid="booking-status" className="mt-4 text-sm">
        <p>{t(`booking.note.${booking.status}`)}</p>
        {booking.cancellationReason ? <p>{t(`booking.cancelledBy.${booking.cancellationReason}`)}</p> : null}
        {slow ? <p>{t("booking.slow")}</p> : null}
      </div>

      {booking.status === "PENDING_PAYMENT" ? (
        <>
          <Countdown expiresAt={booking.expiresAt} onExpire={onExpire} />
          <Payment booking={booking} price={price} />
        </>
      ) : null}
      {booking.status === "EXPIRED" || booking.status === "FAILED" ? <ChooseAgain booking={booking} /> : null}
      <Cancellation booking={booking} etag={etag} target={target} price={price} />
    </Card>
  );
}

function useSlow(status: Booking["status"]): boolean {
  const [slow, setSlow] = useState(false);
  useEffect(() => {
    setSlow(false);
    if (!isInProgress(status)) {
      return;
    }
    const timer = setTimeout(() => setSlow(true), SLOW_AFTER_MS);
    return () => clearTimeout(timer);
  }, [status]);
  return slow;
}

function Payment({ booking, price }: { booking: Booking; price: string }) {
  const { t, i18n } = useTranslation();
  const [method, setMethod] = useState<PaymentMethod>("card");
  const payment = usePay(booking.id);
  const failure = booking.paymentFailure;
  const failureKey = `booking.failure.${failure}`;

  return (
    <form
      className="mt-4 flex flex-col gap-3"
      onSubmit={(event) => {
        event.preventDefault();
        payment.pay(method);
      }}
    >
      {failure && !payment.isPending ? (
        <Alert data-testid="payment-failure" data-reason={failure}>
          {i18n.exists(failureKey) ? t(failureKey) : t("booking.failure.other", { reason: failure })}
        </Alert>
      ) : null}
      <fieldset className="flex flex-col gap-2" disabled={payment.isPending}>
        <legend className="mb-1 text-sm font-medium">{t("booking.method")}</legend>
        {PAYMENT_METHODS.map((option) => (
          <label key={option} className="flex items-center gap-2 text-sm">
            <input
              type="radio"
              name="payment-method"
              value={option}
              checked={method === option}
              onChange={() => setMethod(option)}
            />
            {t(`booking.methods.${option}`)}
          </label>
        ))}
      </fieldset>
      <p className="text-sm text-muted-foreground">{t("booking.testNotice")}</p>
      <div>
        <Button type="submit" disabled={payment.isPending}>
          {payment.isPending ? t("booking.paying") : t("booking.pay", { price })}
        </Button>
      </div>
      <RequestState request={payment} />
    </form>
  );
}

/** Süresi dolan ya da satılamayan rezervasyondan seçime dönüş: aynı bölüm ya da aynı gün açılır. */
function ChooseAgain({ booking }: { booking: Booking }) {
  const { t } = useTranslation();
  const label = t("booking.chooseAgain");
  return (
    <Button asChild variant="outline" className="mt-4">
      {booking.kind === "RANGE" ? (
        <Link
          to="/resources/$resourceId"
          params={{ resourceId: booking.resourceId }}
          search={booking.from ? { day: localDay(new Date(booking.from)) } : {}}
        >
          {label}
        </Link>
      ) : (
        <Link
          to="/events/$eventId"
          params={{ eventId: booking.eventId }}
          search={booking.kind === "QUANTITY" ? { section: booking.section } : sectionOf(booking.slots)}
        >
          {label}
        </Link>
      )}
    </Button>
  );
}

function sectionOf(slots: { section: string }[] | null | undefined): { section?: string } {
  const section = slots?.[0]?.section;
  return section ? { section } : {};
}

interface CancellationProps {
  booking: Booking;
  etag: string | null;
  target: BookingTarget;
  price: string;
}

/**
 * İptal ve iade (ADR-0094). Son an etkinliğin ya da aralığın başlangıcı; kararı yine inventory verir: reddederse
 * rezervasyon `CANCELLING`'den onaya döner ve bu söylenir.
 */
function Cancellation({ booking, etag, target, price }: CancellationProps) {
  const { t, i18n } = useTranslation();
  const [asking, setAsking] = useState(false);
  const cancellation = useCancelBooking(booking.id);
  const refused = cancellation.isSuccess && booking.status === "CONFIRMED";
  if (booking.status !== "CONFIRMED") {
    return null;
  }
  const started = target.startsAt !== undefined && new Date(target.startsAt) <= new Date();
  return (
    <div className="mt-6 flex flex-col gap-3 border-t border-border pt-4">
      {refused ? (
        <Alert tone="info" data-testid="cancel-refused">
          {t("booking.cancelRefused")}
        </Alert>
      ) : null}
      {started ? (
        <p className="text-sm">{t("booking.cancelClosed")}</p>
      ) : (
        <>
          {target.startsAt ? (
            <p className="text-sm">
              {t("booking.cancelUntil", { at: formatDateTime(target.startsAt, i18n.language) })}
            </p>
          ) : null}
          <div>
            <Button
              type="button"
              variant="outline"
              disabled={etag === null || cancellation.isPending}
              onClick={() => setAsking(true)}
            >
              {t("booking.cancel")}
            </Button>
          </div>
        </>
      )}
      <RequestState request={cancellation} />
      <ConfirmDialog
        open={asking}
        title={t("booking.cancelTitle")}
        confirmLabel={t("booking.cancelConfirm")}
        cancelLabel={t("booking.cancelKeep")}
        pending={cancellation.isPending}
        onConfirm={() => {
          if (etag !== null) {
            cancellation.cancel(etag);
          }
          setAsking(false);
        }}
        onClose={() => setAsking(false)}
      >
        <p>{t("booking.cancelBody", { price })}</p>
      </ConfirmDialog>
    </div>
  );
}
