package com.ticketing.notification;

import com.ticketing.architecture.TicketingArchitectureRules;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.junit.ArchTests;

/**
 * Ortak mimari kurallar (ADR-0010) bu servisin üretim koduna uygulanır. Kurallar architecture-rules kütüphanesinde;
 * burada sadece hangi paketin taranacağı yazar.
 */
@AnalyzeClasses(packagesOf = NotificationServiceApplication.class, importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

    @ArchTest
    static final ArchTests TICKETING = ArchTests.in(TicketingArchitectureRules.class);
}
