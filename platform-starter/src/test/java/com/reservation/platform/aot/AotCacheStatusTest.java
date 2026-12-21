package com.reservation.platform.aot;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

/** Test JVM'i AOT cache'siz açılır; Linux'ta bellek haritası okunur, Windows'ta eşleme bilinmez. */
class AotCacheStatusTest {

    @Test
    void theTestJvmRunsWithoutAnAotCache() {
        var status = AotCacheStatus.read();

        assertThat(status.cache()).isNull();
        assertThat(status.usesAotCache()).isFalse();
        if (status.mappedArchives() != null) {
            // Linux: JDK'nın varsayılan CDS arşivi (classes.jsa) eşlidir; -Xshare:off ile boş kalırdı.
            assertThat(status.mappedArchives())
                    .allSatisfy(archive -> assertThat(archive).matches(".*\\.(aot|jsa)$"));
            assertThat(status.sharing()).isNotNull();
        } else {
            assertThat(status.sharing()).isNull();
        }
    }

    @Test
    void aCacheCountsOnlyWhenItIsMapped() {
        var cache = "/workspace/aot-cache/application.aot";
        var jdk = "/layers/jre/lib/server/classes.jsa";

        assertThat(new AotCacheStatus.Status(cache, "auto", List.of(jdk, cache)).usesAotCache())
                .isTrue();
        assertThat(new AotCacheStatus.Status(cache, "auto", List.of(jdk)).usesAotCache())
                .isFalse();
        assertThat(new AotCacheStatus.Status(cache, "auto", List.of()).usesAotCache())
                .isFalse();
        assertThat(new AotCacheStatus.Status(cache, null, null).usesAotCache()).isFalse();
        assertThat(new AotCacheStatus.Status(null, null, List.of(jdk)).usesAotCache())
                .isFalse();
    }

    @Test
    void sharingTellsWhetherAnyArchiveIsMapped() {
        assertThat(new AotCacheStatus.Status(null, null, List.of("/jre/classes.jsa")).sharing())
                .isTrue();
        assertThat(new AotCacheStatus.Status(null, null, List.of()).sharing()).isFalse();
        assertThat(new AotCacheStatus.Status(null, null, null).sharing()).isNull();
    }
}
