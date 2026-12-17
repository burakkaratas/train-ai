package com.reservation.platform.test;

import jakarta.persistence.EntityManagerFactory;
import java.util.List;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;

/**
 * Bir işlemin veritabanına kaç SQL gönderdiği (ADR-0025). N+1 sorununu yakalar: bir listeyi okumak tek sorgu olmalı,
 * listedeki her satır için ayrı bir sorgu değil. Sorgu sayısı sayfa boyutuyla artıyorsa test kırılır.
 *
 * <pre>{@code
 * SqlStatements sql = SqlStatements.recording(entityManagerFactory);
 * repository.findAfter(null, 20, viewer);
 * assertThat(sql.count()).as("%s", sql.statements()).isEqualTo(1);
 * }</pre>
 *
 * <p>Sayı Hibernate'in kendi istatistiğidir ({@link Statistics#getPrepareStatementCount()}); hangi SQL'lerin gittiği
 * {@link RecordingStatementInspector}'ın kaydıdır. İkisi de yalnızca Hibernate'ten geçen SQL'i görür: {@code JdbcClient}
 * ile ya da Flyway'in yazdığı SQL sayılmaz.
 *
 * <p>Tuzak: Hibernate değişiklikleri işlem biterken yazar. Bir {@code @DataJpaTest} sonunda geri alınır; yazma SQL'ini
 * saymak için önce {@code flush()} gerekir.
 */
public final class SqlStatements {

    private final Statistics statistics;

    private SqlStatements(Statistics statistics) {
        this.statistics = statistics;
    }

    /** Sayacı ve kaydı sıfırlar: bundan sonra gönderilen SQL sayılır. */
    public static SqlStatements recording(EntityManagerFactory entityManagerFactory) {
        Statistics statistics =
                entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        if (!statistics.isStatisticsEnabled()) {
            throw new IllegalStateException(
                    "Hibernate istatistikleri kapalı: hibernate.generate_statistics testlerde platform-starter'dan gelir");
        }
        statistics.clear();
        RecordingStatementInspector.clear();
        return new SqlStatements(statistics);
    }

    /** {@link #recording} çağrısından beri hazırlanan (prepared) SQL sayısı. */
    public long count() {
        return statistics.getPrepareStatementCount();
    }

    /** {@link #recording} çağrısından beri gönderilen SQL'ler, sırasıyla. Parametreler {@code ?} olarak kalır. */
    public List<String> statements() {
        return RecordingStatementInspector.recorded();
    }

    /** Tek bir SQL gönderildiyse o; yoksa test, gönderilenleri listeleyerek kırılır. */
    public String single() {
        List<String> statements = statements();
        if (statements.size() != 1) {
            throw new AssertionError("tek bir SQL beklendi, gönderilen: " + statements);
        }
        return statements.getFirst();
    }
}
