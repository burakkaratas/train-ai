import { describeFee, describePerks, formatDateTime } from "@reservation/i18n";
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
import { type FormEvent, useState } from "react";
import { useTranslation } from "react-i18next";
import { PlanTermsFields } from "../components/plan-terms-fields.tsx";
import { toTerms, toTermsDraft } from "../lib/drafts.ts";
import {
  type Member,
  type PlanTermsBody,
  usePlan,
  usePlanCommand,
  usePlanMembers,
  type VersionedPlan,
} from "../membership.ts";

const route = getRouteApi("/plans/$planId");

export function PlanPage() {
  const { t } = useTranslation();
  const { planId } = route.useParams();
  const plan = usePlan(planId);
  usePageTitle(t("app.provider"), plan.data?.plan.name);
  if (plan.isPending) {
    return <p>{t("app.loading")}</p>;
  }
  if (plan.isError) {
    return <ProblemAlert problem={plan.error} />;
  }
  return <PlanDetail current={plan.data} />;
}

function PlanDetail({ current }: { current: VersionedPlan }) {
  const { t, i18n } = useTranslation();
  const { plan } = current;
  const command = usePlanCommand(current);
  const [confirming, setConfirming] = useState(false);
  return (
    <div className="flex flex-col gap-6">
      <Link to="/plans" className="text-sm underline">
        {t("manage.backToPlans")}
      </Link>
      <Card className="flex flex-col gap-3">
        <div className="flex items-center justify-between gap-4">
          <CardTitle>{plan.name}</CardTitle>
          <Badge data-testid="plan-status">
            {plan.closedAt
              ? t("manage.closedAt", { time: formatDateTime(plan.closedAt, i18n.language) })
              : t("manage.planOpen")}
          </Badge>
        </div>
        <CardDescription className="mt-0" data-testid="plan-terms">
          {t("manage.version", { number: plan.current.number })}: {describeFee(plan.current, t, i18n.language)}
        </CardDescription>
        <ul className="text-sm">
          {describePerks(plan.current, t).map((perk) => (
            <li key={perk}>{perk}</li>
          ))}
        </ul>
        {plan.closedAt ? null : (
          <Button
            variant="destructive"
            className="self-start"
            disabled={command.isPending}
            onClick={() => setConfirming(true)}
          >
            {t("manage.closePlan")}
          </Button>
        )}
        <ProblemAlert problem={command.error} />
      </Card>
      {plan.closedAt ? null : (
        <NewVersion
          // Yayınlanınca form yeni sürümün koşullarıyla baştan kurulur.
          key={plan.current.number}
          current={plan.current}
          pending={command.isPending}
          onSubmit={(terms) => command.mutate({ type: "publish", terms })}
        />
      )}
      <Members planId={plan.id} />
      <ConfirmDialog
        open={confirming}
        title={t("manage.closePlanTitle", { name: plan.name })}
        confirmLabel={t("manage.closePlan")}
        cancelLabel={t("manage.keep")}
        pending={command.isPending}
        onClose={() => setConfirming(false)}
        onConfirm={() => command.mutate({ type: "close" }, { onSettled: () => setConfirming(false) })}
      >
        <p>{t("manage.closePlanConsequence")}</p>
      </ConfirmDialog>
    </div>
  );
}

function NewVersion({
  current,
  pending,
  onSubmit,
}: {
  current: VersionedPlan["plan"]["current"];
  pending: boolean;
  onSubmit: (terms: PlanTermsBody) => void;
}) {
  const { t } = useTranslation();
  const [terms, setTerms] = useState(() => toTermsDraft(current));
  function submit(event: FormEvent) {
    event.preventDefault();
    onSubmit(toTerms(terms));
  }
  return (
    <Card>
      <CardTitle>{t("manage.newVersion")}</CardTitle>
      <CardDescription>{t("manage.newVersionHint")}</CardDescription>
      <form aria-label={t("manage.newVersion")} onSubmit={submit} className="mt-4 flex flex-col gap-4">
        <PlanTermsFields terms={terms} onChange={setTerms} />
        <Button type="submit" variant="outline" className="self-start" disabled={pending}>
          {t("manage.publishVersion")}
        </Button>
      </form>
    </Card>
  );
}

/** Üyeler (ADR-0107): kim oldukları yok, yalnızca üyeliğin kendisi. */
function Members({ planId }: { planId: string }) {
  const { t } = useTranslation();
  const members = usePlanMembers(planId);
  const items = members.data?.pages.flatMap((page) => page.items) ?? [];
  return (
    <Card data-testid="members" className="flex flex-col gap-3">
      <div>
        <CardTitle>{t("manage.members")}</CardTitle>
        <CardDescription>{t("manage.membersHint")}</CardDescription>
      </div>
      {members.isPending ? <p>{t("app.loading")}</p> : null}
      <ProblemAlert problem={members.error} />
      {members.isSuccess && items.length === 0 ? <p className="text-sm">{t("manage.noMembers")}</p> : null}
      <ul className="divide-y divide-border">
        {items.map((member) => (
          <MemberRow key={member.id} member={member} />
        ))}
      </ul>
      {members.hasNextPage ? (
        <Button
          variant="outline"
          className="self-start"
          disabled={members.isFetchingNextPage}
          onClick={() => void members.fetchNextPage()}
        >
          {t("discover.more")}
        </Button>
      ) : null}
    </Card>
  );
}

function MemberRow({ member }: { member: Member }) {
  const { t, i18n } = useTranslation();
  const at = (iso: string) => formatDateTime(iso, i18n.language);
  const ended = member.status === "EXPIRED" || member.status === "CANCELED";
  const facts = [
    t("manage.version", { number: member.planVersion }),
    ...(member.startedAt ? [t("manage.memberSince", { at: at(member.startedAt) })] : []),
    ...(member.validUntil ? [t("manage.memberUntil", { at: at(member.validUntil) })] : []),
    ...(member.cancelRequested && !ended ? [t("manage.memberLeaving")] : []),
  ];
  return (
    <li data-testid="member" data-member-id={member.id} className="flex items-start justify-between gap-4 py-3 text-sm">
      <div className="min-w-0">
        <p className="break-all font-mono text-xs">{member.id}</p>
        <p className="text-muted-foreground">{facts.join(" · ")}</p>
      </div>
      <Badge>{t(`membership.status.${member.status}`)}</Badge>
    </li>
  );
}
