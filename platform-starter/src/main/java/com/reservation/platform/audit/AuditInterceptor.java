package com.reservation.platform.audit;

import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.BusinessException.Reason;
import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.error.ValidationException;
import com.reservation.platform.logging.EventOutcome;
import com.reservation.platform.security.AuthenticatedUser;
import com.reservation.platform.security.Roles;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanContext;
import java.lang.reflect.Method;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;
import org.aopalliance.intercept.MethodInterceptor;
import org.aopalliance.intercept.MethodInvocation;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.aop.support.AopUtils;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionAttribute;
import org.springframework.transaction.interceptor.TransactionAttributeSource;
import org.springframework.transaction.support.DefaultTransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@link Audited} use case'i saran katman (ADR-0088). Use case'in transaction'ını kendisi açar, aynı tanımla
 * ({@code @Transactional}'ın öznitelikleri): use case'in kendi transaction katmanı bu transaction'a katılır. Sıra:
 *
 * <ol>
 *   <li>Use case çalışır; {@link AuditTrail} hedefi ve önce/sonra hâlini toplar.
 *   <li>Başarılıysa {@code success} satırı aynı transaction'a eklenir, sonra commit. Commit'te çıkan sürüm hatası
 *       (JPA {@code @Version}) işi geri aldırır; satır da gider, yerine {@code failure} yazılır.
 *   <li>Kural reddederse transaction geri alınır, {@code failure} satırı yeni bir transaction'da yazılır
 *       ({@code REQUIRES_NEW}): geri alınan işin içinde kalsaydı o da silinirdi.
 *   <li>Teknik hata (veritabanı, ağ, programlama hatası): geri alınır, kayıt yok. İş olmadı; izi log ve trace'te.
 * </ol>
 *
 * <p>Yalnızca token'ı olan bir kullanıcının çağrısı kaydedilir; servis hesabı ({@code SERVICE}) ve kullanıcısız
 * çağrı (zamanlanmış iş, Kafka dinleyicisi) use case'i olduğu gibi çalıştırır. Uç noktanın rolü
 * ({@code @PreAuthorize}) bu katmandan önce denetlenir: rolü olmayanın denemesi güvenlik logunda
 * ({@code SecurityEventLogger}), denetimde değil.
 *
 * <p>Bağımlılıklar ilk çağrıda çözülür: advisor erken, bean post-processor'larla birlikte kurulur; transaction yöneticisini
 * ve veri kaynağını o anda istemek onları erken kurdurur.
 */
final class AuditInterceptor implements MethodInterceptor {

    private static final Logger LOG = LoggerFactory.getLogger(AuditInterceptor.class);

    private static final TransactionDefinition DEFAULT = new DefaultTransactionDefinition();

    private final TransactionAttributeSource transactionAttributes = new AnnotationTransactionAttributeSource();
    private final Supplier<PlatformTransactionManager> transactions;
    private final Supplier<AuditLog> auditLog;
    private final Supplier<JsonMapper> json;

    AuditInterceptor(
            Supplier<PlatformTransactionManager> transactions, Supplier<AuditLog> auditLog, Supplier<JsonMapper> json) {
        this.transactions = transactions;
        this.auditLog = auditLog;
        this.json = json;
    }

    @Override
    public @Nullable Object invoke(MethodInvocation invocation) throws Throwable {
        Method method = invocation.getMethod();
        Object target = invocation.getThis();
        Class<?> targetClass = target == null ? method.getDeclaringClass() : AopUtils.getTargetClass(target);
        @Nullable
        Audited audited = AnnotatedElementUtils.findMergedAnnotation(
                AopUtils.getMostSpecificMethod(method, targetClass), Audited.class);
        Optional<AuthenticatedUser> actor = actor();
        if (audited == null || actor.isEmpty()) {
            return invocation.proceed();
        }
        var call = new Call(audited, actor.get(), new AuditTrail.Entry());
        TransactionDefinition definition =
                Objects.requireNonNullElse(transactionAttributes.getTransactionAttribute(method, targetClass), DEFAULT);
        return ScopedValue.where(AuditTrail.CURRENT, call.entry())
                .call(() -> inTransaction(invocation, definition, call));
    }

    private @Nullable Object inTransaction(MethodInvocation invocation, TransactionDefinition definition, Call call)
            throws Throwable {
        PlatformTransactionManager manager = transactions.get();
        TransactionStatus status = manager.getTransaction(definition);
        Object result;
        try {
            result = invocation.proceed();
            auditLog.get().add(call.success(json.get()));
        } catch (Throwable failure) {
            if (rollsBack(definition, failure)) {
                manager.rollback(status);
                rejected(call, failure);
            } else {
                manager.commit(status);
            }
            throw failure instanceof ConcurrencyFailureException ? conflict() : failure;
        }
        try {
            manager.commit(status);
        } catch (ConcurrencyFailureException concurrent) {
            // Commit'te çıkan sürüm hatası: başka bir işlem aynı satırı değiştirmiş. İş geri alındı (ADR-0053).
            rejected(call, concurrent);
            throw conflict();
        }
        return result;
    }

    /**
     * Eşzamanlılık hatasının çevirisi (ADR-0053), burada da: transaction'ı bu katman açtığı için commit de burada; dıştaki
     * çeviri {@code @Transactional} olmayan use case'i (yönetici API'si) sarmaz.
     */
    private static BusinessException conflict() {
        return new BusinessException(Reason.CONFLICT, PlatformErrorCodes.CONCURRENT_MODIFICATION);
    }

    /** Kural reddettiyse {@code failure} satırı kendi transaction'ında. Yazılamazsa asıl hata yine çağırana gider. */
    private void rejected(Call call, Throwable failure) {
        String code = rejectionCode(failure);
        if (code == null) {
            return;
        }
        var isolated = new TransactionTemplate(transactions.get());
        isolated.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        try {
            isolated.executeWithoutResult(_ -> auditLog.get().add(call.failure(code)));
        } catch (RuntimeException unwritten) {
            LOG.error(
                    "Audit record of the rejected {} could not be written ({})",
                    call.audited().action(),
                    code,
                    unwritten);
        }
    }

    /** Reddedilen deneme mi? Kural ve girdi hataları ile eşzamanlı değişiklik; gerisi teknik hata. */
    static @Nullable String rejectionCode(Throwable failure) {
        return switch (failure) {
            case BusinessException business -> business.code();
            case ValidationException validation -> validation.code();
            case ConcurrencyFailureException _ -> PlatformErrorCodes.CONCURRENT_MODIFICATION;
            default -> null;
        };
    }

    /** {@code @Transactional}'ın geri alma kuralı; tanım öznitelik değilse Spring'in varsayılanı. */
    private static boolean rollsBack(TransactionDefinition definition, Throwable failure) {
        return definition instanceof TransactionAttribute attribute
                ? attribute.rollbackOn(failure)
                : failure instanceof RuntimeException || failure instanceof Error;
    }

    /** Token'daki kullanıcı; servis hesabı ya da token yoksa boş. */
    private static Optional<AuthenticatedUser> actor() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof Jwt jwt)) {
            return Optional.empty();
        }
        AuthenticatedUser user = AuthenticatedUser.from(jwt);
        return user.roles().contains(Roles.SERVICE) ? Optional.empty() : Optional.of(user);
    }

    /**
     * Kaydın adı. Kendi kaydolan kullanıcının adı e-postasıdır; denetim satırı silinemediği için oraya kişisel veri
     * yazılmaz, kimliği yazılır (ADR-0108).
     */
    private static String displayName(AuthenticatedUser actor) {
        return actor.username().contains("@") ? actor.id().toString() : actor.username();
    }

    private static @Nullable String traceId() {
        SpanContext span = Span.current().getSpanContext();
        return span.isValid() ? span.getTraceId() : null;
    }

    /** Bir çağrının denetim bilgisi: anotasyon, kim, use case'in biriktirdikleri. */
    private record Call(Audited audited, AuthenticatedUser actor, AuditTrail.Entry entry) {

        AuditRecord success(JsonMapper json) {
            return record(
                    EventOutcome.SUCCESS,
                    null,
                    entry.before == null ? null : json.writeValueAsString(entry.before),
                    entry.after == null ? null : json.writeValueAsString(entry.after));
        }

        AuditRecord failure(String code) {
            return record(EventOutcome.FAILURE, code, null, null);
        }

        private AuditRecord record(
                EventOutcome outcome, @Nullable String code, @Nullable String before, @Nullable String after) {
            return new AuditRecord(
                    actor.id(),
                    displayName(actor),
                    actor.roles(),
                    audited.action(),
                    audited.target(),
                    entry.targetId,
                    outcome,
                    code,
                    before,
                    after,
                    traceId());
        }
    }
}
