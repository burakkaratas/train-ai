package com.reservation.inventory.domain;

/**
 * Bir etkinliğin bir koltuğu: kaynaktaki yeri (bölüm, sıra, numara) ve durumu. Etkinlik yayınlanınca kaynağın düzeninden
 * oluşur (ADR-0031); etkinlik aggregate'inin parçası değildir: 20.000 koltuğu her komutta yüklemek gerekmesin.
 */
public record EventSeat(SeatId id, SectionCode section, String row, int number, SeatStatus status) {}
