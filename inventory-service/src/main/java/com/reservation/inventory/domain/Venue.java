package com.reservation.inventory.domain;

import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.BusinessException.Reason;
import com.reservation.platform.error.ValidationException;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Salon (aggregate root): adı ve oturma düzeni, bölüm bölüm, sıra sıra (ADR-0031). Bir kez tanımlanır, birçok etkinlikte
 * kullanılır.
 *
 * <p>Kurallar:
 *
 * <ul>
 *   <li>Ad boş olamaz; en az bir bölüm var; bölüm kodları ve bir bölümdeki sıra adları tekrar etmez.
 *   <li>Salonda en fazla {@value #MAX_SEATS} koltuk, bir sırada en fazla {@value SeatRow#MAX_SEATS}.
 *   <li><b>Değişmez.</b> Oturma düzeni oluşturulduktan sonra değişmez; değişirse yeni salon tanımlanır. Etkinliğin
 *       koltukları yayınlanırken salondan kopyalanır; salon değişseydi satılmış koltuklar boşlukta kalabilirdi.
 *   <li><b>Sahiplik (ADR-0014):</b> salonu sağlayıcı tanımlar; yalnızca sahibi ve yönetici onunla etkinlik açar.
 *       Salonu herkes görür (oturma planı).
 * </ul>
 *
 * <p>Kapasite saklanmaz, koltuk sayısından türer ({@link #seatCount()}): iki kaynak çelişemez.
 */
public record Venue(VenueId id, ProviderId ownerId, String name, List<Section> sections) {

    /** Bir salondaki en fazla koltuk: bir etkinliğin koltukları tek bir {@code INSERT} ile oluşur. */
    public static final int MAX_SEATS = 20_000;

    public Venue {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(ownerId, "ownerId");
        sections = List.copyOf(sections);
        if (name.isBlank()) {
            throw new ValidationException("INV-VAL-0006");
        }
        if (sections.isEmpty()) {
            throw new ValidationException("INV-VAL-0007");
        }
        Set<SectionCode> codes = new LinkedHashSet<>();
        for (Section section : sections) {
            if (!codes.add(section.code())) {
                throw new ValidationException("INV-VAL-0008", section.code());
            }
        }
        int seats = sections.stream().mapToInt(Section::seatCount).sum();
        if (seats > MAX_SEATS) {
            throw new ValidationException("INV-VAL-0011", seats, MAX_SEATS);
        }
    }

    /** Yeni salon; sahibi onu tanımlayan kullanıcı. */
    public static Venue define(VenueId id, Requester requester, String name, List<Section> sections) {
        return new Venue(id, requester.asProvider(), name, sections);
    }

    public int seatCount() {
        return sections.stream().mapToInt(Section::seatCount).sum();
    }

    /** Bölüm kodları, salondaki sırasıyla. */
    public Set<SectionCode> sectionCodes() {
        Set<SectionCode> codes = new LinkedHashSet<>();
        sections.forEach(section -> codes.add(section.code()));
        return codes;
    }

    /** Bu kullanıcı salonda etkinlik açabilir mi? Sahibi veya yönetici; değilse 403. */
    public void requireUsableBy(Requester requester) {
        if (!requester.admin() && !ownerId.value().equals(requester.userId())) {
            throw new BusinessException(Reason.ACCESS_DENIED, "INV-BUS-0007", id.value());
        }
    }
}
