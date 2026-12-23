package com.reservation.platform.aot;

import com.reservation.platform.profile.ReservationProfiles;
import java.util.Map;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

/**
 * AOT cache eğitim koşusunun ayarları (ADR-0067). İmaj alınırken Spring Boot buildpack'i uygulamayı bir kez
 * {@code training} profiliyle açar ({@code -XX:AOTCacheOutput}, {@code -Dspring.context.exit=onRefresh}): Spring context
 * yenilenene kadar yüklenen, bağlanan ve ilklenen sınıflar cache'e yazılır, JVM çıkar. Build konteynerinde PostgreSQL,
 * ClickHouse, Redis, Keycloak ve Collector yoktur; bu kaynak açılışta onlara <b>bağlanan</b> her şeyi kapatır, sınıfların yüklenmesine
 * dokunmaz: Hibernate, Hikari, Lettuce, Quartz ve Security yine kurulur, yalnızca bağlantı açılmaz.
 *
 * <ul>
 *   <li>Flyway kapalı: göç veritabanı ister. Flyway'in sınıfları cache'e girmez; göç çalışma zamanında eskisi gibi.
 *   <li>ClickHouse göçleri kapalı (ADR-0080): çalıştırıcı açılışta şemanın sahibiyle bağlanır. Okuyucu havuzu
 *       ({@code reporting_ro}) zaten ilk bağlantıda açılır.
 *   <li>Hikari havuzu ilk bağlantıyı denemez ({@code initialization-fail-timeout=-1}); Hibernate sürücüden metadata
 *       okumaz ve şemayı denetlemez: veritabanı türü açıkça PostgreSQL ({@code spring.jpa.database}; lehçe ondan türer,
 *       açıkça yazılırsa Hibernate 7 uyarır), {@code ddl-auto=none}. Spring Boot {@code spring.jpa.database} verilmezse
 *       türü anlamak için bağlantı açardı.
 *   <li>Quartz bellekte ve başlatılmaz: JDBC JobStore işleri ve tetikleri kaydederken tablolara yazar. Cluster ayarları
 *       ({@code isClustered}, delegate) eğitimde hiç eklenmez ({@code SchedulingDefaultsEnvironmentPostProcessor}):
 *       {@code RAMJobStore} onları tanımaz, açılış düşer.
 *   <li>Isınma (ADR-0051) kapalı: token ve readiness isteği atar; context yenilenince JVM zaten çıkar.
 * </ul>
 *
 * <p>Kaynak <b>en yüksek önceliğe</b> konur: eğitim koşusunda ne ortam değişkeni ne {@code application.yaml} bir altyapı
 * bağlantısı açtırabilir. Öbür varsayılanlar (log biçimi, actuator uçları, belge) profilsiz çalışmadaki gibidir; eğitimde
 * yüklenen sınıf kümesi çalışma zamanındakine olabildiğince yakın kalır.
 */
public final class TrainingDefaultsEnvironmentPostProcessor implements EnvironmentPostProcessor {

    static final String PROPERTY_SOURCE_NAME = "reservationTrainingDefaults";

    static final Map<String, Object> DEFAULTS = Map.ofEntries(
            Map.entry("spring.flyway.enabled", false),
            Map.entry("reservation.clickhouse.migrations.enabled", false),
            Map.entry("spring.datasource.hikari.initialization-fail-timeout", -1),
            Map.entry("spring.jpa.database", "postgresql"),
            Map.entry("spring.jpa.hibernate.ddl-auto", "none"),
            Map.entry("spring.jpa.properties.hibernate.boot.allow_jdbc_metadata_access", false),
            Map.entry("spring.quartz.job-store-type", "memory"),
            Map.entry("spring.quartz.auto-startup", false),
            Map.entry("reservation.warmup.enabled", false));

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        if (!ReservationProfiles.isTraining(environment)) {
            return;
        }
        environment.getPropertySources().addFirst(new MapPropertySource(PROPERTY_SOURCE_NAME, DEFAULTS));
    }
}
