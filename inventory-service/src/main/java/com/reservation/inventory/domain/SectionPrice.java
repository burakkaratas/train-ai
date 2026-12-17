package com.reservation.inventory.domain;

/** Bir bölümün bu etkinlikteki fiyatı. Aynı kaynak farklı etkinliklerde farklı fiyatlarla satılır. */
public record SectionPrice(SectionCode section, Money price) {}
