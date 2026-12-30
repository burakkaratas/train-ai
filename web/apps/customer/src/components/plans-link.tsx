import { Link } from "@tanstack/react-router";
import { useTranslation } from "react-i18next";

/** Etkinlik ya da kaynak sayfasından o sağlayıcının planlarına: indirim ve erken erişim onun satışlarında geçer. */
export function PlansLink({ provider }: { provider: string }) {
  const { t } = useTranslation();
  return (
    <Link to="/plans" search={{ provider }} className="mt-2 inline-block text-sm underline">
      {t("plan.link")}
    </Link>
  );
}
