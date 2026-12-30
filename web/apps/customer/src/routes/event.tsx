import type { Problem } from "@reservation/api-client";
import { formatDateTime, formatMoney } from "@reservation/i18n";
import { Alert, Badge, Button, Card, CardDescription, CardTitle, ProblemAlert, usePageTitle } from "@reservation/ui";
import { getRouteApi, Link } from "@tanstack/react-router";
import { useEffect, useState } from "react";
import { useTranslation } from "react-i18next";
import { HoldSummary } from "../components/hold-summary.tsx";
import { PlansLink } from "../components/plans-link.tsx";
import { QuantityPicker } from "../components/quantity-picker.tsx";
import { SeatMap } from "../components/seat-map.tsx";
import {
  type ActiveHold,
  type Event,
  isProblemWithStatus,
  MAX_PER_HOLD,
  type Price,
  type Resource,
  type Section,
  sectionKind,
  useAvailability,
  useEvent,
  useHoldQuantity,
  useHoldSlots,
  useRelease,
  useResource,
  useSectionSlots,
} from "../inventory.ts";
import { holdPrice } from "../lib/hold-price.ts";

const route = getRouteApi("/events/$eventId");

/** Etkinlik: bölüm seçimi URL'de (`?section=`); yer seçimli bölümde harita, ayakta bölümde adet. */
export function EventPage() {
  const { t, i18n } = useTranslation();
  const { eventId } = route.useParams();
  const { section } = route.useSearch();
  const navigate = route.useNavigate();
  const event = useEvent(eventId);
  usePageTitle(t("app.customer"), event.data?.name);
  const resource = useResource(event.data?.resourceId ?? "");

  if (event.isPending || (event.data && resource.isPending)) {
    return <p>{t("app.loading")}</p>;
  }
  if (event.isError || !event.data || !resource.data) {
    return <ProblemAlert problem={event.error ?? resource.error} />;
  }
  const sections = resource.data.sections;
  const current = sections.find((entry) => entry.code === section) ?? sections[0];
  const published = event.data.status === "PUBLISHED";

  return (
    <div className="flex flex-col gap-6">
      <Link to="/" search={{}} className="text-sm underline">
        {t("event.back")}
      </Link>
      <Card>
        <CardTitle>{event.data.name}</CardTitle>
        <CardDescription>
          {t("event.when", {
            start: formatDateTime(event.data.startsAt, i18n.language),
            end: formatDateTime(event.data.endsAt, i18n.language),
          })}
        </CardDescription>
        <CardDescription>{resource.data.name}</CardDescription>
        <PlansLink provider={event.data.providerId} />
        {!published ? (
          <Alert tone="info" className="mt-3">
            {t("event.notPublished")}
          </Alert>
        ) : null}
      </Card>

      <nav aria-label={t("event.sections")} className="flex flex-wrap gap-2">
        {sections.map((entry) => (
          <Button
            key={entry.code}
            type="button"
            size="sm"
            variant={entry.code === current?.code ? "default" : "outline"}
            aria-pressed={entry.code === current?.code}
            onClick={() => navigate({ search: { section: entry.code }, replace: true })}
          >
            {t("event.section", { code: entry.code })}
            <Badge className="ml-1">
              {sectionKind(entry) === "slot" ? t("discover.kindSlot") : t("discover.kindQuantity")}
            </Badge>
          </Button>
        ))}
      </nav>

      {current && published ? (
        sectionKind(current) === "slot" ? (
          <SlotSection event={event.data} section={current} />
        ) : (
          <QuantitySection event={event.data} resource={resource.data} section={current} />
        )
      ) : null}
    </div>
  );
}

function priceOf(event: Event, section: string): Price | undefined {
  return event.prices.find((entry) => entry.section === section)?.price;
}

