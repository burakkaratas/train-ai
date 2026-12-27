import { Badge } from "@reservation/ui";
import { useTranslation } from "react-i18next";
import type { Event } from "../inventory.ts";

/** Durum metinle söylenir; renk yalnızca destek. */
const TONE: Record<Event["status"], string> = {
  DRAFT: "",
  PUBLISHED: "border-green-300 bg-green-50 text-green-900",
  CANCELLED: "border-red-300 bg-red-50 text-red-800",
};

export function EventStatusBadge({ status }: { status: Event["status"] }) {
  const { t } = useTranslation();
  const label = {
    DRAFT: t("manage.statusDraft"),
    PUBLISHED: t("manage.statusPublished"),
    CANCELLED: t("manage.statusCancelled"),
  } as const;
  return (
    <Badge data-testid="event-status" className={TONE[status]}>
      {label[status]}
    </Badge>
  );
}
