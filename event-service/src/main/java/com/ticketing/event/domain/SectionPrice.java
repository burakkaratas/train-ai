package com.ticketing.event.domain;

/** Bir bölümün bu etkinlikteki fiyatı. Aynı salon farklı etkinliklerde farklı fiyatlarla satılır. */
public record SectionPrice(SectionCode section, Money price) {}
