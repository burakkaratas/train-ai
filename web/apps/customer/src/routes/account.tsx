import { CSRF_COOKIE, readCookie } from "@reservation/api-client";
import { formatDateTime } from "@reservation/i18n";
import { Alert, Button, Card, CardTitle, ConfirmDialog, LogoutForm, ProblemAlert, usePageTitle } from "@reservation/ui";
import { useState } from "react";
import { useTranslation } from "react-i18next";
import { type Account, useAccount, useDeleteAccount, useExport } from "../account.ts";
import { RequestState } from "../components/request-state.tsx";

/** Hesabım (ADR-0108): kişisel veri, indirme ve silme. */
export function AccountPage() {
  const { t } = useTranslation();
  usePageTitle(t("app.customer"), t("account.title"));
  const account = useAccount();
  const deletion = useDeleteAccount();
  if (deletion.isSuccess) {
    return <Deleted />;
  }
  return (
    <div className="flex flex-col gap-6">
      <h2 className="text-lg font-semibold">{t("account.title")}</h2>
      {account.isPending ? <p>{t("app.loading")}</p> : null}
      <ProblemAlert problem={account.error} />
      {account.data ? <Profile account={account.data} /> : null}
      <Export />
      <Deletion deletion={deletion} />
    </div>
  );
}

function Profile({ account }: { account: Account }) {
  const { t, i18n } = useTranslation();
  const at = (iso?: string | null) => (iso ? formatDateTime(iso, i18n.language) : t("account.none"));
  const rows = [
    [t("account.name"), [account.firstName, account.lastName].filter(Boolean).join(" ") || t("account.none")],
    [t("account.email"), account.email ?? t("account.none")],
    [t("account.registeredAt"), at(account.registeredAt)],
    [t("account.termsAcceptedAt"), at(account.termsAcceptedAt)],
  ];
  return (
    <Card data-testid="account">
      <dl className="grid gap-x-6 gap-y-2 text-sm sm:grid-cols-[auto_1fr]">
        {rows.map(([label, value]) => (
          <div key={label} className="contents">
            <dt className="font-medium">{label}</dt>
            <dd className="break-words">{value}</dd>
          </div>
        ))}
      </dl>
    </Card>
  );
}

function Export() {
  const { t } = useTranslation();
  const exporting = useExport();
  return (
    <Card className="flex flex-col gap-3">
      <CardTitle>{t("account.export")}</CardTitle>
      <p className="text-sm">{t("account.exportDetail")}</p>
      <div>
        <Button type="button" variant="outline" disabled={exporting.isPending} onClick={() => exporting.mutate()}>
          {t("account.exportAction")}
        </Button>
      </div>
      <RequestState request={exporting} />
    </Card>
  );
}

function Deletion({ deletion }: { deletion: ReturnType<typeof useDeleteAccount> }) {
  const { t } = useTranslation();
  const [asking, setAsking] = useState(false);
  return (
    <Card className="flex flex-col gap-3">
      <CardTitle>{t("account.delete")}</CardTitle>
      <p className="text-sm">{t("account.deleteDetail")}</p>
      <div>
        <Button type="button" variant="outline" disabled={deletion.isPending} onClick={() => setAsking(true)}>
          {t("account.deleteAction")}
        </Button>
      </div>
      <RequestState request={deletion} />
      <ConfirmDialog
        open={asking}
        title={t("account.deleteTitle")}
        confirmLabel={t("account.deleteConfirm")}
        cancelLabel={t("booking.cancelKeep")}
        pending={deletion.isPending}
        onConfirm={() => {
          deletion.mutate();
          setAsking(false);
        }}
        onClose={() => setAsking(false)}
      >
        <ul className="list-disc pl-5">
          <li>{t("account.deleteMemberships")}</li>
          <li>{t("account.deleteBookings")}</li>
          <li>{t("account.deleteLogin")}</li>
        </ul>
      </ConfirmDialog>
    </Card>
  );
}

/** Oturum hâlâ açık ve kullanıcının adını taşır: çıkış onu da siler. */
function Deleted() {
  const { t } = useTranslation();
  return (
    <div className="flex flex-col gap-4">
      <Alert tone="info" data-testid="account-deleted">
        {t("account.deleted")}
      </Alert>
      <div>
        <LogoutForm action="/logout" csrfToken={readCookie(CSRF_COOKIE, document.cookie)} label={t("app.logout")} />
      </div>
    </div>
  );
}
