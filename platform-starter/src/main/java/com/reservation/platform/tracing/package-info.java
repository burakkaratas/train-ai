/**
 * İzler (ADR-0016, ADR-0061): OpenTelemetry SDK, OTLP ile Collector'a; örnekleme ortam başına, HTTP, JDBC, Redis ve Quartz
 * span'leri OpenTelemetry'nin kütüphane enstrümantasyonuyla, {@code trace.id} MDC'ye bağlam saklayıcısından.
 */
@NullMarked
package com.reservation.platform.tracing;

import org.jspecify.annotations.NullMarked;
