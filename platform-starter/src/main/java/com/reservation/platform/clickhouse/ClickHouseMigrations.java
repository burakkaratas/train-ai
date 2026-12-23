package com.reservation.platform.clickhouse;

import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.error.SystemException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.ResourcePatternResolver;

/** Göç dosyalarını okur (ADR-0080): klasördeki {@code V*.sql}, sürüm sırasıyla; aynı sürüm iki kez olamaz. */
final class ClickHouseMigrations {

    private ClickHouseMigrations() {}

    /**
     * @param location klasör, ör. {@code classpath*:db/clickhouse/migration}
     * @throws SystemException {@code PLT-SYS-0006}: dosya kurala uymuyor ya da sürüm tekrar ediyor
     */
    static List<ClickHouseMigration> load(ResourcePatternResolver resolver, String location) {
        Resource[] resources;
        try {
            resources = resolver.getResources(location + "/V*.sql");
        } catch (IOException e) {
            throw new SystemException(PlatformErrorCodes.CLICKHOUSE_MIGRATION_FAILED, e, location);
        }
        List<ClickHouseMigration> migrations = Arrays.stream(resources)
                .map(ClickHouseMigrations::read)
                .sorted(Comparator.comparingInt(ClickHouseMigration::version).thenComparing(ClickHouseMigration::file))
                .toList();
        Map<Integer, String> files = new HashMap<>();
        for (ClickHouseMigration migration : migrations) {
            String other = files.putIfAbsent(migration.version(), migration.file());
            if (other != null) {
                throw ClickHouseMigration.invalid(migration.file(), "same version as " + other);
            }
        }
        return migrations;
    }

    private static ClickHouseMigration read(Resource resource) {
        String file = String.valueOf(resource.getFilename());
        try {
            return ClickHouseMigration.parse(file, resource.getContentAsString(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new SystemException(PlatformErrorCodes.CLICKHOUSE_MIGRATION_FAILED, e, file);
        }
    }
}
