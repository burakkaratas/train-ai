package com.ticketing.event.domain;

/**
 * Bir etkinlik koltuğunun kalıcı durumu. Geçici tutma (hold) burada değil, Redis'tedir (step-04.4): birkaç dakikalık bir
 * tutma için veritabanına yazılmaz. Satış step-05'te.
 */
public enum SeatStatus {
    AVAILABLE,
    SOLD
}
