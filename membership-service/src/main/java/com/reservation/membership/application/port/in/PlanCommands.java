package com.reservation.membership.application.port.in;

import com.reservation.membership.domain.Plan;
import com.reservation.membership.domain.PlanId;
import com.reservation.membership.domain.PlanTerms;
import com.reservation.membership.domain.Requester;
import com.reservation.platform.audit.Audited;
import com.reservation.platform.concurrency.ExpectedVersion;

/**
 * Giriş portu: plan kataloğunu değiştirmek (ADR-0103). Var olan plana dokunan iki komut da plan yoksa ya da başkasınınsa
 * 404 ({@code MBR-BUS-0001}), istemcinin gördüğü hâl eskiyse 412, plan kapalıysa 409 ({@code MBR-BUS-0002}) verir.
 */
public interface PlanCommands {

    /** Planı 1. sürümüyle açar; sahibi isteği yapan kullanıcı olur. */
    @Audited(action = "plan.open", target = "plan")
    Plan open(String name, PlanTerms terms, Requester requester);

    /** Yeni sürüm yayınlar; koşullar yürürlüktekiyle aynıysa 409 ({@code MBR-BUS-0003}). */
    @Audited(action = "plan.publish", target = "plan")
    Plan publish(PlanId id, PlanTerms terms, ExpectedVersion expected, Requester requester);

    /** Planı kapatır: yeni üye almaz, yeniden açılmaz. */
    @Audited(action = "plan.close", target = "plan")
    Plan close(PlanId id, ExpectedVersion expected, Requester requester);
}
