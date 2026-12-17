/**
 * Çıkış portları (ADR-0010): uygulamanın dış dünyadan ihtiyaçları, arayüz olarak.
 *
 * <p>Örnek: {@code LoadEventPort}. Gerçekleştirimi giden bir adapter'dadır (ör. JPA, step-02). Uygulama sadece
 * arayüzü bilir; veritabanını değiştirmek uygulama kodunu değiştirmez (bağımlılığın tersine çevrilmesi).
 */
@NullMarked
package com.reservation.inventory.application.port.out;

import org.jspecify.annotations.NullMarked;
