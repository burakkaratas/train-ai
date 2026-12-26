import { Button } from "./button.tsx";

export interface LogoutFormProps {
  /** web-bff'in çıkış yolu (`/logout`): POST, CSRF belirteci gövdede. */
  action: string;
  /** `XSRF-TOKEN` çerezinin değeri; yoksa düğme kapalı (belirteçsiz POST 403 alır). */
  csrfToken: string | undefined;
  label: string;
}

/**
 * Çıkış bir HTML formu, XHR değil (ADR-0096): web-bff Keycloak'ın çıkış adresine yönlendirir, tarayıcı oradan uygulamanın
 * köküne döner; fetch bu çapraz köken yönlendirmeyi izleyemezdi.
 */
export function LogoutForm({ action, csrfToken, label }: LogoutFormProps) {
  return (
    <form method="post" action={action} data-slot="logout-form">
      <input type="hidden" name="_csrf" value={csrfToken ?? ""} />
      <Button type="submit" variant="outline" size="sm" disabled={!csrfToken}>
        {label}
      </Button>
    </form>
  );
}
