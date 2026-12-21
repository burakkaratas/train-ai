package com.reservation.platform.tracing;

import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.baggage.propagation.W3CBaggagePropagator;
import io.opentelemetry.api.trace.propagation.W3CTraceContextPropagator;
import io.opentelemetry.context.propagation.ContextPropagators;
import io.opentelemetry.context.propagation.TextMapPropagator;
import io.opentelemetry.exporter.otlp.http.trace.OtlpHttpSpanExporter;
import io.opentelemetry.instrumentation.spring.web.v3_1.SpringWebTelemetry;
import io.opentelemetry.instrumentation.spring.webmvc.v6_0.SpringWebMvcTelemetry;
import io.opentelemetry.sdk.resources.Resource;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.SdkTracerProviderBuilder;
import io.opentelemetry.sdk.trace.SpanProcessor;
import io.opentelemetry.sdk.trace.export.BatchSpanProcessor;
import jakarta.servlet.Filter;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.opentelemetry.autoconfigure.ConditionalOnEnabledOpenTelemetry;
import org.springframework.boot.opentelemetry.autoconfigure.OpenTelemetrySdkAutoConfiguration;
import org.springframework.boot.restclient.RestClientCustomizer;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.env.Environment;

/**
 * İzler, OpenTelemetry SDK ile (ADR-0061): Spring Boot'un {@code spring-boot-opentelemetry} modülü {@code OpenTelemetry}
 * bean'ini ve kaynak özniteliklerini ({@code service.name}, {@code service.namespace},
 * {@code deployment.environment.name}) kurar; iz üreten her şey buradan gelir. Micrometer yok: Boot'un
 * Observation/Micrometer Tracing katmanı build'de dışlanır, enstrümantasyon OpenTelemetry'nin kendi kütüphaneleridir.
 *
 * <ul>
 *   <li><b>Yayılım:</b> W3C {@code traceparent} ve {@code baggage}. Gateway'in başlattığı iz servislerde sürer.
 *   <li><b>Örnekleme ve filtre:</b> {@link ReservationSampler}; oran {@code management.tracing.sampling.probability}
 *       (ortam başına, {@link TracingDefaultsEnvironmentPostProcessor}).
 *   <li><b>Dışa aktarım:</b> OTLP/HTTP ile Collector'a, toplu ({@link BatchSpanProcessor}). Adres
 *       {@code management.opentelemetry.tracing.export.otlp.endpoint}; Boot onu {@code OTEL_EXPORTER_OTLP_ENDPOINT}'ten
 *       {@code /v1/traces} ekleyerek üretir (compose, Helm). Adres yoksa exporter kurulmaz: izler yine üretilir
 *       (traceId loglarda ve hata yanıtında), dışarı gitmez. Testin bellek işlemcisi gibi ek {@link SpanProcessor}
 *       bean'leri de bağlanır. Hiç işlemci yoksa ({@link TraceIdOnlySpanProcessor}) eklenir: SDK işlemcisiz sağlayıcıyı
 *       noop tracer'a çevirir ve span'ler geçersiz kimlikle açılırdı; traceId hata yanıtından ve logdan kaybolurdu.
 *   <li><b>Sunucu span'i:</b> Spring MVC filtresi, erişim satırından önce ({@code Ordered.HIGHEST_PRECEDENCE + 1}):
 *       erişim satırı {@code trace.id}'yi görür. Span adı yönlendirme kalıbıdır ({@code GET /api/v1/events/{id}}).
 *   <li><b>İstemci span'i:</b> Boot'un {@code RestClient.Builder}'ına bir interceptor; HTTP Interface istemcileri ve
 *       gateway'in vekili onu kullanır. Başlığa {@code traceparent} yazılır.
 *   <li><b>Veri katmanı:</b> sınıf yolunda olana göre JDBC ({@link TracingDataSourceBeanPostProcessor}), Lettuce ve
 *       Quartz; her biri kendi iç yapılandırmasında.
 * </ul>
 *
 * <p>{@code trace.id} ve {@code span.id} MDC'ye {@link TraceMdcContextStorage} ile girer ({@link TraceMdcContextStorageInstaller}, bean değil).
 */
@AutoConfiguration(after = OpenTelemetrySdkAutoConfiguration.class)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnEnabledOpenTelemetry
public final class ReservationTracingAutoConfiguration {

    static final String SAMPLING = "management.tracing.sampling.probability";
    static final String TRACES_ENDPOINT = "management.opentelemetry.tracing.export.otlp.endpoint";
    static final String COMMON_ENDPOINT = "management.opentelemetry.otlp.endpoint";
    static final String ACTUATOR_BASE_PATH = "management.endpoints.web.base-path";
    static final double DEFAULT_SAMPLING = 0.1;

    @Bean
    @ConditionalOnMissingBean
    ContextPropagators reservationContextPropagators() {
        return ContextPropagators.create(TextMapPropagator.composite(
                W3CTraceContextPropagator.getInstance(), W3CBaggagePropagator.getInstance()));
    }

