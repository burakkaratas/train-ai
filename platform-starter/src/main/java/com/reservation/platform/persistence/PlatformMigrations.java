package com.reservation.platform.persistence;

import org.flywaydb.core.Flyway;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;

/**
 * Platformun kendi migration'ları (ADR-0026), servisin şemasında ama servisinkilerden ayrı bir geçmişle
 * ({@value #HISTORY}). Servisin {@code V1}, {@code V2}... numaralarıyla çakışmaz: platform bir tablo ekleyince dört
 * servis onu bir sonraki açılışta alır, servislerin numaralarına dokunmadan.
 *
 * <p>Spring Boot uygulama açılırken {@code flyway.migrate()} çağırır; bu strateji onun yerine geçer. Önce servisin
 * migration'ları, sonra platformunkiler. Platformun Flyway'i servisinkinin ayarlarını kopyalar: aynı bağlantı (şemanın
 * sahibi), aynı şema, aynı placeholder'lar ve callback'ler; geçmiş tablosu ve migration klasörü farklı, servisin Java
 * göçleri (Spring bean'leri) kopyalanmaz.
 *
 * <p>Tuzak: servisin şeması bu noktada boş değildir (en azından servisin geçmiş tablosu vardır). Flyway, geçmiş tablosu
 * olmayan dolu bir şemaya migration uygulamaz ("Found non-empty schema(s) ... but no schema history table"). Bu yüzden
 * {@code baselineOnMigrate}: geçmiş tablosu açılır ve bir başlangıç satırı yazılır. Başlangıç sürümü {@code 0}:
 * varsayılan {@code 1} olsaydı Flyway platformun {@code V1}'ini "zaten uygulanmış" sayıp atlardı.
 *
 * <p>Sonra, servis partition'lı tablo bildirdiyse, eksik aylık partition'lar açılır ({@link MonthlyPartitions}): ilk
 * istek gelmeden önce yazılacak ayın partition'ı hazırdır.
 */
final class PlatformMigrations implements FlywayMigrationStrategy {

    static final String HISTORY = "platform_schema_history";
    static final String LOCATION = "classpath:com/reservation/platform/persistence/migration";

    private final ObjectProvider<MonthlyPartitions> partitions;

    PlatformMigrations(ObjectProvider<MonthlyPartitions> partitions) {
        this.partitions = partitions;
    }

    @Override
    public void migrate(Flyway flyway) {
        flyway.migrate();
        Flyway.configure(flyway.getConfiguration().getClassLoader())
                .configuration(flyway.getConfiguration())
                .table(HISTORY)
                .locations(LOCATION, PersistenceDefaultsEnvironmentPostProcessor.PLATFORM_CALLBACKS)
                // Servisin Java göçleri (Spring bean'leri, #65) yapılandırmayla kopyalanır; platformun geçmişine
                // girmez.
                .javaMigrations()
                .baselineOnMigrate(true)
                .baselineVersion("0")
                .baselineDescription("platform")
                .load()
                .migrate();
        // ADR-0052: partition'lı tablo varsa içinde bulunulan ay ve ileriki aylar, trafik gelmeden önce.
        partitions.ifAvailable(MonthlyPartitions::ensure);
    }
}
