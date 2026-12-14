package com.ticketing.event.adapter.in.web;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Öğretici amaçlı geçici uç nokta: isteğin hangi tür thread'de işlendiğini gösterir.
 * {@code spring.threads.virtual.enabled=true} açıkken Tomcat her isteği bir sanal thread'de çalıştırır.
 *
 * <p>Gerçek REST API kuralları step-01.12'de (ADR-0011) gelecek.
 */
@RestController
class ThreadInfoController {

    /** İsteği işleyen thread'in özeti. Java {@code record}: değişmez veri taşıyıcı. */
    record ThreadInfo(String name, boolean virtual, String javaVersion) {}

    @GetMapping("/internal/thread-info")
    ThreadInfo threadInfo() {
        Thread current = Thread.currentThread();
        return new ThreadInfo(
                current.toString(), current.isVirtual(), Runtime.version().toString());
    }
}
