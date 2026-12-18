package com.reservation.platform.logging;

import com.reservation.platform.profile.ReservationProfiles;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

/**
 * Log biçiminin varsayılanları (ADR-0018): konsola <b>ECS JSON</b>, bir satır bir olay. Beş projede aynı.
 *
 * <p>Spring Boot'un yerleşik yapılandırılmış loglaması kullanılır ({@code logging.structured.*}); ek kütüphane yok.
 * {@code service.name} Boot tarafından {@code spring.application.name}'den, {@code trace.id} ve {@code span.id}
 * Micrometer Tracing'in MDC değerlerinden doldurulur (ADR-0016).
 *
 * <p><b>{@code dev} profilinde JSON yok</b> (ADR-0045): geliştirici makinesinde {@code bootRun} bu profille çalışır (build-logic)
 * ve Boot'un okunur satır biçimi kullanılır. Varsayılan JSON'dur: container, CI ve üretimde profil unutulsa bile Loki'nin
 * (step-06) ayrıştırabileceği biçim çıkar. Profile yalnızca biçimin <i>seçimi</i> bağlıdır; JSON'un alan adları ve yığın
 * izi ayarları her zaman eklenir. Geliştirici yerelde JSON'u açarsa üretimdekiyle aynı satırı görür.
 *
 * <p>Bu kaynak <b>en düşük önceliğe</b> eklenir: servisin {@code application.yaml}'ı, ortam değişkeni
 * ({@code LOGGING_STRUCTURED_FORMAT_CONSOLE}) ya da komut satırı her zaman üstün gelir. Logging sistemi bu işlemciden
 * sonra kurulur, ayarlar ilk log satırından itibaren geçerlidir.
 */
public final class LoggingDefaultsEnvironmentPostProcessor implements EnvironmentPostProcessor {

    static final String PROPERTY_SOURCE_NAME = "reservationLoggingDefaults";
    static final String CONSOLE_FORMAT = "logging.structured.format.console";

    /** JSON satırının ayarları; biçim seçilmemişse etkisizdir. */
    static Map<String, Object> jsonDefaults() {
        Map<String, Object> defaults = new LinkedHashMap<>();
        // Yığın izi kök nedenden başlar ve kısaltılır: tek bir hata Loki'de binlerce satır ve onlarca KB olmaz.
        defaults.put("logging.structured.json.stack-trace.root", "first");
        defaults.put("logging.structured.json.stack-trace.max-length", "8192");
        // Micrometer Tracing MDC'ye traceId/spanId yazar; ECS'deki adları trace.id/span.id.
        defaults.put("logging.structured.json.rename[traceId]", "trace.id");
        defaults.put("logging.structured.json.rename[spanId]", "span.id");
        return defaults;
    }

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        Map<String, Object> defaults = jsonDefaults();
        if (!ReservationProfiles.isDev(environment)) {
            defaults.put(CONSOLE_FORMAT, "ecs");
        }
        environment.getPropertySources().addLast(new MapPropertySource(PROPERTY_SOURCE_NAME, defaults));
    }
}
