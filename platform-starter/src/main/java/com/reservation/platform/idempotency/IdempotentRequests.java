package com.reservation.platform.idempotency;

import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.BusinessException.Reason;
import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.error.SystemException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.json.JsonMapper;

/**
 * Tekrarlanabilir istekler (ADR-0047). Bir iş, bir çağıranın bir anahtarıyla en çok bir kez yapılır:
 *
 * <ol>
 *   <li>Anahtar {@code idempotent_request} tablosunda {@code IN_PROGRESS} olarak alınır
 *       ({@code insert ... on conflict do nothing}). Aynı anda gelen ikinci istek satırı bulur: 409
 *       ({@code PLT-BUS-0005}).
 *   <li>İş çalışır. Biterse sonucu (JSON) yazılır, satır {@code COMPLETED} olur. Hatayla biterse satır silinir: aynı
 *       anahtarla yeniden denemek işi yeniden çalıştırır. Hata saklanmaz; geçici bir hata (502) kalıcı olmasın.
 *   <li>Aynı anahtarla gelen sonraki istek saklanan sonucu alır ({@link Outcome#replayed()}). Gövde farklıysa 422
 *       ({@code PLT-BUS-0004}): anahtar başka bir istek için kullanılmış.
 * </ol>
 *
 * <p>Satır {@code retention} süresince (varsayılan 24 saat) geçerlidir; süresi geçen satır yokmuş gibi sayılır.
 *
 * <p><b>İşlemin dışında çağrılır.</b> Anahtarın alınması iş başlamadan görünür olmalı; dış bir işlemin içinde olsaydı
 * aynı anda gelen istek onu göremezdi. İşin kendisi kendi işlemlerini açar. Sonucu küçük tutun: tipik olarak
 * oluşturulan kaynağın kimliği; yanıt o kimlikle yeniden okunur.
 */
public final class IdempotentRequests {

    /** Silinen bir satırla yarışılırsa anahtarın en çok kaç kez yeniden alınmaya çalışılacağı. */
    private static final int ATTEMPTS = 3;

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final Duration retention;

    public IdempotentRequests(JdbcClient jdbc, JsonMapper json, Duration retention) {
        this.jdbc = jdbc;
        this.json = json;
        this.retention = retention;
    }

    /** İşin sonucu ve ilk istekte mi yapıldığı. */
    public record Outcome<T>(T value, boolean replayed) {}

    /**
     * İşi bu anahtarla bir kez yapar.
     *
     * @param scope çağıran ve işlem, ör. {@code payments:booking-service}
     * @param request isteğin gövdesi; özeti anahtarla saklanır
     * @param type sonucun tipi; JSON'a yazılıp geri okunabilmeli (record)
     */
    public <T> Outcome<T> run(String scope, IdempotencyKey key, Object request, Class<T> type, Supplier<T> work) {
        String fingerprint = fingerprint(request);
        for (int attempt = 0; attempt < ATTEMPTS; attempt++) {
            if (claim(scope, key, fingerprint)) {
                return new Outcome<>(execute(scope, key, work), false);
            }
            Optional<Stored> stored = find(scope, key);
            if (stored.isPresent()) {
                return replay(stored.get(), fingerprint, type);
            }
            // Satır bu arada silindi (öbür istek hatayla bitti ya da süresi geçti): yeniden alınmaya çalışılır.
        }
        throw inProgress();
    }

    /**
     * Süresi geçen satırları siler (ADR-0044, {@link IdempotentRequestPurgeJob}). Doğruluk için gerekmez: süresi geçen
     * satır zaten yokmuş gibi sayılır, aynı anahtar gelince silinir. Silme, bir daha gelmeyen anahtarların tabloyu
     * şişirmesini önler.
     *
     * @return silinen satır sayısı
     */
    public int purge() {
        return jdbc.sql("delete from idempotent_request where created_at <= now() - make_interval(secs => :seconds)")
                .param("seconds", retention.toSeconds())
                .update();
    }

    private boolean claim(String scope, IdempotencyKey key, String fingerprint) {
        jdbc.sql("""
                        delete from idempotent_request
                         where scope = :scope and idempotency_key = :key
                           and created_at <= now() - make_interval(secs => :seconds)""")
                .param("scope", scope)
                .param("key", key.value())
                .param("seconds", retention.toSeconds())
                .update();
        return jdbc.sql("""
                        insert into idempotent_request (scope, idempotency_key, fingerprint, state)
                        values (:scope, :key, :fingerprint, 'IN_PROGRESS')
                        on conflict do nothing""")
                        .param("scope", scope)
                        .param("key", key.value())
                        .param("fingerprint", fingerprint)
                        .update()
                == 1;
    }

    private <T> T execute(String scope, IdempotencyKey key, Supplier<T> work) {
        T value;
        try {
            value = work.get();
        } catch (RuntimeException failed) {
            jdbc.sql("delete from idempotent_request where scope = :scope and idempotency_key = :key")
                    .param("scope", scope)
                    .param("key", key.value())
                    .update();
            throw failed;
        }
        jdbc.sql("""
                        update idempotent_request set state = 'COMPLETED', result = :result
                         where scope = :scope and idempotency_key = :key""")
                .param("result", json.writeValueAsString(value))
                .param("scope", scope)
                .param("key", key.value())
                .update();
        return value;
    }

    private record Stored(String fingerprint, String state, String result) {}

    private Optional<Stored> find(String scope, IdempotencyKey key) {
        return jdbc.sql("""
                        select fingerprint, state, coalesce(result, '') as result from idempotent_request
                         where scope = :scope and idempotency_key = :key""")
                .param("scope", scope)
                .param("key", key.value())
                .query((rs, row) -> new Stored(
                        Objects.requireNonNull(rs.getString("fingerprint")),
                        Objects.requireNonNull(rs.getString("state")),
                        Objects.requireNonNull(rs.getString("result"))))
                .optional();
    }

    private <T> Outcome<T> replay(Stored stored, String fingerprint, Class<T> type) {
        if (!stored.fingerprint().equals(fingerprint)) {
            throw new BusinessException(Reason.RULE_VIOLATION, PlatformErrorCodes.IDEMPOTENCY_KEY_REUSED);
        }
        if (!"COMPLETED".equals(stored.state())) {
            throw inProgress();
        }
        return new Outcome<>(json.readValue(stored.result(), type), true);
    }

    private String fingerprint(Object request) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(json.writeValueAsString(request).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException impossible) {
            // Her JDK SHA-256 taşır (java.security.MessageDigest belgesi).
            throw new SystemException(PlatformErrorCodes.UNEXPECTED, impossible);
        }
    }

    private static BusinessException inProgress() {
        return new BusinessException(Reason.CONFLICT, PlatformErrorCodes.IDEMPOTENT_REQUEST_IN_PROGRESS);
    }
}
