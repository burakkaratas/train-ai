package com.reservation.platform.tracing;

import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.ConfigurableEnvironment;

/**
 * OpenTelemetry enstrümantasyonunu veritabanı anlam sözleşmesinin kararlı adlarına geçirir (ADR-0061):
 * {@code db.system.name}, {@code db.namespace}, {@code db.operation.name}, {@code db.query.text} ve metrik
 * {@code db.client.operation.duration}. Enstrümantasyon 2.x varsayılan olarak eski adları ({@code db.system},
 * {@code db.statement}) yazar; kararlı adlar yalnızca {@code otel.semconv-stability.opt-in=database} ile açılır. HTTP
 * sözleşmesi zaten kararlı, ayar istemez.
 *
 * <p>Ayar sistem özelliğidir ve kütüphane onu sınıf yüklenirken bir kez okur; bu yüzden bir {@code EnvironmentPostProcessor}
 * olarak ilk span'den önce yazılır. Dışarıdan verilmiş sistem özelliği ya da {@code OTEL_SEMCONV_STABILITY_OPT_IN}
 * ortam değişkeni ezilmez.
 */
public final class StableSemanticConventionsInstaller implements EnvironmentPostProcessor {

    static final String PROPERTY = "otel.semconv-stability.opt-in";
    static final String ENVIRONMENT_VARIABLE = "OTEL_SEMCONV_STABILITY_OPT_IN";
    static final String DATABASE = "database";

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        install();
    }

    static void install() {
        if (System.getProperty(PROPERTY) == null && System.getenv(ENVIRONMENT_VARIABLE) == null) {
            System.setProperty(PROPERTY, DATABASE);
        }
    }
}
