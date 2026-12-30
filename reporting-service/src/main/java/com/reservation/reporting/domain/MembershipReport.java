package com.reservation.reporting.domain;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Üye sayıları (ADR-0107): plan başına şimdiki üyeler ve dönemde katılan, ayrılan. Planın adı yok: okuma modeli planları
 * tutmaz, ekran adı membership-service'ten okur.
 *
 * @param plans üyesi olmuş planlar, üyesi çok olandan aza
 * @param asOf verinin üyelikler için hangi ana kadar olduğu
 */
public record MembershipReport(
        List<PlanMembers> plans, @Nullable Instant asOf) {

    public MembershipReport {
        plans = List.copyOf(plans);
    }

    /** Bütün planların toplamı. */
    public Members total() {
        return plans.stream().map(PlanMembers::members).reduce(Members.NONE, Members::plus);
    }

    /** Bir planın üyeleri. */
    public record PlanMembers(UUID planId, Members members) {

        public PlanMembers {
            Objects.requireNonNull(planId, "planId");
            Objects.requireNonNull(members, "members");
        }
    }

    /**
     * Bir planın dönem sayıları.
     *
     * @param current şimdi üye olanlar (ücreti geciken dahil)
     * @param pastDue bunlardan ücreti gecikenler
     * @param leaving bunlardan iptal isteyenler: dönem sonunda ayrılır
     * @param atStart dönemin başında üye olanlar
     * @param joined dönemde katılanlar
     * @param left dönemde ayrılanlar (iptal, ödenmeyen ya da planı kapanan)
     * @param lost ayrılanlardan dönemin başında üye olanlar: ayrılma oranının payı
     */
    public record Members(long current, long pastDue, long leaving, long atStart, long joined, long left, long lost) {

        static final Members NONE = new Members(0, 0, 0, 0, 0, 0, 0);

        Members plus(Members other) {
            return new Members(
                    current + other.current,
                    pastDue + other.pastDue,
                    leaving + other.leaving,
                    atStart + other.atStart,
                    joined + other.joined,
                    left + other.left,
                    lost + other.lost);
        }

        /**
         * Ayrılma oranı: dönemin başındaki üyelerin dönemde ayrılan payı. Dönem içinde katılıp ayrılan sayılmaz, oran 1'i
         * geçemez. Başta üye yoksa oran da yok.
         */
        public @Nullable Double churn() {
            return atStart == 0 ? null : (double) lost / atStart;
        }
    }
}
