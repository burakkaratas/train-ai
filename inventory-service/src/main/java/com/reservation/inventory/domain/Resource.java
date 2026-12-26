package com.reservation.inventory.domain;

import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.BusinessException.Reason;
import com.reservation.platform.error.ValidationException;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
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
 *   <li>Kaynakta en fazla {@value #MAX_SLOTS} slot, bir sırada en fazla {@value SlotRow#MAX_SLOTS}.
 *   <li><b>Değişmez.</b> Oturma düzeni oluşturulduktan sonra değişmez; değişirse yeni kaynak tanımlanır. Etkinliğin
 *       slotları yayınlanırken kaynaktan kopyalanır; kaynak değişseydi satılmış slotlar boşlukta kalabilirdi.
 *   <li><b>Hazırlık süresi</b> 0 ile {@value #MAX_TURNOVER_HOURS} saat arası: bir etkinlik bittikten sonra kaynak bu süre
 *       boyunca dolu sayılır (sinema salonunda temizlik, toplantı odasında düzen). Kesişme bu süreyle denetlenir;
 *       etkinlik ve doğrudan kiralama için aynı.
 *   <li><b>Kapatma (ADR-0094):</b> sahibi ya da yönetici kaynağı kapatır ({@code closedAt}); kapalı kaynakta yeni aralık
 *       tutması ve yeni etkinlik açılmaz, açık aralık tutmaları silinir, onaylı aralık rezervasyonları iptale girer.
 *       Yeniden açılmaz: kaynak değişmezdir, yenisi tanımlanır. Yayındaki etkinliklerine dokunulmaz; sağlayıcı onları
 *       ayrıca iptal eder.
 *   <li><b>Sahiplik (ADR-0014):</b> kaynağı sağlayıcı tanımlar; yalnızca sahibi ve yönetici onunla etkinlik açar.
 *       Kaynağı herkes görür (oturma planı).
 * </ul>
 *
 * <p>Numaralı bölümün kapasitesi saklanmaz, slot sayısından türer ({@link #slotCount()}): iki değer çelişemez. Ayakta
 * bölümün (ADR-0040) yalnızca kapasitesi vardır ({@link Section#standing}).
 */
public record Resource(
        ResourceId id,
        ProviderId ownerId,
        String name,
        List<Section> sections,
        Duration turnover,
        @Nullable RentalTerms rental,
        @Nullable Instant closedAt) {

    /** Bir kaynaktaki en fazla slot: bir etkinliğin slotları tek bir {@code INSERT} ile oluşur. */
    public static final int MAX_SLOTS = 20_000;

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
        int slots = sections.stream().mapToInt(Section::slotCount).sum();
        if (slots > MAX_SLOTS) {
            throw new ValidationException("INV-VAL-0011", slots, MAX_SLOTS);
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
        return new Resource(id, requester.asProvider(), name, sections, turnover, rental, null);
    }

    /**
     * Kaynağı kapatır (ADR-0094): yalnızca sahibi ya da yönetici (403, {@code INV-BUS-0007}); zaten kapalıysa 409
     * ({@code INV-BUS-0023}).
     */
    public Resource close(Requester requester, Instant now) {
        requireUsableBy(requester);
        requireOpen();
        return new Resource(id, ownerId, name, sections, turnover, rental, now.truncatedTo(ChronoUnit.MICROS));
    }

    /** Açık mı: kapalı kaynakta yeni aralık tutması ve yeni etkinlik yok, 409 ({@code INV-BUS-0023}). */
    public void requireOpen() {
        if (closedAt != null) {
            throw new BusinessException(Reason.CONFLICT, "INV-BUS-0023", id.value(), closedAt);
        }
    }

    public boolean isClosed() {
        return closedAt != null;
    }

    /** Kiralama koşulları; kaynak doğrudan kiralanmıyorsa 409 ({@code INV-BUS-0014}). */
    public RentalTerms requireRentable() {
        if (rental == null) {
            throw new BusinessException(Reason.CONFLICT, "INV-BUS-0014", id.value());
        }
        return rental;
    }

    /** Slotlu etkinlik açılabilir mi? Bölümü olmayan kaynakta (toplantı odası) 409 ({@code INV-BUS-0015}). */
    public void requireSlots() {
        if (sections.isEmpty()) {
            throw new BusinessException(Reason.CONFLICT, "INV-BUS-0015", id.value());
        }
    }

    public int slotCount() {
        return sections.stream().mapToInt(Section::slotCount).sum();
    }

    /** Kaynağa kaç kişi girer: numaralı slotlar ve ayakta bölümlerin kapasitesi. */
    public int capacity() {
        return sections.stream().mapToInt(Section::capacity).sum();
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
