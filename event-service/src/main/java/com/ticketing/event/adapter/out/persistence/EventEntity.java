package com.ticketing.event.adapter.out.persistence;

import com.ticketing.event.domain.Event;
import com.ticketing.event.domain.EventId;
import com.ticketing.event.domain.EventStatus;
import com.ticketing.event.domain.OrganizerId;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;
import org.springframework.data.domain.Persistable;

/**
 * {@code event} tablosunun bir satırı (tablo: {@code V1__create_event.sql}). Sütun adları Boot'un adlandırma
 * kuralından gelir: {@code organizerId} -> {@code organizer_id}. Uygulama açılırken Hibernate bu eşlemeyi tabloyla
 * karşılaştırır ({@code ddl-auto=validate}); uyuşmazsa uygulama açılmaz.
 *
 * <p><b>Neden domain'in {@code Event} record'u değil?</b> JPA entity'si {@code final} olamaz, argümansız bir kurucusu
 * olmalıdır ve Hibernate alanlarını sonradan doldurur; record bunların hiçbirine uymaz. Domain değişmez kalır, çeviri
 * ({@link #from}, {@link #toDomain}) bu pakette olur.
 *
 * <p><b>{@link Persistable}:</b> Kimliği uygulama atar (UUID v7). Spring Data, kimliği dolu bir entity'yi "var olan"
 * sayar ve {@code save} ile önce {@code SELECT} yapar ({@code merge}). {@link #isNew()} yeni satırı söyler: doğrudan
 * {@code INSERT} ({@code persist}).
 */
@Entity
@Table(name = "event")
class EventEntity implements Persistable<UUID> {

    @Id
    private UUID id;

    /** Sahiplik değişmez (ADR-0014): Hibernate {@code UPDATE}'e bu sütunu hiç yazmaz. */
    @Column(updatable = false)
    private UUID organizerId;

    private String name;
    private String venue;
    private Instant startsAt;
    private int capacity;

    /** Sütunda adıyla ({@code 'DRAFT'}); varsayılan {@code ORDINAL} sıra numarası yazar, enum'a ekleme veriyi bozar. */
    @Enumerated(EnumType.STRING)
    private EventStatus status;

    /**
     * Satırın sürümü (ADR-0028). Hibernate onu kendisi yönetir: her {@code UPDATE}'te bir artırır ve eski değeri
     * {@code WHERE}'e yazar ({@code where id = ? and version = ?}). Satır bu arada değiştiyse güncelleme 0 satıra
     * dokunur ve {@code OptimisticLockException} olur. Kodda elle yazılmaz.
     */
    @Version
    private long version;

    /** Tabloda yok. Yeni nesnede {@code true}; Hibernate satırı yazınca veya okuyunca {@code false}. */
    @Transient
    private boolean isNew;

    /** Hibernate için: satırı okurken önce boş nesneyi kurar, alanları sonra doldurur. */
    @SuppressWarnings("NullAway.Init")
    protected EventEntity() {}

    private EventEntity(Event event) {
        this.id = event.id().value();
        this.organizerId = event.organizerId().value();
        this.name = event.name();
        this.venue = event.venue();
        this.startsAt = event.startsAt();
        this.capacity = event.capacity();
        this.status = event.status();
        this.isNew = true;
    }

    /** Yeni bir satır. */
    static EventEntity from(Event event) {
        return new EventEntity(event);
    }

    /**
     * Domain'in yeni hâlini alanlara yazar. {@code save} çağrılmaz: entity işlemde "yönetilen" (managed) durumdadır,
     * Hibernate işlem biterken değişen alanları bulur ve {@code UPDATE} yazar ("dirty checking").
     */
    void apply(Event event) {
        this.name = event.name();
        this.venue = event.venue();
        this.startsAt = event.startsAt();
        this.capacity = event.capacity();
        this.status = event.status();
    }

    /** Satırdan domain nesnesi. Record'un kurucusu kuralları yeniden denetler; tablo kısıtları da aynı kuralları tutar. */
    Event toDomain() {
        return new Event(
                new EventId(id), new OrganizerId(organizerId), name, venue, startsAt, capacity, status, version);
    }

    @Override
    public UUID getId() {
        return id;
    }

    @Override
    public boolean isNew() {
        return isNew;
    }

    @PostLoad
    @PostPersist
    void markNotNew() {
        this.isNew = false;
    }
}
