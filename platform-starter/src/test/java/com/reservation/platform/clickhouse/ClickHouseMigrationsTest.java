package com.reservation.platform.clickhouse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.error.SystemException;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

class ClickHouseMigrationsTest {

    private final PathMatchingResourcePatternResolver resolver = new PathMatchingResourcePatternResolver();

    @Test
    void migrationsAreOrderedByVersionNotByName() {
        assertThat(ClickHouseMigrations.load(resolver, "classpath*:clickhouse-migrations/ordered"))
                .extracting(ClickHouseMigration::version)
                .containsExactly(1, 2, 10);
    }

    @Test
    void twoFilesWithTheSameVersionAreRefused() {
        assertThatThrownBy(() -> ClickHouseMigrations.load(resolver, "classpath*:clickhouse-migrations/duplicate"))
                .isInstanceOfSatisfying(SystemException.class, exception -> {
                    assertThat(exception.code()).isEqualTo(PlatformErrorCodes.CLICKHOUSE_MIGRATION_INVALID);
                    assertThat(exception.args()).containsExactly("V1__b.sql", "same version as V1__a.sql");
                });
    }

    @Test
    void anEmptyLocationHasNoMigrations() {
        assertThat(ClickHouseMigrations.load(resolver, "classpath*:clickhouse-migrations/none"))
                .isEmpty();
    }
}
