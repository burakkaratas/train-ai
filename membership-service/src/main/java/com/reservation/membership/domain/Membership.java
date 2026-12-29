package com.reservation.membership.domain;

import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.BusinessException.Reason;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Bir müşterinin bir sağlayıcının planına üyeliği (ADR-0101, ADR-0104). Durumlar {@link MembershipStatus}'ta.
 *
 * <p><b>Para alınmışken üyelik kapanmaz.</b> Sonucu beklenen ödeme varken ne müşteri vazgeçebilir ne de süre dolar; komut,
 * sonuç gelene kadar yeniden gönderilir. Bu yüzden karşılıksız ücret ve iade yolu yok.
 *
 * @param providerId planın sahibi; üyelik yalnızca onun etkinlik ve kaynaklarında geçerli
 * @param version üyenin girdiği plan sürümü; plan değişse de dönem sonuna kadar bu
 * @param period dönemin sırası, 1'den
 * @param payment dönemin son ödeme denemesi
 * @param payBy ilk ücretin alınması gereken son an
 * @param startedAt ilk ücretin alındığı an; o ana kadar yok
 * @param validUntil dönemin sonu (hariç); avantajlar buraya kadar
 * @param cancelRequestedAt müşterinin iptal istediği an
 * @param revision kaç kez değiştiği; olay taşır (ADR-0101)
 */
