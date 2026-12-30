package com.reservation.reporting.adapter.in.web;

import com.reservation.reporting.domain.MembershipReport;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Üye sayıları: toplam ve plan başına. */
record MembershipReportResponse(
        Members total,

        @Schema(description = "Üyesi olmuş planlar, üyesi çok olandan aza")
        List<PlanMembers> plans,

        @Schema(description = "Okuma modeline yazılmış en yeni üyelik olayı; yoksa null") @Nullable
        Instant asOf) {

    static MembershipReportResponse from(MembershipReport report) {
        return new MembershipReportResponse(
                Members.from(report.total()),
                report.plans().stream()
                        .map(plan -> new PlanMembers(plan.planId(), Members.from(plan.members())))
                        .toList(),
                report.asOf());
    }


    record PlanMembers(UUID planId, Members members) {}


    record Members(
            @Schema(description = "Şimdi üye olanlar, ücreti geciken dahil")
            long current,

            @Schema(description = "Bunlardan ücreti gecikenler")
            long pastDue,

            @Schema(description = "Bunlardan iptal isteyenler: dönem sonunda ayrılır")
            long leaving,

            @Schema(description = "Aralığın başında üye olanlar")
            long atStart,

            @Schema(description = "Aralıkta katılanlar") long joined,

            @Schema(description = "Aralıkta ayrılanlar: iptal, ödenmeyen ya da planı kapanan")
            long left,

            @Schema(
                    description = "Ayrılma oranı: aralığın başındaki üyelerin aralıkta ayrılan payı (0-1); başta üye"
                            + " yoksa null",
                    example = "0.05")
            @Nullable
            Double churn) {

        static Members from(MembershipReport.Members members) {
            return new Members(
                    members.current(),
                    members.pastDue(),
                    members.leaving(),
                    members.atStart(),
                    members.joined(),
                    members.left(),
                    members.churn());
        }
    }
}
