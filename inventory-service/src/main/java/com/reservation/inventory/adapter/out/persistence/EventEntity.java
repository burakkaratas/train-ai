package com.reservation.inventory.adapter.out.persistence;

import com.reservation.inventory.domain.Event;
import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.EventStatus;
import com.reservation.inventory.domain.ProviderId;
import com.reservation.inventory.domain.ResourceId;
import com.reservation.inventory.domain.SectionCode;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.MapKeyColumn;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.hibernate.annotations.BatchSize;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Persistable;

/**
 * {@code event} tablosunun bir satırı (tablo: {@code V1__create_event.sql}). Sütun adları Boot'un adlandırma
 * kuralından gelir: {@code providerId} -> {@code provider_id}. Uygulama açılırken Hibernate bu eşlemeyi tabloyla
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
    private UUID providerId;

    private String name;

    /** Etkinliğin kaynağı değişmez. */
    @Column(updatable = false)
    private UUID resourceId;

    private Instant startsAt;

    /** Bitiş (ADR-0036). Tabloda {@code check (ends_at > starts_at)}. */
    private Instant endsAt;

    @Column(updatable = false)
    private @Nullable Instant saleOpensAt;

    /**
     * Bölüm fiyatları, {@code event_price} tablosunda (ADR-0031). Tembel: etkinlik okunurken değil, ilk erişimde.
     *
     * <p><b>N+1:</b> liste 101 etkinlik okur; her birinin fiyatları ayrı bir sorgu olsaydı 1 + 101 sorgu. {@code
     * @BatchSize}: ilk erişimde sayfadaki 128 etkinliğe kadar hepsinin fiyatları tek sorguda ({@code where event_id in
     * (...)}). {@code join fetch} sayfalamayla birlikte kullanılamaz: Hibernate sınırı bellekte uygular.
     */
    @ElementCollection
    @CollectionTable(name = "event_price", joinColumns = @JoinColumn(name = "event_id"))
    @MapKeyColumn(name = "section")
    @BatchSize(size = 128)
    private Map<String, PriceEmbeddable> prices = new HashMap<>();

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
        this.providerId = event.providerId().value();
        this.name = event.name();
        this.resourceId = event.resourceId().value();
        this.startsAt = event.startsAt();
        this.endsAt = event.endsAt();
        event.prices().forEach((section, price) -> prices.put(section.value(), PriceEmbeddable.from(price)));
        this.status = event.status();
        this.saleOpensAt = event.saleOpensAt();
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
        this.startsAt = event.startsAt();
        this.endsAt = event.endsAt();
        this.status = event.status();
    }

    /** Satırdan domain nesnesi. Record'un kurucusu kuralları yeniden denetler; tablo kısıtları da aynı kuralları tutar. */
    Event toDomain() {
        return new Event(
                new EventId(id),
                new ProviderId(providerId),
                name,
                new ResourceId(resourceId),
                startsAt,
                endsAt,
                prices.entrySet().stream()
                        .collect(Collectors.toMap(
                                entry -> new SectionCode(entry.getKey()),
                                entry -> entry.getValue().toDomain())),
                status,
                version,
                saleOpensAt);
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
