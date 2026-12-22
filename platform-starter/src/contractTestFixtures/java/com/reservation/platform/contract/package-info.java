/**
 * Sözleşme testlerinin ortak yardımcıları (ADR-0048): üreticide taban sınıf, tüketicide HTTP istemcisinin dilimi;
 * mesaj sözleşmelerinde (ADR-0072, ADR-0074) üreticide yakalanan kayıtlar ({@link SentMessages}), tüketicide Avro'ya
 * çevrilen gövde ({@link ConsumerMessages}).
 * {@code contractTestFixtures} feature'ı ile ayrı bir jar olur; servisler build-logic'in {@code reservation.contract-test}
 * eklentisiyle alır. testFixtures'ın Testcontainers'ı ve ContextCustomizerFactory'leri buraya girmez: sözleşme testi
 * Docker'sız çalışır.
 */
@NullMarked
package com.reservation.platform.contract;

import org.jspecify.annotations.NullMarked;
