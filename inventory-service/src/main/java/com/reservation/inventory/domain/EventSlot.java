package com.reservation.inventory.domain;

/**
 * Bir etkinliğin bir slotu: kaynaktaki yeri (bölüm, sıra, numara) ve durumu. Etkinlik yayınlanınca kaynağın düzeninden
 * oluşur (ADR-0031); etkinlik aggregate'inin parçası değildir: 20.000 slotu her komutta yüklemek gerekmesin.
 */
public record EventSlot(SlotId id, SectionCode section, String row, int number, SlotStatus status) {}
