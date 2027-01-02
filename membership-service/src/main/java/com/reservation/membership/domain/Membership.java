package com.reservation.membership.domain;

import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.BusinessException.Reason;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Bir müşterinin bir sağlayıcının planına üyeliği (ADR-0101, ADR-0104, ADR-0106). Durumlar {@link MembershipStatus}'ta.
 *
 * <p><b>Para alınmışken üyelik kapanmaz.</b> Sonucu beklenen ödeme varken ne müşteri vazgeçebilir ne de süre dolar; komut,
 * sonuç gelene kadar yeniden gönderilir. Bu yüzden karşılıksız ücret ve iade yolu yok.
 *
 * @param providerId planın sahibi; üyelik yalnızca onun etkinlik ve kaynaklarında geçerli
 * @param version üyenin girdiği plan sürümü; plan değişse de dönem sonuna kadar bu
 * @param period dönemin sırası, 1'den
 * @param payment dönemin son ödeme denemesi
 * @param payBy dönemin ücretinin alınması gereken son an
 * @param startedAt ilk ücretin alındığı an; o ana kadar yok
 * @param validUntil dönemin sonu (hariç); avantajlar buraya kadar
 * @param renewal süren dönemin yenilenmesi; dönem sürmüyorsa {@link Renewal#NONE}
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
        Renewal renewal,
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
        Objects.requireNonNull(renewal, "renewal");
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
            MembershipTerms terms,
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
                PeriodPayment.firstAttempt(method, now.plus(terms.resendAfter())),
                now.plus(terms.window()),
                null,
                null,
                Renewal.NONE,
                null,
                now,
                now,
                0);
    }

    /**
     * Ödeme isteğinin anahtarı: üyelik, dönem ve deneme. Yeniden gönderilen komut aynı anahtarı taşır, para bir kez alınır;
     * reddedilen ödemeden sonraki deneme yeni anahtar alır, yoksa payment eski reddi yinelerdi.
     */
    public String paymentKey() {
        return "membership:" + id + ":" + period + ":" + payment.attempt();
    }

    /** Alınamayan ücreti müşteri yeniden dener. Ücret beklenmiyorsa ya da ödeme sürüyorsa 409 ({@code MBR-BUS-0008}). */
    public Membership retryPayment(String method, MembershipTerms terms, Instant now) {
        if (!awaitsFee() || payment.inProgress() || !now.isBefore(payBy)) {
            throw new BusinessException(Reason.CONFLICT, "MBR-BUS-0008", id.value(), status);
        }
        return with(status, payment.retried(method, now.plus(terms.resendAfter())), now);
    }

    /**
     * Dönemin ücreti alındı: dönem bu anda başlar. Hangi denemenin olduğuna bakılmaz: para alındıysa üyelik sürer. Geç
     * ödeyen, avantajsız geçen günleri ödemez. Tekrar gelen sonuç boş döner.
     */
    public Optional<Membership> captured(int paidPeriod, MembershipTerms terms, Instant now) {
        if (!awaitsFee() || paidPeriod != period) {
            return Optional.empty();
        }
        Instant end = now.atOffset(ZoneOffset.UTC)
                .plusMonths(version.terms().periodMonths())
                .toInstant();
        return Optional.of(new Membership(
                id,
                customerId,
                providerId,
                planId,
                version,
                MembershipStatus.ACTIVE,
                period,
                payment.captured(),
                payBy,
                startedAt == null ? now : startedAt,
                end,
                new Renewal(end.minus(terms.reminder()), null),
                null,
                createdAt,
                now,
                revision + 1));
    }

    /**
     * Para alınamadı. Yalnızca süren denemenin sonucu sayılır: önceki denemenin tekrar gelen reddi, bu sırada süren yeni
     * denemeyi bitmiş göstermemeli. Yenileme ücreti süresi içinde kendiliğinden yeniden denenir; ilk ücreti müşteri dener.
     */
    public Optional<Membership> paymentFailed(String key, String reason, MembershipTerms terms, Instant now) {
        if (!awaitsFee() || !payment.inProgress() || !paymentKey().equals(key)) {
            return Optional.empty();
        }
        Instant next = now.plus(terms.retryAfter());
        boolean retried = status == MembershipStatus.PAST_DUE && next.isBefore(payBy);
        return Optional.of(with(status, payment.failed(reason, retried ? next : null), now));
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
                Renewal.NONE,
                now,
                createdAt,
                now,
                revision + 1);
    }

    /**
     * Hesap siliniyor (ADR-0108): açık üyelik dönem sonu beklenmeden biter, avantajı da. Ödeme sürüyorsa boş: para alınmışken
     * üyelik kapanmaz, sonuç beklenir. Kapanmış üyelikte de boş.
     */
    public Optional<Membership> terminated(Instant now) {
        if (!status.isOpen() || payment.inProgress()) {
            return Optional.empty();
        }
        return Optional.of(new Membership(
                id,
                customerId,
                providerId,
                planId,
                version,
                MembershipStatus.CANCELED,
                period,
                payment,
                payBy,
                startedAt,
                validUntil != null && validUntil.isAfter(now) ? now : validUntil,
                Renewal.NONE,
                cancelRequestedAt == null ? now : cancelRequestedAt,
                createdAt,
                now,
                revision + 1));
    }

    /**
     * Zamanın üyeliğe ne yaptığı ({@link #dueAt}): sonucu gelmeyen ödeme yeniden istenir, yenileme hatırlatılır, dönemi biten
     * yenilenir ya da kapanır, alınamayan yenileme ücreti yeniden denenir, süresinde ödenmeyen düşer. Vakti gelmediyse boş.
     *
     * @param plan üyeliğin planı, şimdiki hâliyle
     */
    public Optional<Membership> elapsed(Plan plan, MembershipTerms terms, Instant now) {
        Instant due = dueAt();
        if (due == null || now.isBefore(due)) {
            return Optional.empty();
        }
        if (payment.inProgress()) {
            return Optional.of(with(status, payment.resendAt(now.plus(terms.resendAfter())), now));
        }
        if (status == MembershipStatus.ACTIVE) {
            return Optional.of(now.isBefore(validUntil) ? reminded(plan, now) : ended(plan, terms, now));
        }
        if (payment.retryAt() != null && now.isBefore(payBy)) {
            return Optional.of(with(status, payment.retried(payment.method(), now.plus(terms.resendAfter())), now));
        }
        return Optional.of(with(MembershipStatus.EXPIRED, payment, now));
    }

    /** Yenilemede geçilecek sürüm burada sabitlenir: sonradan yayınlanan sürümün ücretini müşteri görmedi. */
    private Membership reminded(Plan plan, Instant now) {
        return new Membership(
                id,
                customerId,
                providerId,
                planId,
                version,
                status,
                period,
                payment,
                payBy,
                startedAt,
                validUntil,
                plan.isClosed() ? Renewal.NONE : new Renewal(null, plan.current()),
                cancelRequestedAt,
                createdAt,
                now,
                revision + 1);
    }

    /**
     * Dönem bitti. Yenilenen üyelik hatırlatılan sürüme geçer; hatırlatılamadıysa (iş o arada çalışmadı) kendi sürümünde
     * kalır. İptali istenmiş ve planı kapanmış üyelik yenilenmez.
     */
    private Membership ended(Plan plan, MembershipTerms terms, Instant now) {
        if (cancelRequestedAt != null || plan.isClosed()) {
            return with(cancelRequestedAt == null ? MembershipStatus.EXPIRED : MembershipStatus.CANCELED, payment, now);
        }
        PlanVersion agreed = renewal.version();
        return new Membership(
                id,
                customerId,
                providerId,
                planId,
                agreed == null ? version : agreed,
                MembershipStatus.PAST_DUE,
                period + 1,
                PeriodPayment.firstAttempt(payment.method(), now.plus(terms.resendAfter())),
                now.plus(terms.grace()),
                startedAt,
                validUntil,
                Renewal.NONE,
                cancelRequestedAt,
                createdAt,
                now,
                revision + 1);
    }

    /** Zamanlanmış işin bu üyeliğe bakacağı an; bekleyen bir şey yoksa yok. */
    public @Nullable Instant dueAt() {
        if (payment.inProgress()) {
            return payment.resendAt();
        }
        return switch (status) {
            case PENDING_PAYMENT -> payBy;
            case ACTIVE -> renewal.remindAt() == null ? validUntil : renewal.remindAt();
            case PAST_DUE -> payment.retryAt() == null ? payBy : payment.retryAt();
            case EXPIRED, CANCELED -> null;
        };
    }

    /** Dönemin ücreti bekleniyor: ilk ücret ya da yenileme. */
    private boolean awaitsFee() {
        return status == MembershipStatus.PENDING_PAYMENT || status == MembershipStatus.PAST_DUE;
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
                renewal,
                cancelRequestedAt,
                createdAt,
                now,
                revision + 1);
    }
}
