package com.reservation.backoffice;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.reservation.architecture.ReservationArchitectureRules;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.junit.ArchTests;
import com.tngtech.archunit.lang.ArchRule;

/**
 * Ortak mimari kurallar (ADR-0010) bu servisin üretim koduna uygulanır; ek olarak backoffice'in iki kuralı (ADR-0089).
 */
@AnalyzeClasses(packagesOf = BackofficeServiceApplication.class, importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

    @ArchTest
    static final ArchTests RESERVATION = ArchTests.in(ReservationArchitectureRules.class);

    /**
     * Backoffice veriye yalnızca gateway üzerinden ulaşır (ADR-0089): okuma modeline (ClickHouse) de, bir servisin
     * veritabanına, Redis'ine ya da Kafka'sına da doğrudan bağlanmaz. Doğrudan bağlantı satır politikasını (ADR-0084),
     * servisin rol ve sahiplik denetimini ve denetim kaydını (ADR-0088) atlardı. Kural servis ortak kurallarında değil:
     * reporting-service ClickHouse'u, öbür servisler kendi veritabanını adapter'ında kullanır.
     */
    @ArchTest
    static final ArchRule READS_ONLY_THROUGH_THE_GATEWAY = noClasses()
            .should()
            .dependOnClassesThat()
            .resideInAnyPackage(
                    "com.clickhouse..",
                    "com.reservation.platform.clickhouse..",
                    "com.reservation.platform.persistence..",
                    "java.sql..",
                    "javax.sql..",
                    "org.springframework.jdbc..",
                    "org.springframework.data.redis..",
                    "org.apache.kafka..",
                    "org.springframework.kafka..")
            .because(
                    "backoffice'in verisi sahip servislerin ve raporların API'sinden, kullanıcının token'ıyla (ADR-0089)");

    /** Vaadin yalnızca arayüz adapter'ında: uygulama katmanı ve gateway adapter'ı arayüz çerçevesini bilmez. */
    @ArchTest
    static final ArchRule VAADIN_STAYS_IN_THE_UI_ADAPTER = noClasses()
            .that()
            .resideOutsideOfPackage("..adapter.in.ui..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("com.vaadin..")
            .because("arayüz bir giriş adapter'ıdır; çerçeve değişirse yalnızca o paket değişir (ADR-0010, ADR-0089)");
}
