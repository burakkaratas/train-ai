package com.reservation.membership.domain;

import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.BusinessException.Reason;
import java.time.Instant;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * Sağlayıcının üyelik planı (ADR-0101, ADR-0103): adı ve yürürlükteki sürümü. Önceki sürümler silinmez, plandan ayrı
 * okunur.
 *
 * <p>Taslak yok: plan açılınca 1. sürümü yayınlanır. Yapılabilecek iki şey var: yeni sürüm yayınlamak ve kapatmak.
 * Kapatılan plan yeniden açılmaz.
 *
 * <p>Sahiplik (ADR-0014): planı herkes okur, yalnızca sahibi ve yönetici değiştirir. Başkasının planını değiştirmek
 * isteyen "yok" cevabı alır ({@code MBR-BUS-0001}).
 *
 * @param current yürürlükteki sürüm; yeni üye bunun koşullarıyla girer
 * @param closedAt kapatıldığı an; açık planda yok
 * @param revision planın kaç kez değiştiği (ETag, ADR-0028); sürümün numarası değil, kapatma da artırır
 */
public record Plan(
        PlanId id,
        ProviderId providerId,
        String name,
        PlanVersion current,
        Instant createdAt,
        @Nullable Instant closedAt,
        long revision) {

    public Plan {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(providerId, "providerId");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(current, "current");
        Objects.requireNonNull(createdAt, "createdAt");
    }

    /** Yeni plan ve 1. sürümü. Sahibi, isteği yapan kullanıcıdır. */
    public static Plan open(PlanId id, Requester requester, String name, PlanTerms terms, Instant now) {
        PlanVersion first = new PlanVersion(PlanVersion.FIRST, terms, now);
        return new Plan(id, requester.asProvider(), name.strip(), first, now, null, 0);
    }

    /**
     * Yeni sürüm. Var olan üyeler dönem sonuna kadar eski sürümde kalır. Koşullar aynıysa reddedilir: yinelenen istek
     * boş bir sürüm açmasın.
     */
    public Plan publish(PlanTerms terms, Requester requester, Instant now) {
        requireManagedBy(requester);
        requireOpen();
        if (terms.equals(current.terms())) {
            throw new BusinessException(Reason.CONFLICT, "MBR-BUS-0003", id.value());
        }
        PlanVersion next = new PlanVersion(current.number() + 1, terms, now);
        return new Plan(id, providerId, name, next, createdAt, null, revision + 1);
    }

    /** Kapatılan plan yeni üye almaz. */
    public Plan close(Requester requester, Instant now) {
        requireManagedBy(requester);
        requireOpen();
        return new Plan(id, providerId, name, current, createdAt, now, revision + 1);
    }

    public boolean isClosed() {
        return closedAt != null;
    }

    public boolean isManagedBy(Requester requester) {
        return requester.admin() || providerId.equals(requester.asProvider());
    }

    /** Plan yok ya da bu kullanıcı onu yönetemez: ikisi aynı cevap. */
    public static BusinessException notFound(PlanId id) {
        return new BusinessException(Reason.NOT_FOUND, "MBR-BUS-0001", id.value());
    }

    private void requireManagedBy(Requester requester) {
        if (!isManagedBy(requester)) {
            throw notFound(id);
        }
    }

    private void requireOpen() {
        if (isClosed()) {
            throw new BusinessException(Reason.CONFLICT, "MBR-BUS-0002", id.value());
        }
    }
}
