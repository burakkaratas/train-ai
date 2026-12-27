import { isNetworkError } from "@reservation/api-client";
import { Alert, ProblemAlert } from "@reservation/ui";
import { useTranslation } from "react-i18next";

interface Request {
  isPending: boolean;
  isPaused: boolean;
  failureCount: number;
  error: unknown;
}

/** Yazan isteğin hâli: bağlantı bekliyor, yeniden deneniyor ya da hata. Yolundaysa hiçbir şey göstermez. */
export function RequestState({ request }: { request: Request }) {
  const { t } = useTranslation();
  if (request.isPaused) {
    return (
      <Alert tone="info" className="mt-3" data-testid="offline">
        {t("booking.offline")}
      </Alert>
    );
  }
  if (request.isPending) {
    return request.failureCount > 0 ? (
      <Alert tone="info" className="mt-3" data-testid="retrying">
        {t("booking.retrying")}
      </Alert>
    ) : null;
  }
  return request.error ? (
    <div className="mt-3">
      <ProblemAlert problem={isNetworkError(request.error) ? { detail: t("booking.network") } : request.error} />
    </div>
  ) : null;
}
