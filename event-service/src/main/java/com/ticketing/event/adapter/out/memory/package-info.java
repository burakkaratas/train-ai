/**
 * Giden adapter (ADR-0010): {@code EventRepository} çıkış portunun bellek içi gerçekleştirimi.
 *
 * <p>GEÇİCİ: step-02'de PostgreSQL (JPA) adapter'ı gelince bu paket silinecek. Uygulama ve domain kodu değişmeyecek;
 * hexagonal mimarinin faydası tam olarak budur.
 */
@NullMarked
package com.ticketing.event.adapter.out.memory;

import org.jspecify.annotations.NullMarked;
