package com.reservation.inventory.adapter.out.persistence;

import com.reservation.inventory.domain.ProviderId;
import com.reservation.inventory.domain.RentalTerms;
import com.reservation.inventory.domain.Resource;
import com.reservation.inventory.domain.ResourceId;
import com.reservation.inventory.domain.Section;
import com.reservation.inventory.domain.SectionCode;
import com.reservation.inventory.domain.SlotRow;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.annotations.Immutable;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Persistable;

/**
 * {@code resource} tablosunun bir satırı ve sıraları ({@code resource_row}). Kaynak değişmez ({@code @Immutable}): Hibernate
 * bu entity için hiç {@code UPDATE} yazmaz; tek değişen sütun ({@code closed_at}) düz SQL ile yazılır.
 *
 * <p>Tabloda bölüm ayrı satır değil: her sıra kendi bölümünün kodunu taşır, sıralar kaynaktaki sırasıyla
 * ({@code position}). Ayakta bölüm (ADR-0040) tek satırdır, yalnızca kapasitesi
 * vardır. Domain'in bölüm listesi okurken ardışık satırlardan kurulur.
 */
@Entity
@Table(name = "resource")
@Immutable
class ResourceEntity implements Persistable<UUID> {

    @Id
    private UUID id;

    private UUID ownerId;
    private String name;

    /** Hazırlık süresi, dakika (ADR-0036). Tabloda {@code check}: 0 ile 1440 arası. */
    private int turnoverMinutes;

    /** Kiralama koşulları (ADR-0037); kaynak doğrudan kiralanmıyorsa {@code null}. */
    @Embedded
    private @Nullable RentalEmbeddable rental;

    /** Kapatıldığı an (ADR-0094, V13); açık kaynakta {@code null}. Yazılması {@link JpaResourceRepository#close}. */
    private @Nullable Instant closedAt;

    @ElementCollection
    @CollectionTable(name = "resource_row", joinColumns = @JoinColumn(name = "resource_id"))
    @OrderColumn(name = "position")
    private List<ResourceRowEmbeddable> rows = new ArrayList<>();

    @Transient
    private boolean isNew;

    @SuppressWarnings("NullAway.Init")
    protected ResourceEntity() {}

    private ResourceEntity(Resource resource) {
        this.id = resource.id().value();
        this.ownerId = resource.ownerId().value();
        this.name = resource.name();
        this.turnoverMinutes = (int) resource.turnover().toMinutes();
        RentalTerms terms = resource.rental();
        this.rental = terms == null ? null : RentalEmbeddable.from(terms);
        for (Section section : resource.sections()) {
            if (section.isStanding()) {
                rows.add(ResourceRowEmbeddable.standing(section.code().value(), section.standingCapacity()));
            }
            for (SlotRow row : section.rows()) {
                rows.add(ResourceRowEmbeddable.numbered(section.code().value(), row.label(), row.slots()));
            }
        }
        this.isNew = true;
    }

    static ResourceEntity from(Resource resource) {
        return new ResourceEntity(resource);
    }

    Resource toDomain() {
        Map<String, List<SlotRow>> bySection = new LinkedHashMap<>();
        Map<String, Integer> standing = new LinkedHashMap<>();
        for (ResourceRowEmbeddable row : rows) {
            List<SlotRow> sectionRows = bySection.computeIfAbsent(row.section(), section -> new ArrayList<>());
            Integer capacity = row.capacity();
            if (capacity != null) {
                standing.put(row.section(), capacity);
            } else {
                sectionRows.add(new SlotRow(
                        Objects.requireNonNull(row.label(), "label"), Objects.requireNonNull(row.slots(), "slots")));
            }
        }
        List<Section> sections = bySection.entrySet().stream()
                .map(entry -> new Section(
                        new SectionCode(entry.getKey()), entry.getValue(), standing.getOrDefault(entry.getKey(), 0)))
                .toList();
        return new Resource(
                new ResourceId(id),
                new ProviderId(ownerId),
                name,
                sections,
                Duration.ofMinutes(turnoverMinutes),
                rental == null ? null : rental.toDomain(),
                closedAt);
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
