import { formatMoney } from "@reservation/i18n";
import { Badge, Button, Card, CardDescription, CardTitle } from "@reservation/ui";
import { Link } from "@tanstack/react-router";
import { useTranslation } from "react-i18next";
import type { Resource } from "../inventory.ts";

/** Keşfet listesinde doğrudan kiralanabilen bir kaynak: saatlik fiyat ve adım kuralları. */
export function ResourceCard({ resource }: { resource: Resource }) {
  const { t, i18n } = useTranslation();
  const rental = resource.rental;
  if (!rental) {
    return null;
  }
  return (
    <Card data-testid="resource-card" className="flex flex-col gap-2">
      <CardTitle>{resource.name}</CardTitle>
      <div className="flex flex-wrap items-center gap-2">
        <Badge>{t("discover.kindRange")}</Badge>
        <span className="text-sm text-muted-foreground">
          {t("discover.increment", {
            minutes: rental.incrementMinutes,
            min: rental.minMinutes,
            max: rental.maxMinutes,
          })}
        </span>
      </div>
      <CardDescription className="mt-0">
        {t("discover.hourly", {
          price: formatMoney(rental.hourlyPrice.amount, rental.hourlyPrice.currency, i18n.language),
        })}
      </CardDescription>
      <div className="mt-2 flex justify-end">
        <Button asChild size="sm">
          <Link to="/resources/$resourceId" params={{ resourceId: resource.id }} search={{}}>
            {t("discover.open")}
          </Link>
        </Button>
      </div>
    </Card>
  );
}
