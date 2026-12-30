import { formatMoney } from "@reservation/i18n";
import { Button, Card, CardDescription, CardTitle } from "@reservation/ui";
import { useNavigate } from "@tanstack/react-router";
import { useState } from "react";
import { useTranslation } from "react-i18next";
import { usePlaceBooking } from "../bookings.ts";
import type { ActiveHold } from "../inventory.ts";
import { Countdown } from "./countdown.tsx";
import { RequestState } from "./request-state.tsx";

export interface HoldSummaryProps {
  hold: ActiveHold;
  onRelease: () => void;
  releasing: boolean;
}

/**
 * Tutma özeti: ne tutuldu, kaç dakika kaldı, toplam. "Ödemeye geç" tutmayı rezervasyona çevirir ve onun sayfasına
 * gider: bundan sonrası sunucuda durur, sayfa yenilense de kaybolmaz (ADR-0099).
 */
export function HoldSummary({ hold, onRelease, releasing }: HoldSummaryProps) {
  const { t, i18n } = useTranslation();
  const navigate = useNavigate();
  const place = usePlaceBooking();
  const [expired, setExpired] = useState(false);
  const checkout = () =>
    place.mutate(hold.location, {
      onSuccess: (booking) => navigate({ to: "/bookings/$bookingId", params: { bookingId: booking.id } }),
    });

  return (
    <Card data-testid="hold-summary" className="mt-6">
      <CardTitle>{t("hold.title")}</CardTitle>
      <CardDescription>{hold.description}</CardDescription>
      {hold.discount ? (
        <CardDescription data-testid="hold-discount">
          {t("hold.discount", {
            price: formatMoney(hold.discount.amount, hold.discount.currency, i18n.language),
          })}
        </CardDescription>
      ) : null}
      <CardDescription>
        {t("hold.price", { price: formatMoney(hold.price.amount, hold.price.currency, i18n.language) })}
      </CardDescription>
      <Countdown key={hold.expiresAt} expiresAt={hold.expiresAt} onExpire={() => setExpired(true)} />
      <div className="mt-4 flex gap-3">
        <Button type="button" variant="outline" onClick={onRelease} disabled={releasing || expired || place.isPending}>
          {releasing ? t("hold.releasing") : t("hold.release")}
        </Button>
        <Button type="button" onClick={checkout} disabled={releasing || expired || place.isPending}>
          {place.isPending ? t("booking.checkingOut") : t("booking.checkout")}
        </Button>
      </div>
      <RequestState request={place} />
    </Card>
  );
}
