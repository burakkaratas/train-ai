import { formatCount } from "@reservation/i18n";
import { Badge, Button, Card, ProblemAlert, usePageTitle } from "@reservation/ui";
import { Link } from "@tanstack/react-router";
import { useTranslation } from "react-i18next";
import { useOwnResources } from "../inventory.ts";

/** Sağlayıcının kendi kaynakları, yeniden eskiye; kapatılmışlar dahil. */
export function Resources() {
  const { t, i18n } = useTranslation();
  usePageTitle(t("app.provider"), t("manage.resources"));
  const resources = useOwnResources();
  const items = resources.data?.pages.flatMap((page) => page.items) ?? [];
  return (
    <div className="flex flex-col gap-4">
      <div className="flex items-center justify-between">
        <h2 className="text-xl font-semibold">{t("manage.resources")}</h2>
        <Button asChild>
          <Link to="/resources/new">{t("manage.newResource")}</Link>
        </Button>
      </div>
      {resources.isPending ? <p>{t("app.loading")}</p> : null}
      <ProblemAlert problem={resources.error} />
      {resources.isSuccess && items.length === 0 ? <p>{t("manage.noResources")}</p> : null}
      {items.length > 0 ? (
        <Card className="p-0">
          <ul aria-label={t("manage.resources")} className="divide-y divide-border">
            {items.map((resource) => (
              <li key={resource.id} className="flex items-center justify-between gap-4 px-4 py-3">
                <div className="min-w-0">
                  <Link
                    to="/resources/$resourceId"
                    params={{ resourceId: resource.id }}
                    className="block truncate font-medium underline"
                  >
                    {resource.name}
                  </Link>
                  <span className="text-sm text-muted-foreground">
                    {t("manage.capacityOf", { count: formatCount(resource.capacity, i18n.language) })}
                  </span>
                </div>
                <div className="flex gap-2">
                  {resource.rental ? <Badge>{t("discover.kindRange")}</Badge> : null}
                  {resource.closedAt ? <Badge>{t("manage.closed")}</Badge> : null}
                </div>
              </li>
            ))}
          </ul>
        </Card>
      ) : null}
      {resources.hasNextPage ? (
        <Button
          variant="outline"
          disabled={resources.isFetchingNextPage}
          onClick={() => void resources.fetchNextPage()}
        >
          {t("discover.more")}
        </Button>
      ) : null}
    </div>
  );
}