    @Bean
    @ConditionalOnMissingBean
    SdkTracerProvider reservationTracerProvider(
            Resource resource, Environment environment, ObjectProvider<SpanProcessor> processors) {
        SdkTracerProviderBuilder builder = SdkTracerProvider.builder()
                .setResource(resource)
                .setSampler(new ReservationSampler(
                        environment.getProperty(SAMPLING, Double.class, DEFAULT_SAMPLING),
                        environment.getProperty(ACTUATOR_BASE_PATH, "/actuator")));
        String endpoint = tracesEndpoint(environment);
        if (endpoint != null) {
            builder.addSpanProcessor(BatchSpanProcessor.builder(OtlpHttpSpanExporter.builder()
                            .setEndpoint(endpoint)
                            .setCompression("gzip")
                            .build())
                    .build());
        }
        List<SpanProcessor> extra = processors.orderedStream().toList();
        extra.forEach(builder::addSpanProcessor);
        if (endpoint == null && extra.isEmpty()) {
            builder.addSpanProcessor(new TraceIdOnlySpanProcessor());
        }
        return builder.build();
    }

    /** İzin adresi: izin kendi ayarı, yoksa ortak OTLP adresine {@code /v1/traces} eklenir; ikisi de yoksa yok. */
    static @Nullable String tracesEndpoint(Environment environment) {
        String traces = environment.getProperty(TRACES_ENDPOINT);
        if (traces != null && !traces.isBlank()) {
            return traces;
        }
        String common = environment.getProperty(COMMON_ENDPOINT);
        if (common == null || common.isBlank()) {
            return null;
        }
        return common.endsWith("/") ? common + "v1/traces" : common + "/v1/traces";
    }

    @Bean
    FilterRegistrationBean<Filter> reservationTracingFilter(OpenTelemetry openTelemetry) {
        var registration = new FilterRegistrationBean<>(
                SpringWebMvcTelemetry.create(openTelemetry).createServletFilter());
        registration.setName("reservationTracingFilter");
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 1);
        return registration;
    }

    /** RouterFunction rotaları ({@link RouterFunctionRouteFilter}): izleme filtresinin içinde, zincirin en sonunda. */
    @Bean
    FilterRegistrationBean<RouterFunctionRouteFilter> reservationRouterFunctionRouteFilter() {
        var registration = new FilterRegistrationBean<>(new RouterFunctionRouteFilter());
        registration.setName("reservationRouterFunctionRouteFilter");
        registration.setOrder(Ordered.LOWEST_PRECEDENCE);
        return registration;
    }

    @Bean
    RestClientCustomizer reservationTracingRestClientCustomizer(OpenTelemetry openTelemetry) {
        return builder -> builder.requestInterceptor(
                SpringWebTelemetry.create(openTelemetry).createInterceptor());
    }

    /** Veritabanı olan serviste: her sorgu bir span. */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(
            name = {"javax.sql.DataSource", "io.opentelemetry.instrumentation.jdbc.datasource.JdbcTelemetry"})
    static final class Jdbc {

        @Bean
        static TracingDataSourceBeanPostProcessor reservationTracingDataSourceBeanPostProcessor(
                ObjectProvider<OpenTelemetry> openTelemetry) {
            return new TracingDataSourceBeanPostProcessor(openTelemetry);
        }
    }

    /** Redis olan serviste: her komut bir span (Lettuce'un kendi izleme kancası). */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(
            name = {
                "io.lettuce.core.resource.ClientResources",
                "io.opentelemetry.instrumentation.lettuce.v5_1.LettuceTelemetry",
                "org.springframework.boot.data.redis.autoconfigure.ClientResourcesBuilderCustomizer"
            })
    static final class Lettuce {

        @Bean
        org.springframework.boot.data.redis.autoconfigure.ClientResourcesBuilderCustomizer
                reservationTracingClientResourcesCustomizer(OpenTelemetry openTelemetry) {
            return builder ->
                    builder.tracing(io.opentelemetry.instrumentation.lettuce.v5_1.LettuceTelemetry.create(openTelemetry)
                            .createTracing());
        }
    }

    /**
     * Kafka olan serviste (ADR-0072): her yayın bir üretici span'i, izin bağlamı mesajın başlığında ({@code traceparent});
     * dinleyicinin işi tüketici span'i, yayınlayan isteğin izine bağlı. Böylece rezervasyon isteğinden bildirim
     * e-postasına tek iz.
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(
            name = {
                "org.springframework.kafka.core.KafkaTemplate",
                "io.opentelemetry.instrumentation.kafkaclients.v2_6.KafkaTelemetry",
                "io.opentelemetry.instrumentation.spring.kafka.v2_7.SpringKafkaTelemetry"
            })
    static final class Kafka {

        @Bean
        org.springframework.boot.kafka.autoconfigure.DefaultKafkaProducerFactoryCustomizer
                reservationTracingKafkaProducerFactoryCustomizer(OpenTelemetry openTelemetry) {
            var telemetry = io.opentelemetry.instrumentation.kafkaclients.v2_6.KafkaTelemetry.create(openTelemetry);
            return factory -> factory.addPostProcessor(telemetry::wrap);
        }

        @Bean
        org.springframework.kafka.listener.RecordInterceptor<Object, Object> reservationTracingKafkaRecordInterceptor(
                OpenTelemetry openTelemetry) {
            return io.opentelemetry.instrumentation.spring.kafka.v2_7.SpringKafkaTelemetry.create(openTelemetry)
                    .createRecordInterceptor();
        }
    }

    /** Quartz olan serviste: her işin çalışması bir iz (ADR-0044); işin sorguları onun çocuğu. */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(name = {"org.quartz.Scheduler", "io.opentelemetry.instrumentation.quartz.v2_0.QuartzTelemetry"})
    static final class Quartz {

        @Bean
        TracingQuartzConfigurer reservationTracingQuartzConfigurer(
                OpenTelemetry openTelemetry, ObjectProvider<org.quartz.Scheduler> schedulers) {
            return new TracingQuartzConfigurer(openTelemetry, schedulers);
        }
    }
}
