package com.reservation.inventory.adapter.in.web;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Öğretici amaçlı geçici uç nokta: isteğin hangi tür thread'de işlendiğini gösterir.
 * {@code spring.threads.virtual.enabled=true} açıkken Tomcat her isteği bir sanal thread'de çalıştırır.
 *
 * <p>Gerçek REST API kuralları step-01.12'de (ADR-0011) gelecek.
 */
@Tag(name = "internal", description = "Teşhis uç noktaları; yalnızca yönetici")
@RestController
// Path-segment versiyonlama (ADR-0011) her yola uygulanır: "/internal/thread-info" yolunda 1. segment
// ("thread-info") sürüm olarak okunamaz. Bu yüzden teşhis uç noktası da sürümlü bir yolda. {version} diğer
// controller'lardaki gibi sınıf düzeyinde: değişkeni Spring'in sürüm çözümleyicisi okur, metot parametresi değil.
@RequestMapping("/api/v{version}/internal")
class ThreadInfoController {

    /** İsteği işleyen thread'in özeti. Java {@code record}: değişmez veri taşıyıcı. */
    record ThreadInfo(String name, boolean virtual, String javaVersion) {}

    @GetMapping(path = "/thread-info", version = "1")
    // Teşhis bilgisi (JVM sürümü, thread adı) sadece yöneticiye (ADR-0014).
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(operationId = "getThreadInfo", summary = "İsteği işleyen thread'in türünü gösterir (sanal mı?)")
    ThreadInfo threadInfo() {
        Thread current = Thread.currentThread();
        return new ThreadInfo(
                current.toString(), current.isVirtual(), Runtime.version().toString());
    }
}
