package com.reservation.platform.profile;

import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.error.SystemException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.env.ConfigTreePropertySource;
import org.springframework.core.env.AbstractEnvironment;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.StandardEnvironment;

/**
 * Profilin adını denetler ve sırları bağlanan dosyalardan okur (ADR-0045).
 *
 * <ul>
 *   <li><b>Bilinmeyen profil servisi açmaz.</b> {@code prd} ya da {@code production} yazım hatasıdır; servis sessizce
 *       profilsiz çalışsaydı hata fark edilmezdi. Log satırı: {@code PLT-SYS-0003 [spring.profiles.active, prd]}.
 *   <li><b>Sırlar dosyadan</b> ({@code /run/secrets}, {@value #SECRETS_DIRECTORY} ile değişir): dosyanın adı ayarın adı,
 *       içeriği değeri ({@code /run/secrets/spring.datasource.password}). Konteyner ve Kubernetes sırları böyle bağlar
 *       (Spring Boot'un {@code configtree:}'si). Öncelik: ortam değişkeni, sonra dosya, sonra {@code application.yaml}.
 *       Klasör yoksa (geliştirici makinesi) bir şey eklenmez.
 * </ul>
 */
public final class ProfileEnvironmentPostProcessor implements EnvironmentPostProcessor {

    static final String SECRETS_SOURCE_NAME = "reservationSecrets";
    static final String SECRETS_DIRECTORY = "reservation.secrets.directory";
    static final String DEFAULT_SECRETS_DIRECTORY = "/run/secrets";

    /** Spring'in profil verilmediğindeki varsayılanı ({@code AbstractEnvironment}'te korumalı bir sabit). */
    static final String SPRING_DEFAULT_PROFILE = "default";

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        List<String> active = Arrays.asList(environment.getActiveProfiles());
        // Etkin profil yoksa Spring varsayılan profillere bakar (bootRun: spring.profiles.default=dev).
        String property = active.isEmpty()
                ? AbstractEnvironment.DEFAULT_PROFILES_PROPERTY_NAME
                : AbstractEnvironment.ACTIVE_PROFILES_PROPERTY_NAME;
        List<String> profiles = active.isEmpty() ? Arrays.asList(environment.getDefaultProfiles()) : active;
        for (String profile : profiles) {
            if (!ReservationProfiles.KNOWN.contains(profile) && !isSpringDefault(active, profile)) {
                throw new SystemException(PlatformErrorCodes.CONFIGURATION_INVALID, null, property, profile);
            }
        }
        Path secrets = Path.of(environment.getProperty(SECRETS_DIRECTORY, DEFAULT_SECRETS_DIRECTORY));
        if (Files.isDirectory(secrets)) {
            addSecrets(
                    environment.getPropertySources(),
                    new ConfigTreePropertySource(
                            SECRETS_SOURCE_NAME, secrets, ConfigTreePropertySource.Option.AUTO_TRIM_TRAILING_NEW_LINE));
        }
    }

    /** Profil verilmediğinde Spring'in kendi varsayılanı ({@code default}): profilsiz çalışma, yani {@code prod}. */
    private static boolean isSpringDefault(List<String> active, String profile) {
        return active.isEmpty() && SPRING_DEFAULT_PROFILE.equals(profile);
    }

    private static void addSecrets(MutablePropertySources sources, ConfigTreePropertySource secrets) {
        if (sources.contains(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME)) {
            sources.addAfter(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, secrets);
        } else {
            sources.addLast(secrets);
        }
    }
}
