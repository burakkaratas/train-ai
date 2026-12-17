package com.reservation.inventory.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/**
 * Unit testi (test piramidinin tabanı, ADR-0006).
 *
 * <p>Spring yok, sunucu yok: sınıf {@code new} ile oluşturulur, metot doğrudan çağrılır.
 * Milisaniyeler içinde çalışır. İş mantığının çoğu bu seviyede test edilmelidir.
 *
 * <p>Yapı: her test Given (hazırlık), When (eylem), Then (doğrulama) bölümlerinden oluşur.
 */
class ThreadInfoControllerTest {

    private final ThreadInfoController controller = new ThreadInfoController();

    @Test
    void reportsPlatformThreadWhenCalledFromPlatformThread() {
        // Given: JUnit testleri platform thread'inde çalışır

        // When
        var info = controller.threadInfo();

        // Then
        assertThat(info.virtual()).isFalse();
        assertThat(info.javaVersion()).startsWith("25");
    }

    @Test
    void reportsVirtualThreadWhenCalledFromVirtualThread() throws InterruptedException {
        // Given: Java 21 API'si ile bir sanal thread başlatıyoruz, Spring veya Tomcat'e gerek yok
        var result = new AtomicReference<ThreadInfoController.ThreadInfo>();

        // When
        Thread.ofVirtual()
                .name("test-sanal")
                .start(() -> result.set(controller.threadInfo()))
                .join();

        // Then
        assertThat(result.get().virtual()).isTrue();
        assertThat(result.get().name()).contains("test-sanal");
    }
}
