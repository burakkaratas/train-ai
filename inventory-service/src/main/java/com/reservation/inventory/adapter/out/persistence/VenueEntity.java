package com.reservation.inventory.adapter.out.persistence;

import com.reservation.inventory.domain.ProviderId;
import com.reservation.inventory.domain.SeatRow;
import com.reservation.inventory.domain.Section;
import com.reservation.inventory.domain.SectionCode;
import com.reservation.inventory.domain.Venue;
import com.reservation.inventory.domain.VenueId;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.hibernate.annotations.Immutable;
import org.springframework.data.domain.Persistable;

/**
 * {@code venue} tablosunun bir satırı ve sıraları ({@code venue_row}). Salon değişmez ({@code @Immutable}): Hibernate
 * bu entity için hiç {@code UPDATE} yazmaz.
 *
 * <p>Tabloda bölüm ayrı satır değil: her sıra kendi bölümünün kodunu taşır, sıralar salondaki sırasıyla
 * ({@code position}). Domain'in bölüm listesi okurken ardışık sıralardan kurulur.
 */
@Entity
@Table(name = "venue")
@Immutable
class VenueEntity implements Persistable<UUID> {

    @Id
    private UUID id;

    private UUID ownerId;
    private String name;

    @ElementCollection
    @CollectionTable(name = "venue_row", joinColumns = @JoinColumn(name = "venue_id"))
    @OrderColumn(name = "position")
    private List<VenueRowEmbeddable> rows = new ArrayList<>();

    @Transient
    private boolean isNew;

    @SuppressWarnings("NullAway.Init")
    protected VenueEntity() {}

    private VenueEntity(Venue venue) {
        this.id = venue.id().value();
        this.ownerId = venue.ownerId().value();
        this.name = venue.name();
        for (Section section : venue.sections()) {
            for (SeatRow row : section.rows()) {
                rows.add(new VenueRowEmbeddable(section.code().value(), row.label(), (short) row.seats()));
            }
        }
        this.isNew = true;
    }

    static VenueEntity from(Venue venue) {
        return new VenueEntity(venue);
    }

    Venue toDomain() {
        Map<String, List<SeatRow>> bySection = new LinkedHashMap<>();
        for (VenueRowEmbeddable row : rows) {
            bySection
                    .computeIfAbsent(row.section(), section -> new ArrayList<>())
                    .add(new SeatRow(row.label(), row.seats()));
        }
        List<Section> sections = bySection.entrySet().stream()
                .map(entry -> new Section(new SectionCode(entry.getKey()), entry.getValue()))
                .toList();
        return new Venue(new VenueId(id), new ProviderId(ownerId), name, sections);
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
