/**
 * Sözleşme testlerinin ortak yardımcıları (ADR-0048): üreticide taban sınıf, tüketicide HTTP istemcisinin dilimi.
 * {@code contractTestFixtures} feature'ı ile ayrı bir jar olur; servisler build-logic'in {@code reservation.contract-test}
 * eklentisiyle alır. testFixtures'ın Testcontainers'ı ve ContextCustomizerFactory'leri buraya girmez: sözleşme testi
 * Docker'sız çalışır.
 */
@NullMarked
package com.reservation.platform.contract;

import org.jspecify.annotations.NullMarked;
