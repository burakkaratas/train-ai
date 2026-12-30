import { describeFee } from "@reservation/i18n";
import { Badge, Button, Card, CardDescription, ProblemAlert, usePageTitle } from "@reservation/ui";
import { Link } from "@tanstack/react-router";
import { useTranslation } from "react-i18next";
import { type Membership, useMemberships, usePlan } from "../memberships.ts";
import { MembershipPeriod } from "./membership.tsx";

/** Üyeliklerim: yeniden eskiye, bitenler dahil. */
export function MembershipsPage() {
  const { t } = useTranslation();
  usePageTitle(t("app.customer"), t("membership.mine"));
  const memberships = useMemberships();
  const items = memberships.data?.pages.flatMap((page) => page.items) ?? [];
  return (
    <div className="flex flex-col gap-4">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <h2 className="text-lg font-semibold">{t("membership.mine")}</h2>
        <Link to="/plans" search={{}} className="text-sm underline">
          {t("plan.all")}
        </Link>
      </div>
      {memberships.isPending ? <p>{t("app.loading")}</p> : null}
      {memberships.isSuccess && items.length === 0 ? <p>{t("membership.empty")}</p> : null}
      <ul className="flex flex-col gap-3">
        {items.map((membership) => (
          <MembershipRow key={membership.id} membership={membership} />
        ))}
      </ul>
      <ProblemAlert problem={memberships.error} />
      {memberships.hasNextPage ? (
        <div>
          <Button
            type="button"
            variant="outline"
            disabled={memberships.isFetchingNextPage}
            onClick={() => memberships.fetchNextPage()}
          >
            {t("discover.more")}
          </Button>
        </div>
      ) : null}
    </div>
  );
}

function MembershipRow({ membership }: { membership: Membership }) {
  const { t, i18n } = useTranslation();
  const plan = usePlan(membership.planId);
  return (
    <li>
      <Card
        data-testid="membership"
        data-membership-id={membership.id}
        className="flex flex-wrap items-start justify-between gap-3"
      >
        <div>
          <Link
            to="/memberships/$membershipId"
            params={{ membershipId: membership.id }}
            className="font-semibold underline underline-offset-4"
          >
            {plan.data?.name ?? t("membership.untitled")}
          </Link>
          <CardDescription>{describeFee(membership.plan, t, i18n.language)}</CardDescription>
          <MembershipPeriod membership={membership} />
        </div>
        <Badge>{t(`membership.status.${membership.status}`)}</Badge>
      </Card>
    </li>
  );
}
