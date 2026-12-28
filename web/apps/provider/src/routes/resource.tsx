import { formatCount, formatDateTime, formatMoney } from "@reservation/i18n";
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
import { type Resource, useCloseResource, useResource } from "../inventory.ts";

const route = getRouteApi("/resources/$resourceId");

export function ResourcePage() {
  const { t } = useTranslation();
  const { resourceId } = route.useParams();
  const resource = useResource(resourceId);
  usePageTitle(t("app.provider"), resource.data?.name);
  if (resource.isPending) {
    return <p>{t("app.loading")}</p>;
  }
  if (resource.isError) {
    return <ProblemAlert problem={resource.error} />;
  }
  return <ResourceDetail resource={resource.data} />;
}

function ResourceDetail({ resource }: { resource: Resource }) {
  const { t, i18n } = useTranslation();
  const close = useCloseResource(resource.id);
  const [confirming, setConfirming] = useState(false);
  const count = (value: number) => formatCount(value, i18n.language);
  return (
    <div className="flex flex-col gap-6">
      <Link to="/resources" className="text-sm underline">
        {t("manage.backToResources")}
      </Link>
      <Card className="flex flex-col gap-3">
        <div className="flex items-center justify-between gap-4">
          <CardTitle>{resource.name}</CardTitle>
          {resource.closedAt ? (
            <Badge data-testid="closed">
              {t("manage.closedAt", { time: formatDateTime(resource.closedAt, i18n.language) })}
            </Badge>
          ) : null}
        </div>
        <CardDescription className="mt-0">
          {t("manage.turnoverOf", { minutes: resource.turnoverMinutes })}
        </CardDescription>
        <ul className="text-sm">
          {resource.sections.map((section) => (
            <li key={section.code}>
              {t("event.section", { code: section.code })}:{" "}
              {section.standing ? t("discover.kindQuantity") : t("discover.kindSlot")},{" "}
              {t("manage.capacityOf", { count: count(section.capacity) })}
            </li>
          ))}
          {resource.rental ? (
            <li>
              {t("discover.kindRange")}:{" "}
              {t("discover.hourly", {
                price: formatMoney(
                  resource.rental.hourlyPrice.amount,
                  resource.rental.hourlyPrice.currency,
                  i18n.language,
                ),
              })}
              ;{" "}
              {t("discover.increment", {
                minutes: resource.rental.incrementMinutes,
                min: resource.rental.minMinutes,
                max: resource.rental.maxMinutes,
              })}
            </li>
          ) : null}
        </ul>
        {resource.closedAt ? null : (
          <Button
            variant="destructive"
            className="self-start"
            disabled={close.isPending}
            onClick={() => setConfirming(true)}
          >
            {t("manage.closeResource")}
          </Button>
        )}
        <ProblemAlert problem={close.error} />
      </Card>
      <ConfirmDialog
        open={confirming}
        title={t("manage.closeTitle", { name: resource.name })}
        confirmLabel={t("manage.closeResource")}
        cancelLabel={t("manage.keep")}
        pending={close.isPending}
        onClose={() => setConfirming(false)}
        onConfirm={() => close.mutate(undefined, { onSettled: () => setConfirming(false) })}
      >
        <p>{t("manage.closeConsequence")}</p>
      </ConfirmDialog>
    </div>
  );
}
