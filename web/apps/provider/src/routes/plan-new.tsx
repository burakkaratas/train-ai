import { Button, Card, CardDescription, CardTitle, Field, Input, ProblemAlert, usePageTitle } from "@reservation/ui";
import { useNavigate } from "@tanstack/react-router";
import { type FormEvent, useState } from "react";
import { useTranslation } from "react-i18next";
import { PlanTermsFields } from "../components/plan-terms-fields.tsx";
import { NEW_TERMS, toTerms } from "../lib/drafts.ts";
import { useOpenPlan } from "../membership.ts";

/** Yeni plan. Taslağı yok (ADR-0103): açılınca 1. sürümüyle üye alır. */
export function NewPlan() {
  const { t } = useTranslation();
  usePageTitle(t("app.provider"), t("manage.newPlan"));
  const navigate = useNavigate();
  const open = useOpenPlan();
  const [name, setName] = useState("");
  const [terms, setTerms] = useState(NEW_TERMS);
  function submit(event: FormEvent) {
    event.preventDefault();
    open.mutate(
      { name: name.trim(), terms: toTerms(terms) },
      { onSuccess: ({ plan }) => void navigate({ to: "/plans/$planId", params: { planId: plan.id } }) },
    );
  }
  return (
    <Card>
      <CardTitle>{t("manage.newPlan")}</CardTitle>
      <CardDescription>{t("manage.planHint")}</CardDescription>
      <form aria-label={t("manage.newPlan")} onSubmit={submit} className="mt-4 flex flex-col gap-4">
        <Field label={t("manage.name")} className="max-w-80">
          {(id) => (
            <Input id={id} required maxLength={100} value={name} onChange={(event) => setName(event.target.value)} />
          )}
        </Field>
        <PlanTermsFields terms={terms} onChange={setTerms} />
        <ProblemAlert problem={open.error} />
        <Button type="submit" className="self-start" disabled={open.isPending}>
          {t("manage.openPlan")}
        </Button>
      </form>
    </Card>
  );
}
