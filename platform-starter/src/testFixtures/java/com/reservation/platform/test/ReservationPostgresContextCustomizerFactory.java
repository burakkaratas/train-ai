package com.reservation.platform.test;

import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.test.context.ContextConfigurationAttributes;
import org.springframework.test.context.ContextCustomizer;
import org.springframework.test.context.ContextCustomizerFactory;
import org.springframework.test.context.MergedContextConfiguration;

/**
 * Veritabanı kullanan servisin her Spring testini {@link ReservationPostgres}'e bağlar (ADR-0022). Servis testleri hiçbir
 * şey yazmaz: {@code META-INF/spring.factories} ile Spring TestContext her test bağlamı için bunu çağırır.
 *
 * <p>Ölçüt servisin kendi ayarı: ortamda {@code reservation.persistence.schema} varsa container başlatılır ve bağlantı
 * adresi en yüksek öncelikle oraya çevrilir; kullanıcı ve şema yine platform-starter'ın varsayılanlarından gelir
 * (uygulamanın ve Flyway'in rolleri, ADR-0023). Ayar yoksa (gateway, platform-starter'ın kendi testleri) hiçbir şey yapılmaz, container da
 * başlamaz.
 *
 * <p>Dilim testleri ({@code @DataJpaTest}) de aynı container'a bağlanır: Boot'un onu gömülü bir veritabanıyla
 * değiştirmesi kapatılır ({@code spring.test.database.replace=none}).
 *
 * <p>Her testte Hibernate'in istatistikleri açıktır ve gönderdiği SQL kaydedilir: bir işlemin kaç SQL çalıştırdığı
 * {@link SqlStatements} ile, planı {@link QueryPlan} ile sınanır (ADR-0025). Üretimde ikisi de kapalıdır.
 *
 * <p>Ortam, Spring Boot testlerinde {@code application.yaml} okunduktan sonra, bean'ler oluşmadan önce bu noktaya
 * gelir: ayarın kendisine bakılabilir.
 */
public final class ReservationPostgresContextCustomizerFactory implements ContextCustomizerFactory {

    static final String SCHEMA = "reservation.persistence.schema";
    static final String PROPERTY_SOURCE_NAME = "reservationPostgresTestcontainer";

    @Override
    public @Nullable ContextCustomizer createContextCustomizer(
            Class<?> testClass, List<ContextConfigurationAttributes> configAttributes) {
        return new Customizer();
    }

    /** Durumsuz: her test bağlamında eşit sayılır, Spring'in bağlam önbelleği bozulmaz. */
    private static final class Customizer implements ContextCustomizer {

        @Override
        public void customizeContext(ConfigurableApplicationContext context, MergedContextConfiguration mergedConfig) {
            var environment = context.getEnvironment();
            String schema = environment.getProperty(SCHEMA);
            if (schema == null) {
                return;
            }
            environment
                    .getPropertySources()
                    .addFirst(new MapPropertySource(
                            PROPERTY_SOURCE_NAME,
                            Map.of(
                                    "spring.datasource.url", ReservationPostgres.jdbcUrl(),
                                    "spring.datasource.password", ReservationPostgres.password(schema),
                                    "spring.flyway.password", ReservationPostgres.ownerPassword(schema),
                                    // @DataJpaTest, DataSource'u gömülü bir veritabanıyla değiştirmesin:
                                    // aynı PostgreSQL, aynı roller, aynı migration'lar (ADR-0024).
                                    "spring.test.database.replace", "none",
                                    // Spring her test bağlamını önbellekte açık tutar; Hikari'nin varsayılan havuzu
                                    // (10 bağlantı, hepsi boşta bekler) bağlam sayısıyla çarpılınca PostgreSQL'in
                                    // 100 bağlantı sınırını aşıyordu ("remaining connection slots are reserved").
                                    "spring.datasource.hikari.maximum-pool-size", "4",
                                    "spring.datasource.hikari.minimum-idle", "1",
                                    // SQL sayacı (SqlStatements, ADR-0025): Hibernate'in istatistikleri ve gönderdiği
                                    // SQL'in kaydı. İstatistiklerin oturum başına log özeti kapalı: sayı testte okunur.
                                    "spring.jpa.properties.hibernate.generate_statistics", "true",
                                    "spring.jpa.properties.hibernate.session.events.log", "false",
                                    "spring.jpa.properties.hibernate.session_factory.statement_inspector",
                                            RecordingStatementInspector.class.getName())));
        }

        @Override
        public boolean equals(@Nullable Object other) {
            return other instanceof Customizer;
        }

        @Override
        public int hashCode() {
            return Customizer.class.hashCode();
        }
    }
}
