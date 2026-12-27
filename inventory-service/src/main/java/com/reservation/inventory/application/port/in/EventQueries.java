package com.reservation.inventory.application.port.in;

import com.reservation.inventory.domain.Event;
import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.EventSlot;
import com.reservation.inventory.domain.Money;
import com.reservation.inventory.domain.Requester;
import com.reservation.inventory.domain.SectionCode;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** Giriş portu: etkinliği değiştirmeyen use case'ler (sorgular). */
public interface EventQueries {

    /**
     * Kullanıcının görebildiği etkinlik. Yoksa ya da başkasının taslağıysa {@code BusinessException(NOT_FOUND,
     * "INV-BUS-0001")}: ikisi ayırt edilmez, taslağın varlığı sızmaz (ADR-0014).
     */
    Event get(EventId id, Requester requester);

    /**
     * Cursor (keyset) sayfalama: {@code after} kimliğinden sonraki en fazla {@code limit} etkinlik, kimlik sırasıyla.
     * UUID v7 zamanla arttığı için kimlik sırası, oluşturulma sırasıdır.
     *
     * Sadece kullanıcının görebildiği etkinlikler sayılır: başkasının taslağı sayfada yer kaplamaz.
     *
     * @param after önceki sayfanın {@link EventPage#next()} değeri; ilk sayfa için {@code null}
     */
    EventPage list(@Nullable EventId after, int limit, Requester requester);

    /**
     * Kullanıcının kendi etkinlikleri, taslaklar ve iptal edilenler dahil, yeniden eskiye (ADR-0098, sağlayıcı paneli).
     * Sahip istekten değil {@code requester}'dan gelir; yönetici de burada yalnızca kendi etkinliklerini görür.
     *
     * @param before önceki sayfanın {@link EventPage#next()} değeri; ilk sayfa için {@code null}
     */
    EventPage listOwned(@Nullable EventId before, int limit, Requester requester);

    /**
     * Görebildiği etkinliğin bir bölümündeki slotlar (ADR-0031). Etkinlik görünmüyorsa 404 ({@code INV-BUS-0001});
     * taslaksa slotları henüz yok, 409 ({@code INV-BUS-0008}). Kaynakta olmayan bölüm 400 ({@code INV-VAL-0013}).
     */
    SectionSlots slots(EventId id, SectionCode section, Requester requester);

    /** Bir bölümün bu etkinlikteki fiyatı ve slotları, sıra ve numara sırasıyla. */
    record SectionSlots(SectionCode section, Money price, List<EventSlot> slots) {}

    /**
     * Bir sayfa etkinlik.
     *
     * @param next sonraki sayfa için cursor; son sayfada {@code null}
     */
    record EventPage(List<Event> items, @Nullable EventId next) {}
}
