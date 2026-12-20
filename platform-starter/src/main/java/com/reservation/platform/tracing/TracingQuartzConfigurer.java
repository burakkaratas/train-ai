package com.reservation.platform.tracing;

import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.instrumentation.quartz.v2_0.QuartzTelemetry;
import org.quartz.Scheduler;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;

/**
 * Quartz'ın zamanlayıcısına OpenTelemetry'nin iş dinleyicisini takar (ADR-0061): her iş çalışması bir {@code INTERNAL}
 * span, adı işin anahtarı. Bütün tekil bean'ler kurulunca çalışır: zamanlayıcı o anda vardır ama henüz
 * başlamamıştır ({@code SchedulerFactoryBean} bir {@code SmartLifecycle}, işler ondan sonra tetiklenir).
 */
final class TracingQuartzConfigurer implements SmartInitializingSingleton {

    private final OpenTelemetry openTelemetry;
    private final ObjectProvider<Scheduler> schedulers;

    TracingQuartzConfigurer(OpenTelemetry openTelemetry, ObjectProvider<Scheduler> schedulers) {
        this.openTelemetry = openTelemetry;
        this.schedulers = schedulers;
    }

    @Override
    public void afterSingletonsInstantiated() {
        QuartzTelemetry telemetry = QuartzTelemetry.create(openTelemetry);
        schedulers.orderedStream().forEach(telemetry::configure);
    }
}
