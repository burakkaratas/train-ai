import { describeFee, describePerks, formatDateTime, formatMoney } from "@reservation/i18n";
import {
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
import { useState } from "react";
import { useTranslation } from "react-i18next";
import type { PaymentMethod } from "../bookings.ts";
import { PaymentFailure } from "../components/payment-failure.tsx";
import { PaymentMethods } from "../components/payment-methods.tsx";
import { PerkList } from "../components/perk-list.tsx";
import { RequestState } from "../components/request-state.tsx";
import { type Membership, useCancelMembership, useMembership, usePlan, useRetryPayment } from "../memberships.ts";

const route = getRouteApi("/memberships/$membershipId");

/** Bir üyelik: ücretin sonucu, yenileme, yeniden ödeme ve iptal; ne gösterileceğini sunucudaki durum söyler. */
export function MembershipPage() {
  const { t } = useTranslation();
  const { membershipId } = route.useParams();
  const membership = useMembership(membershipId);
  return (
    <div className="flex flex-col gap-6">
      <Link to="/memberships" className="text-sm underline">
        {t("membership.back")}
      </Link>
      {membership.isPending ? <p>{t("app.loading")}</p> : null}
      {membership.data ? (
        <MembershipDetail key={membershipId} membership={membership.data} />
      ) : (
        <ProblemAlert problem={membership.error} />
      )}
    </div>
  );
}

function MembershipDetail({ membership }: { membership: Membership }) {
  const { t, i18n } = useTranslation();
  const plan = usePlan(membership.planId);
  const name = plan.data?.name ?? t("membership.untitled");
  usePageTitle(t("app.customer"), name);
  const unpaid = membership.status === "PENDING_PAYMENT" || membership.status === "PAST_DUE";
  return (
    <Card
      data-testid="membership-detail"
      data-status={membership.status}
      data-in-progress={membership.paymentInProgress}
      className="flex flex-col gap-3"
    >
      <div className="flex items-start justify-between gap-3">
        <CardTitle>{name}</CardTitle>
        <Badge>{t(`membership.status.${membership.status}`)}</Badge>
      </div>
      <CardDescription className="mt-0">{describeFee(membership.plan, t, i18n.language)}</CardDescription>
      <PerkList perks={describePerks(membership.plan, t)} />
      <div role="status" data-testid="membership-status" className="text-sm">
        <MembershipPeriod membership={membership} />
      </div>
      <Renewal membership={membership} />
      {unpaid && !membership.paymentInProgress ? <Payment membership={membership} /> : null}
      <Cancellation membership={membership} />
    </Card>
  );
}

/** Üyeliğin şimdi nerede olduğu, tek cümle: ücret bekleniyor, ne zamana kadar sürüyor, bitti. */
export function MembershipPeriod({ membership }: { membership: Membership }) {
  const { t, i18n } = useTranslation();
  const at = (iso: string | null | undefined) => (iso ? formatDateTime(iso, i18n.language) : "");
  const text = () => {
    if (membership.paymentInProgress) {
      return t("membership.note.paying");
    }
    switch (membership.status) {
      case "PENDING_PAYMENT":
        return t("membership.note.unpaid", { at: at(membership.payBy) });
      case "PAST_DUE":
        return t("membership.note.pastDue", { at: at(membership.payBy) });
      case "ACTIVE":
        return membership.cancelRequestedAt
          ? t("membership.note.ending", { at: at(membership.validUntil) })
          : t("membership.note.renews", { at: at(membership.validUntil) });
      case "EXPIRED":
      case "CANCELED":
        return t("membership.note.ended");
    }
  };
  return <p className="text-sm">{text()}</p>;
}

/** Yenilemede geçilecek sürüm farklıysa (ADR-0106) yeni koşullar dönem bitmeden görünür. */
function Renewal({ membership }: { membership: Membership }) {
  const { t, i18n } = useTranslation();
  const { renewal, plan } = membership;
  if (!renewal || renewal.number === plan.number || membership.cancelRequestedAt) {
    return null;
  }
  return (
    <div data-testid="renewal" className="rounded-md border border-border p-3 text-sm">
      <p className="font-medium">{t("membership.newTerms")}</p>
      <p>{describeFee(renewal, t, i18n.language)}</p>
      <PerkList perks={describePerks(renewal, t)} />
    </div>
  );
}

function Payment({ membership }: { membership: Membership }) {
  const { t, i18n } = useTranslation();
  const [method, setMethod] = useState<PaymentMethod>("card");
  const payment = useRetryPayment(membership.id);
  const { amount, currency } = membership.plan;
  return (
    <form
      className="flex flex-col gap-3"
      onSubmit={(event) => {
        event.preventDefault();
        payment.pay(method);
      }}
    >
      {membership.paymentFailure && !payment.isPending ? <PaymentFailure reason={membership.paymentFailure} /> : null}
      <PaymentMethods value={method} onChange={setMethod} disabled={payment.isPending} />
      <div>
        <Button type="submit" disabled={payment.isPending}>
          {payment.isPending
            ? t("booking.paying")
            : t("booking.pay", { price: formatMoney(amount, currency, i18n.language) })}
        </Button>
      </div>
      <RequestState request={payment} />
    </form>
  );
}

function Cancellation({ membership }: { membership: Membership }) {
  const { t, i18n } = useTranslation();
  const [asking, setAsking] = useState(false);
  const cancellation = useCancelMembership(membership.id);
  const ended = membership.status === "EXPIRED" || membership.status === "CANCELED";
  if (ended || membership.cancelRequestedAt || membership.paymentInProgress) {
    return null;
  }
  return (
    <div className="mt-3 flex flex-col gap-3 border-t border-border pt-4">
      <div>
        <Button type="button" variant="outline" disabled={cancellation.isPending} onClick={() => setAsking(true)}>
          {t("membership.cancel")}
        </Button>
      </div>
      <RequestState request={cancellation} />
      <ConfirmDialog
        open={asking}
        title={t("membership.cancelTitle")}
        confirmLabel={t("membership.cancelConfirm")}
        cancelLabel={t("booking.cancelKeep")}
        pending={cancellation.isPending}
        onConfirm={() => {
          cancellation.mutate();
          setAsking(false);
        }}
        onClose={() => setAsking(false)}
      >
        <p>
          {membership.status === "ACTIVE" && membership.validUntil
            ? t("membership.cancelAtPeriodEnd", { at: formatDateTime(membership.validUntil, i18n.language) })
            : t("membership.cancelNow")}
        </p>
      </ConfirmDialog>
    </div>
  );
}
