package com.reservation.platform.logging;

import org.jspecify.annotations.Nullable;

/**
 * İsteğin kapsamlı değerleri (Scoped Values, JEP 506; ADR-0065). {@link UserLogContextFilter} doğrulanmış token'ın
 * {@code sub}'ını isteğin süresince bağlar; istek bitince bağ kendiliğinden çözülür, temizlenecek bir şey yoktur.
 *
 * <p>MDC ve {@code SecurityContextHolder} {@code ThreadLocal}'dır: değeri yalnızca o thread görür, bir alt göreve
 * (Structured Concurrency, JEP 505) geçmez. Scoped Value alt görevlere miras kalır: istek içinde açılan bir
 * {@code StructuredTaskScope}'un her alt görevi kullanıcıyı {@link #userId()} ile okur. Değer değiştirilemez ve kapsam
 * dışında okunamaz ({@code orElse(null)} döner); sanal thread'de maliyeti bir {@code ThreadLocal}'dan düşüktür (değer
 * thread'e yazılmaz, çağrı yığınında taşınır).
 *
 * <p>Bugün tek değer var. Kullanıcı kimliği loga MDC'den (ADR-0018), erişim satırına istek özniteliğinden (ADR-0060)
 * gider; bu sınıf aynı değeri alt görevler için taşır.
 */
public final class RequestScope {

    /** Doğrulanmış token'ın {@code sub}'ı; yalnızca filtrenin kapsamında bağlı. */
    static final ScopedValue<String> USER_ID = ScopedValue.newInstance();

    private RequestScope() {}

    /** İsteğin kullanıcısı; kimliği doğrulanmış bir isteğin kapsamında değilsek (iş, test, anonim uç) {@code null}. */
    public static @Nullable String userId() {
        // orElse(null) kabul edilmez (değerler null olamaz); bağlı değilse okumak NoSuchElementException atar.
        return USER_ID.isBound() ? USER_ID.get() : null;
    }

    /** Kapsamda bağlı bir kullanıcı var mı. */
    public static boolean hasUser() {
        return USER_ID.isBound();
    }
}
