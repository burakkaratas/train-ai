/**
 * Hata kataloğu (ADR-0016): hata kodunu kullanıcıya gösterilecek mesaja çevirir.
 *
 * <p>Bu adımda tek katman var: classpath'teki {@code errors/*.properties} dosyaları. Dil desteği (TR ve EN) ve
 * katalog zinciri step-01.18'de (ADR-0017), veritabanı ve önbellek katmanları step-02 ve step-04'te gelir.
 */
@NullMarked
package com.ticketing.platform.error.catalog;

import org.jspecify.annotations.NullMarked;
