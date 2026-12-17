package com.reservation.platform.test;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;

/**
 * Sorguları sınayan araçlar her serviste çalışıyor mu (ADR-0025)? Veritabanı olan her serviste tek satırlık bir alt
 * sınıfla çalışır:
 *
 * <pre>{@code
 * class SqlInspectionIT extends AbstractSqlInspectionIT {}
 * }</pre>
 *
 * <ul>
 *   <li>{@link SqlStatements}: Hibernate'in istatistikleri açık; sayı ile kaydedilen SQL aynı.
 *   <li>{@link QueryPlan}: Hibernate'in gönderdiği biçimdeki ({@code ?}) SQL'in planı alınabiliyor.
 *   <li>Platformun JPA varsayılanı: koleksiyon fetch join'i ile sayfalama bellekte yapılmaz, hata verir.
 * </ul>
 *
 * <p>Sorgu, her serviste olan Flyway geçmiş tablosuna: henüz tablosu olmayan serviste de çalışır.
 */
@DataJpaTest
public abstract class AbstractSqlInspectionIT {

    private static final String HISTORY = "flyway_schema_history";

    @Autowired
    protected EntityManager entityManager;

    @Autowired
    protected EntityManagerFactory entityManagerFactory;

    @Value("${reservation.persistence.schema}")
    protected String schema;

    @Test
    void hibernateCollectsStatisticsInTests() {
        assertThat(entityManagerFactory
                        .unwrap(SessionFactory.class)
                        .getStatistics()
                        .isStatisticsEnabled())
                .isTrue();
    }

    @Test
    void countsAndRecordsWhatHibernateSends() {
        String query = "select count(*) from " + HISTORY;
        SqlStatements sql = SqlStatements.recording(entityManagerFactory);

        entityManager.createNativeQuery(query).getSingleResult();

        assertThat(sql.count()).isEqualTo(1);
        assertThat(sql.statements()).containsExactly(query);
    }

    @Test
    void explainsTheGenericPlanOfAParameterizedQuery() {
        QueryPlan plan = QueryPlan.generic(
                schema, "select version from " + HISTORY + " where installed_rank = ? and description <> '?'");

        assertThat(plan.text()).contains(HISTORY).contains("$1").doesNotContain("$2");
    }

    @Test
    void paginationIsNeverAppliedInMemory() {
        assertThat(entityManagerFactory.getProperties())
                .extractingByKey("hibernate.query.fail_on_pagination_over_collection_fetch")
                .hasToString("true");
    }
}