public record Membership(
        MembershipId id,
        UUID customerId,
        ProviderId providerId,
        PlanId planId,
        PlanVersion version,
        MembershipStatus status,
        int period,
        PeriodPayment payment,
        Instant payBy,
        @Nullable Instant startedAt,
        @Nullable Instant validUntil,
        @Nullable Instant cancelRequestedAt,
        Instant createdAt,
        Instant updatedAt,
        long revision) {

    static final int FIRST_PERIOD = 1;

    public Membership {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(customerId, "customerId");
        Objects.requireNonNull(providerId, "providerId");
        Objects.requireNonNull(planId, "planId");
        Objects.requireNonNull(version, "version");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(payment, "payment");
        Objects.requireNonNull(payBy, "payBy");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(updatedAt, "updatedAt");
    }

    /**
     * Yeni üyelik, ücreti istenmiş hâlde. Müşteri gördüğü sürümü söyler: plan bu arada değiştiyse 409
     * ({@code MBR-BUS-0005}), görmediği bir ücret alınmaz.
     */
    public static Membership subscribe(
            MembershipId id,
            UUID customerId,
            Plan plan,
            int seenVersion,
            String method,
            PaymentTerms terms,
            Instant now) {
        if (plan.isClosed()) {
            throw new BusinessException(
                    Reason.CONFLICT, "MBR-BUS-0004", plan.id().value());
        }
        if (plan.current().number() != seenVersion) {
            throw new BusinessException(
                    Reason.CONFLICT,
                    "MBR-BUS-0005",
                    plan.id().value(),
                    plan.current().number(),
                    seenVersion);
        }
        return new Membership(
                id,
                customerId,
                plan.providerId(),
                plan.id(),
                plan.current(),
                MembershipStatus.PENDING_PAYMENT,
                FIRST_PERIOD,
                new PeriodPayment(PeriodPayment.FIRST, method, now.plus(terms.resendAfter()), null),
                now.plus(terms.window()),
                null,
                null,
                null,
                now,
                now,
                0);
    }

    /**
     * Ödemenin süreleri.
     *
     * @param window ilk ücretin alınması için süre
     * @param resendAfter sonucu gelmeyen komutun yeniden gönderilme süresi
     */
    public record PaymentTerms(Duration window, Duration resendAfter) {}

    /**
     * Ödeme isteğinin anahtarı: üyelik, dönem ve deneme. Yeniden gönderilen komut aynı anahtarı taşır, para bir kez alınır;
     * reddedilen ödemeden sonraki deneme yeni anahtar alır, yoksa payment eski reddi yinelerdi.
     */
    public String paymentKey() {
        return "membership:" + id + ":" + period + ":" + payment.attempt();
    }

    /** Reddedilen ilk ödemeden sonra yeniden deneme. Ödeme beklenmiyorsa ya da sürüyorsa 409 ({@code MBR-BUS-0008}). */
    public Membership retryPayment(String method, Duration resendAfter, Instant now) {
        if (status != MembershipStatus.PENDING_PAYMENT || payment.inProgress() || !now.isBefore(payBy)) {
            throw new BusinessException(Reason.CONFLICT, "MBR-BUS-0008", id.value(), status);
        }
        return with(status, payment.retried(method, now.plus(resendAfter)), now);
    }

    /**
     * Dönemin ücreti alındı. Hangi denemenin olduğuna bakılmaz: para alındıysa üyelik başlar. Tekrar gelen sonuç boş döner.
     */
    public Optional<Membership> captured(int paidPeriod, Instant now) {
        if (status != MembershipStatus.PENDING_PAYMENT || paidPeriod != period) {
            return Optional.empty();
        }
        return Optional.of(new Membership(
                id,
                customerId,
                providerId,
                planId,
                version,
                MembershipStatus.ACTIVE,
                period,
                payment.settled(null),
                payBy,
                now,
                now.atOffset(ZoneOffset.UTC)
                        .plusMonths(version.terms().periodMonths())
                        .toInstant(),
                null,
                createdAt,
                now,
                revision + 1));
    }

    /**
     * Para alınamadı. Yalnızca süren denemenin sonucu sayılır: önceki denemenin tekrar gelen reddi, bu sırada süren yeni
     * denemeyi bitmiş göstermemeli.
     */
    public Optional<Membership> paymentFailed(String key, String reason, Instant now) {
        if (status != MembershipStatus.PENDING_PAYMENT
                || !payment.inProgress()
                || !paymentKey().equals(key)) {
            return Optional.empty();
        }
        return Optional.of(with(status, payment.settled(reason), now));
    }

    /**
     * Müşterinin iptali. {@code ACTIVE} üyelik dönem sonuna kadar sürer, yenilenmez; öbürleri hemen kapanır. Ödeme
     * sürerken ya da kapanmış üyelikte 409 ({@code MBR-BUS-0009}). İptali istenmiş üyelik olduğu gibi döner.
     */
    public Membership cancel(Instant now) {
        if (!status.isOpen() || payment.inProgress()) {
            throw new BusinessException(Reason.CONFLICT, "MBR-BUS-0009", id.value(), status);
        }
        if (cancelRequestedAt != null) {
            return this;
        }
        MembershipStatus next = status == MembershipStatus.ACTIVE ? status : MembershipStatus.CANCELED;
        return new Membership(
                id,
                customerId,
                providerId,
                planId,
                version,
                next,
                period,
                payment,
                payBy,
                startedAt,
                validUntil,
                now,
                createdAt,
                now,
                revision + 1);
    }

    /**
     * Zamanın üyeliğe ne yaptığı ({@link #dueAt}): sonucu gelmeyen ödeme yeniden istenir, süresinde ödenmeyen üyelik düşer,
     * dönemi biten kapanır ya da {@code PAST_DUE} olur. Vakti gelmediyse boş.
     */
    public Optional<Membership> elapsed(Duration resendAfter, Instant now) {
        Instant due = dueAt();
        if (due == null || now.isBefore(due)) {
            return Optional.empty();
        }
        if (payment.inProgress()) {
            return Optional.of(with(status, payment.resendAt(now.plus(resendAfter)), now));
        }
        if (status == MembershipStatus.PENDING_PAYMENT) {
            return Optional.of(with(MembershipStatus.EXPIRED, payment, now));
        }
        return Optional.of(
                with(cancelRequestedAt == null ? MembershipStatus.PAST_DUE : MembershipStatus.CANCELED, payment, now));
    }

    /** Zamanlanmış işin bu üyeliğe bakacağı an; bekleyen bir şey yoksa yok. */
    public @Nullable Instant dueAt() {
        if (payment.inProgress()) {
            return payment.resendAt();
        }
        return switch (status) {
            case PENDING_PAYMENT -> payBy;
            case ACTIVE -> validUntil;
            case PAST_DUE, EXPIRED, CANCELED -> null;
        };
    }

    public boolean belongsTo(UUID customer) {
        return customerId.equals(customer);
    }

    /** Üyelik yok ya da başkasının: ikisi aynı cevap. */
    public static BusinessException notFound(MembershipId id) {
        return new BusinessException(Reason.NOT_FOUND, "MBR-BUS-0007", id.value());
    }

    private Membership with(MembershipStatus next, PeriodPayment nextPayment, Instant now) {
        return new Membership(
                id,
                customerId,
                providerId,
                planId,
                version,
                next,
                period,
                nextPayment,
                payBy,
                startedAt,
                validUntil,
                cancelRequestedAt,
                createdAt,
                now,
                revision + 1);
    }
}
