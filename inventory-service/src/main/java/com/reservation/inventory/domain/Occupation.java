package com.reservation.inventory.domain;

import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * Kaynağın programındaki bir satır (ADR-0036, ADR-0037): bir yayınlanmış etkinlik ya da süresi geçmemiş bir doğrudan
 * tutma.
 *
 * @param eventId etkinliğin kimliği; tutmada yok
 * @param eventName etkinliğin adı; tutmada yok (tutanın kim olduğu programda görünmez)
 * @param booked etkinliğin ya da kiralamanın kendi aralığı
 * @param occupied kaynağın dolu olduğu aralık: {@code booked} ve ardından hazırlık süresi
 */
public record Occupation(
        Kind kind, @Nullable EventId eventId, @Nullable String eventName, TimeRange booked, TimeRange occupied) {

    /** Satırın türü. */
    public enum Kind {
        /** Yayınlanmış etkinlik (seans, konser). */
        EVENT,
        /** Doğrudan tutma: kaynağın kendisi birkaç dakikalığına tutuldu (ADR-0037). */
        HOLD,
        /** Satılmış doğrudan tutma: süresi yok, kaynak o aralıkta kalıcı olarak dolu (ADR-0042). */
        SOLD
    }

    public Occupation {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(booked, "booked");
        Objects.requireNonNull(occupied, "occupied");
    }

    public static Occupation event(EventId eventId, String eventName, TimeRange event, TimeRange occupied) {
        return new Occupation(Kind.EVENT, eventId, eventName, event, occupied);
    }

    public static Occupation hold(TimeRange booked, TimeRange occupied) {
        return new Occupation(Kind.HOLD, null, null, booked, occupied);
    }

    public static Occupation sold(TimeRange booked, TimeRange occupied) {
        return new Occupation(Kind.SOLD, null, null, booked, occupied);
    }
}
