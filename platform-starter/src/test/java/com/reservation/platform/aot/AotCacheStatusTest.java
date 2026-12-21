package com.reservation.platform.aot;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** Test JVM'i AOT cache'siz açılır: bayraklar okunur, cache yok, JDK'nın kendi CDS arşivi görünür. */
class AotCacheStatusTest {

    @Test
    void theTestJvmRunsWithoutAnAotCache() {
        var status = AotCacheStatus.read();

        assertThat(status.cache()).isNull();
        assertThat(status.usesAotCache()).isFalse();
        // HotSpot: bayraklar bilinir. Başka bir JVM'de null kalır, hata olmaz.
        assertThat(status.mode()).isNotNull();
        assertThat(status.sharing()).isNotNull();
    }

    @Test
    void aCacheCountsOnlyWhenItIsMapped() {
        assertThat(new AotCacheStatus.Status("/app/aot-cache/application.aot", "auto", true).usesAotCache())
                .isTrue();
        assertThat(new AotCacheStatus.Status("/app/aot-cache/application.aot", "auto", false).usesAotCache())
                .isFalse();
        assertThat(new AotCacheStatus.Status(null, "auto", true).usesAotCache()).isFalse();
    }
}