function SlotSection({ event, section }: { event: Event; section: Section }) {
  const { t, i18n } = useTranslation();
  const slots = useSectionSlots(event.id, section.code);
  const hold = useHoldSlots(event.id, section.code);
  const [selected, setSelected] = useState<ReadonlySet<string>>(new Set());
  const [active, setActive] = useState<ActiveHold | null>(null);
  const [conflict, setConflict] = useState<Problem | null>(null);
  const release = useRelease(async () => {
    setActive(null);
    await slots.refetch();
  });

  // Tazelenen haritada artık boş olmayan seçimler düşer (409 sonrası "seçimin tazelendi").
  useEffect(() => {
    if (!slots.data) {
      return;
    }
    const open = new Set(slots.data.slots.filter((slot) => slot.status === "AVAILABLE").map((slot) => slot.id));
    setSelected((previous) => {
      const next = new Set([...previous].filter((id) => open.has(id)));
      return next.size === previous.size ? previous : next;
    });
  }, [slots.data]);

  if (slots.isPending) {
    return <p>{t("app.loading")}</p>;
  }
  if (slots.isError || !slots.data) {
    return <ProblemAlert problem={slots.error} />;
  }
  const price = slots.data.price ?? priceOf(event, section.code) ?? { amount: 0, currency: "TRY" };

  const toggle = (slotId: string) => {
    setConflict(null);
    setSelected((previous) => {
      const next = new Set(previous);
      if (next.has(slotId)) {
        next.delete(slotId);
      } else if (next.size < MAX_PER_HOLD) {
        next.add(slotId);
      }
      return next;
    });
  };

  const submit = () => {
    const slotIds = [...selected];
    hold.mutate(slotIds, {
      onSuccess: (result) => {
        setConflict(null);
        setSelected(new Set());
        setActive({
          location: { kind: "slot", eventId: event.id, holdId: result.id },
          expiresAt: result.expiresAt,
          ...holdPrice({ amount: price.amount * slotIds.length, currency: price.currency }, result.price),
          description: t("hold.slots", { count: slotIds.length }),
        });
      },
      onError: (error) => {
        if (isProblemWithStatus(error, 409)) {
          setConflict({ ...error, detail: t("event.takenRefresh", { detail: error.detail ?? "" }) });
        } else {
          setConflict(error as Problem);
        }
      },
    });
  };

  return (
    <Card className="flex flex-col gap-4">
      <CardTitle>{t("event.section", { code: section.code })}</CardTitle>
      <CardDescription className="mt-0">
        {t("event.price", { price: formatMoney(price.amount, price.currency, i18n.language) })}
      </CardDescription>
      <SeatMap
        sectionCode={section.code}
        slots={slots.data.slots}
        price={price}
        selected={selected}
        max={MAX_PER_HOLD}
        onToggle={toggle}
      />
      <p aria-live="polite" className="text-sm" data-testid="selection">
        {selected.size === 0
          ? t("event.selectedNone")
          : t("event.selected", { count: selected.size, max: MAX_PER_HOLD })}
        {selected.size >= MAX_PER_HOLD ? ` ${t("event.maxReached", { max: MAX_PER_HOLD })}` : ""}
      </p>
      <ProblemAlert problem={conflict} />
      <div>
        <Button type="button" onClick={submit} disabled={selected.size === 0 || hold.isPending}>
          {hold.isPending ? t("event.holding") : t("event.hold")}
        </Button>
      </div>
      {active ? (
        <HoldSummary hold={active} onRelease={() => release.mutate(active.location)} releasing={release.isPending} />
      ) : null}
      <ProblemAlert problem={release.error} />
    </Card>
  );
}

function QuantitySection({ event, resource, section }: { event: Event; resource: Resource; section: Section }) {
  const { t, i18n } = useTranslation();
  const availability = useAvailability(event.id, section.code);
  const hold = useHoldQuantity(event.id, section.code);
  const [quantity, setQuantity] = useState(1);
  const [active, setActive] = useState<ActiveHold | null>(null);
  const [problem, setProblem] = useState<Problem | null>(null);
  const release = useRelease(async () => {
    setActive(null);
    await availability.refetch();
  });

  if (availability.isPending) {
    return <p>{t("app.loading")}</p>;
  }
  if (availability.isError || !availability.data) {
    return <ProblemAlert problem={availability.error} />;
  }
  const available = availability.data.available;
  const max = Math.max(1, Math.min(MAX_PER_HOLD, available));
  const price = priceOf(event, section.code) ?? { amount: 0, currency: "TRY" };
  const current = Math.min(quantity, max);

  const submit = () => {
    hold.mutate(current, {
      onSuccess: (result) => {
        setProblem(null);
        setActive({
          location: { kind: "quantity", eventId: event.id, section: section.code, holdId: result.id },
          expiresAt: result.expiresAt,
          ...holdPrice({ amount: price.amount * result.quantity, currency: price.currency }, result.price),
          description: t("hold.quantity", { count: result.quantity, section: section.code }),
        });
      },
      onError: (error) => {
        if (isProblemWithStatus(error, 409)) {
          setProblem({ ...error, detail: t("event.takenRefresh", { detail: error.detail ?? "" }) });
        } else {
          setProblem(error as Problem);
        }
      },
    });
  };

  return (
    <Card className="flex flex-col gap-4">
      <CardTitle>{t("event.section", { code: section.code })}</CardTitle>
      <CardDescription className="mt-0">
        {t("event.price", { price: formatMoney(price.amount, price.currency, i18n.language) })}
      </CardDescription>
      <p className="text-sm" data-testid="remaining">
        {t("event.remaining", { available, capacity: section.capacity ?? resource.capacity })}
      </p>
      <QuantityPicker value={current} max={max} onChange={setQuantity} />
      <ProblemAlert problem={problem} />
      <div>
        <Button type="button" onClick={submit} disabled={available === 0 || hold.isPending}>
          {hold.isPending ? t("event.holding") : t("event.hold")}
        </Button>
      </div>
      {active ? (
        <HoldSummary hold={active} onRelease={() => release.mutate(active.location)} releasing={release.isPending} />
      ) : null}
      <ProblemAlert problem={release.error} />
    </Card>
  );
}
