import {
  Button,
  Card,
  CardDescription,
  CardTitle,
  Field,
  Input,
  NativeSelect,
  ProblemAlert,
  usePageTitle,
} from "@reservation/ui";
import { Link, useNavigate } from "@tanstack/react-router";
import { type FormEvent, useState } from "react";
import { useTranslation } from "react-i18next";
import { useCreateEvent, useOwnResources } from "../inventory.ts";
import { CURRENCY, type EventDraft, toEvent } from "../lib/drafts.ts";

const EMPTY: EventDraft = { name: "", resourceId: "", startsAt: "", endsAt: "", prices: {} };

/** Taslak etkinlik: kaynak seçilince her bölümü için bir fiyat alanı çıkar (ADR-0031: her bölümün fiyatı olmalı). */
export function NewEvent() {
  const { t } = useTranslation();
  usePageTitle(t("app.provider"), t("manage.newEvent"));
  const navigate = useNavigate();
  const resources = useOwnResources({ limit: 100 });
  const create = useCreateEvent();
  const [draft, setDraft] = useState(EMPTY);
  // Yalnızca etkinlik açılabilenler: kapatılmamış ve bölümü olan (INV-BUS-0015).
  const usable = (resources.data?.pages.flatMap((page) => page.items) ?? []).filter(
    (resource) => !resource.closedAt && resource.sections.length > 0,
  );
  const sections = usable.find((resource) => resource.id === draft.resourceId)?.sections ?? [];

  function submit(event: FormEvent) {
    event.preventDefault();
    create.mutate(
      toEvent(
        draft,
        sections.map((section) => section.code),
      ),
      { onSuccess: (created) => void navigate({ to: "/events/$eventId", params: { eventId: created.id } }) },
    );
  }

  if (resources.isPending) {
    return <p>{t("app.loading")}</p>;
  }
  if (resources.isError) {
    return <ProblemAlert problem={resources.error} />;
  }
  if (usable.length === 0) {
    return (
      <Card>
        <CardTitle>{t("manage.newEvent")}</CardTitle>
        <CardDescription>{t("manage.needResource")}</CardDescription>
        <Button asChild className="mt-4">
          <Link to="/resources/new">{t("manage.newResource")}</Link>
        </Button>
      </Card>
    );
  }
  return (
    <Card>
      <CardTitle>{t("manage.newEvent")}</CardTitle>
      <CardDescription>{t("manage.draftHint")}</CardDescription>
      <form aria-label={t("manage.newEvent")} onSubmit={submit} className="mt-4 flex max-w-lg flex-col gap-4">
        <Field label={t("manage.name")}>
          {(id) => (
            <Input
              id={id}
              required
              maxLength={200}
              value={draft.name}
              onChange={(event) => setDraft({ ...draft, name: event.target.value })}
            />
          )}
        </Field>
        <Field label={t("manage.resource")}>
          {(id) => (
            <NativeSelect
              id={id}
              required
              value={draft.resourceId}
              onChange={(event) => setDraft({ ...draft, resourceId: event.target.value, prices: {} })}
            >
              <option value="">{t("manage.choose")}</option>
              {usable.map((resource) => (
                <option key={resource.id} value={resource.id}>
                  {resource.name}
                </option>
              ))}
            </NativeSelect>
          )}
        </Field>
        <div className="flex flex-wrap gap-4">
          <Field label={t("manage.startsAt")}>
            {(id) => (
              <Input
                id={id}
                type="datetime-local"
                required
                value={draft.startsAt}
                onChange={(event) => setDraft({ ...draft, startsAt: event.target.value })}
              />
            )}
          </Field>
          <Field label={t("manage.endsAt")}>
            {(id) => (
              <Input
                id={id}
                type="datetime-local"
                required
                min={draft.startsAt || undefined}
                value={draft.endsAt}
                onChange={(event) => setDraft({ ...draft, endsAt: event.target.value })}
              />
            )}
          </Field>
        </div>
        {sections.map((section) => (
          <Field key={section.code} label={t("manage.priceOf", { section: section.code, currency: CURRENCY })}>
            {(id) => (
              <Input
                id={id}
                type="number"
                required
                min={0}
                step="0.01"
                value={draft.prices[section.code] ?? ""}
                onChange={(event) =>
                  setDraft({ ...draft, prices: { ...draft.prices, [section.code]: event.target.value } })
                }
                className="w-40"
              />
            )}
          </Field>
        ))}
        <ProblemAlert problem={create.error} />
        <Button type="submit" disabled={create.isPending} className="self-start">
          {t("manage.saveDraft")}
        </Button>
      </form>
    </Card>
  );
}
