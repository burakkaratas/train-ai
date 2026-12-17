/**
 * Giden adapter (ADR-0010, ADR-0032): {@code SlotHoldStore} çıkış portunun Redis gerçekleştirimi, Spring Data Redis ve
 * Lettuce ile.
 *
 * <p>Redis bu paketin dışına çıkmaz: ArchUnit {@code org.springframework.data.redis} ve {@code io.lettuce} kullanımını
 * başka pakette yasaklar (ADR-0029). Anahtar adları, süreler, Lua betikleri ve Redis'in hataları burada kalır; use case
 * yalnızca "slotları tut" der ve sonucu alır.
 */
@NullMarked
package com.reservation.inventory.adapter.out.redis;

import org.jspecify.annotations.NullMarked;
