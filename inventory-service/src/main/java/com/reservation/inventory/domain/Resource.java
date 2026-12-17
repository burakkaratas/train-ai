package com.reservation.inventory.domain;

import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.BusinessException.Reason;
import com.reservation.platform.error.ValidationException;
import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * Kaynak (aggregate root, ADR-0034, ADR-0036): rezerve edilen fiziksel ya da mantıksal şey; salon, stüdyo, toplantı
 * odası. Adı, oturma düzeni (bölüm bölüm, sıra sıra; ADR-0031), hazırlık süresi ve doğrudan kiralanıyorsa kiralama
 * koşulları ({@link RentalTerms}, ADR-0037) var. Bir kez tanımlanır, birçok etkinlikte ve kiralamada kullanılır.
 *
 * <p>Kurallar:
 *
 * <ul>
 *   <li>Ad boş olamaz; bölüm ya da kiralama koşulları var (ikisi birden de olur: salon hem seans hem özel kiralama
 *       yapar; toplantı odasının bölümü yoktur); bölüm kodları ve bir bölümdeki sıra adları tekrar etmez.
 *   <li>Kaynakta en fazla {@value #MAX_SEATS} koltuk, bir sırada en fazla {@value SeatRow#MAX_SEATS}.
 *   <li><b>Değişmez.</b> Oturma düzeni oluşturulduktan sonra değişmez; değişirse yeni kaynak tanımlanır. Etkinliğin
 *       koltukları yayınlanırken kaynaktan kopyalanır; kaynak değişseydi satılmış koltuklar boşlukta kalabilirdi.
 *   <li><b>Hazırlık süresi</b> 0 ile {@value #MAX_TURNOVER_HOURS} saat arası: bir etkinlik bittikten sonra kaynak bu süre
 *       boyunca dolu sayılır (sinema salonunda temizlik, toplantı odasında düzen). Kesişme bu süreyle denetlenir;
 *       etkinlik ve doğrudan kiralama için aynı.
 *   <li><b>Sahiplik (ADR-0014):</b> kaynağı sağlayıcı tanımlar; yalnızca sahibi ve yönetici onunla etkinlik açar.
 *       Kaynağı herkes görür (oturma planı).
 * </ul>
 *
 * <p>Kapasite saklanmaz, koltuk sayısından türer ({@link #seatCount()}): iki değer çelişemez.
 */
public record Resource(
        ResourceId id,
        ProviderId ownerId,
        String name,
        List<Section> sections,
        Duration turnover,
        @Nullable RentalTerms rental) {

    /** Bir kaynaktaki en fazla koltuk: bir etkinliğin koltukları tek bir {@code INSERT} ile oluşur. */
    public static final int MAX_SEATS = 20_000;

    /** En uzun hazırlık süresi: bir gün. */
    public static final int MAX_TURNOVER_HOURS = 24;

    public static final Duration MAX_TURNOVER = Duration.ofHours(MAX_TURNOVER_HOURS);

    public Resource {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(ownerId, "ownerId");
        Objects.requireNonNull(turnover, "turnover");
        sections = List.copyOf(sections);
        if (name.isBlank()) {
            throw new ValidationException("INV-VAL-0006");
        }
        if (sections.isEmpty() && rental == null) {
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
        if (turnover.isNegative() || turnover.compareTo(MAX_TURNOVER) > 0) {
            throw new ValidationException("INV-VAL-0025", turnover.toMinutes(), MAX_TURNOVER.toMinutes());
        }
    }

    /** Yeni kaynak; sahibi onu tanımlayan kullanıcı. */
    public static Resource define(
            ResourceId id,
            Requester requester,
            String name,
            List<Section> sections,
            Duration turnover,
            @Nullable RentalTerms rental) {
        return new Resource(id, requester.asProvider(), name, sections, turnover, rental);
    }

    /** Kiralama koşulları; kaynak doğrudan kiralanmıyorsa 409 ({@code INV-BUS-0014}). */
    public RentalTerms requireRentable() {
        if (rental == null) {
            throw new BusinessException(Reason.CONFLICT, "INV-BUS-0014", id.value());
        }
        return rental;
    }

    /** Koltuklu etkinlik açılabilir mi? Bölümü olmayan kaynakta (toplantı odası) 409 ({@code INV-BUS-0015}). */
    public void requireSeats() {
        if (sections.isEmpty()) {
            throw new BusinessException(Reason.CONFLICT, "INV-BUS-0015", id.value());
        }
    }

    public int seatCount() {
        return sections.stream().mapToInt(Section::seatCount).sum();
    }

    /** Bölüm kodları, kaynaktaki sırasıyla. */
    public Set<SectionCode> sectionCodes() {
        Set<SectionCode> codes = new LinkedHashSet<>();
        sections.forEach(section -> codes.add(section.code()));
        return codes;
    }

    /** Bu kullanıcı kaynakta etkinlik açabilir mi? Sahibi veya yönetici; değilse 403. */
    public void requireUsableBy(Requester requester) {
        if (!requester.admin() && !ownerId.value().equals(requester.userId())) {
            throw new BusinessException(Reason.ACCESS_DENIED, "INV-BUS-0007", id.value());
        }
    }
}
