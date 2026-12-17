package com.reservation.platform.test;

import java.io.Serial;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.hibernate.resource.jdbc.spi.StatementInspector;

/**
 * Hibernate'in veritabanına gönderdiği her SQL'i, gönderilmeden hemen önce kaydeder (ADR-0025). Testlerde
 * {@link ReservationPostgresContextCustomizerFactory} onu Hibernate'e verir
 * ({@code hibernate.session_factory.statement_inspector}); okumak için {@link SqlStatements}.
 *
 * <p>Hibernate sınıfı adından kendisi oluşturur; kayıt bu yüzden statiktir ve JVM'deki tüm testler için tektir.
 * Entegrasyon testleri sırayla çalışır, testler birbirinin kaydını görmez. Sunucu thread'inde çalışan SQL de (HTTP
 * isteği) kaydedilir.
 */
public final class RecordingStatementInspector implements StatementInspector {

    /** StatementInspector Serializable'dır (Hibernate oturumu serileştirebilir); kaydın kendisi statik, serileşmez. */
    @Serial
    private static final long serialVersionUID = 1L;

    private static final List<String> RECORDED = new CopyOnWriteArrayList<>();

    /** SQL değiştirilmez, yalnızca kaydedilir. */
    @Override
    public String inspect(String sql) {
        RECORDED.add(sql);
        return sql;
    }

    static void clear() {
        RECORDED.clear();
    }

    static List<String> recorded() {
        return List.copyOf(RECORDED);
    }
}
