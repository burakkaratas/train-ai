package com.ticketing.platform;

import com.ticketing.architecture.TicketingArchitectureRules;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.core.importer.Location;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

/**
 * Ortak mimari kurallarından bu kütüphaneye uyanlar. Hexagonal katman kuralları servisler içindir; hata handler'ı da
 * zaten burada yaşar ({@code ERRORS_ARE_HANDLED_BY_THE_PLATFORM} servisler için). Uç nokta kuralları burada da
 * geçerli: platformun da bir uç noktası var (hata mesajı yönetimi, ADR-0026).
 */
@AnalyzeClasses(
        packagesOf = ArchitectureTest.class,
        importOptions = {ImportOption.DoNotIncludeTests.class, ArchitectureTest.DoNotIncludeTestFixtures.class})
class ArchitectureTest {

    @ArchTest
    static final ArchRule ONLY_TICKETING_EXCEPTIONS_ARE_THROWN =
            TicketingArchitectureRules.ONLY_TICKETING_EXCEPTIONS_ARE_THROWN;

    @ArchTest
    static final ArchRule ENDPOINTS_DECLARE_AUTHORIZATION = TicketingArchitectureRules.ENDPOINTS_DECLARE_AUTHORIZATION;

    @ArchTest
    static final ArchRule ENDPOINTS_ARE_DOCUMENTED = TicketingArchitectureRules.ENDPOINTS_ARE_DOCUMENTED;

    @ArchTest
    static final ArchRule CODE_IS_NULL_MARKED = TicketingArchitectureRules.CODE_IS_NULL_MARKED;

    @ArchTest
    static final ArchRule NO_FIELD_INJECTION = TicketingArchitectureRules.NO_FIELD_INJECTION;

    @ArchTest
    static final ArchRule NO_JAVA_UTIL_LOGGING = TicketingArchitectureRules.NO_JAVA_UTIL_LOGGING;

    @ArchTest
    static final ArchRule CASE_CONVERSION_NAMES_A_LOCALE = TicketingArchitectureRules.CASE_CONVERSION_NAMES_A_LOCALE;

    /**
     * Test yardımcıları (testFixtures) üretim kodu değildir; DoNotIncludeTests onları tanımaz. Bu projenin kendi test
     * classpath'inde klasör olarak değil jar olarak gelirler: {@code build/libs/platform-starter-test-fixtures.jar}.
     */
    static final class DoNotIncludeTestFixtures implements ImportOption {
        @Override
        public boolean includes(Location location) {
            return !location.contains("/testFixtures/") && !location.contains("-test-fixtures");
        }
    }
}
