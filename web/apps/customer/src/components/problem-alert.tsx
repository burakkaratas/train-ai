import { isProblem, type Problem } from "@reservation/api-client";
import { Alert } from "@reservation/ui";
import { useTranslation } from "react-i18next";

/** Sunucunun sorun gövdesi (ADR-0016): `detail` kullanıcının dilinde gelir, olduğu gibi gösterilir; `traceId` yanında. */
export function ProblemAlert({ problem: error, prefix }: { problem: unknown; prefix?: string }) {
  const { t } = useTranslation();
  if (!error) {
    return null;
  }
  const problem: Problem = isProblem(error) ? error : { title: error instanceof Error ? error.message : String(error) };
  const detail = problem.detail ?? t("problem.fallback", { status: problem.status ?? "?" });
  return (
    <Alert data-testid="problem" data-error-code={problem.errorCode}>
      <p className="font-medium">{t("problem.title")}</p>
      <p>{prefix ? `${prefix} ${detail}` : detail}</p>
      {problem.traceId ? (
        <p className="mt-1 text-xs text-muted-foreground">{t("error.traceId", { traceId: problem.traceId })}</p>
      ) : null}
    </Alert>
  );
}
