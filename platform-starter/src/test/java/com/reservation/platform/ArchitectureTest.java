package com.reservation.platform;

import com.reservation.architecture.ReservationArchitectureRules;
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
    static final ArchRule ONLY_RESERVATION_EXCEPTIONS_ARE_THROWN =
            ReservationArchitectureRules.ONLY_RESERVATION_EXCEPTIONS_ARE_THROWN;

    @ArchTest
    static final ArchRule ENDPOINTS_DECLARE_AUTHORIZATION =
            ReservationArchitectureRules.ENDPOINTS_DECLARE_AUTHORIZATION;

    @ArchTest
    static final ArchRule ENDPOINTS_ARE_DOCUMENTED = ReservationArchitectureRules.ENDPOINTS_ARE_DOCUMENTED;

    @ArchTest
    static final ArchRule MUTATING_ENDPOINTS_ARE_AUDITED = ReservationArchitectureRules.MUTATING_ENDPOINTS_ARE_AUDITED;

    @ArchTest
    static final ArchRule CODE_IS_NULL_MARKED = ReservationArchitectureRules.CODE_IS_NULL_MARKED;

    @ArchTest
    static final ArchRule NO_FIELD_INJECTION = ReservationArchitectureRules.NO_FIELD_INJECTION;

    @ArchTest
    static final ArchRule NO_JAVA_UTIL_LOGGING = ReservationArchitectureRules.NO_JAVA_UTIL_LOGGING;

    @ArchTest
    static final ArchRule NO_STANDARD_STREAMS = ReservationArchitectureRules.NO_STANDARD_STREAMS;

    @ArchTest
    static final ArchRule LOGGING_GOES_THROUGH_SLF4J = ReservationArchitectureRules.LOGGING_GOES_THROUGH_SLF4J;

    @ArchTest
    static final ArchRule NO_MICROMETER = ReservationArchitectureRules.NO_MICROMETER;

    @ArchTest
    static final ArchRule CASE_CONVERSION_NAMES_A_LOCALE = ReservationArchitectureRules.CASE_CONVERSION_NAMES_A_LOCALE;

    @ArchTest
    static final ArchRule ONE_EXCEPTION_HANDLER_FOR_EXPLICIT_TYPES =
            ReservationArchitectureRules.ONE_EXCEPTION_HANDLER_FOR_EXPLICIT_TYPES;

    @ArchTest
    static final ArchRule SPRING_CLIENT_ERRORS_ARE_TRANSLATED_AT_THE_SOURCE =
            ReservationArchitectureRules.SPRING_CLIENT_ERRORS_ARE_TRANSLATED_AT_THE_SOURCE;

    @ArchTest
    static final ArchRule CONCURRENCY_ERRORS_ARE_TRANSLATED_AT_THE_TRANSACTION =
            ReservationArchitectureRules.CONCURRENCY_ERRORS_ARE_TRANSLATED_AT_THE_TRANSACTION;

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
