// Convention plugin: servisin konteyner imajı (ADR-0049), Spring Boot'un bootBuildImage görevi ve Paketo buildpacks ile.
// reservation.spring-boot-service uygular; bütün servisler aynı yoldan, Dockerfile'sız.
//
//   ./gradlew bootBuildImage   -> reservation/<servis>:<sürüm> ve reservation/<servis>:latest (yerel Docker'a)
//
// Buildpack'ler imajı root olmayan kullanıcıyla (cnb) kurar ve çalıştırır; jar'ın katmanlarını (layers.idx) ayrı imaj
// katmanlarına koyar; JVM belleğini konteynerin sınırından hesaplar (memory calculator); SBOM'u imaja yazar.

import org.springframework.boot.gradle.tasks.bundling.BootBuildImage

plugins {
    id("org.springframework.boot")
}

// Çalışma zamanının ve AOT cache eğitim koşusunun ortak JVM bayrakları (--enable-preview ayrı yazılır: ADR-0065).
val runtimeJvmFlags = "-XX:+UseCompactObjectHeaders --enable-native-access=ALL-UNNAMED -XX:ReservedCodeCacheSize=96M"

tasks.named<BootBuildImage>("bootBuildImage") {
    // Sürümler katalogda sabit: builder ve run image her gün yeniden yayımlanır, "latest" aynı kaynaktan başka imaj
    // üretirdi. Run image "tiny": kabuk ve paket yöneticisi yok, saldırı yüzeyi ve Trivy'nin bulacağı paket az.
    builder.set("paketobuildpacks/ubuntu-resolute-builder:${versionOf("paketo-builder")}")
    runImage.set("paketobuildpacks/ubuntu-resolute-run-tiny:${versionOf("paketo-run-image")}")
    imageName.set("reservation/${project.name}:${project.version}")
    tags.set(listOf("reservation/${project.name}:latest"))
    // Liste yazılınca builder'ın kendi seçimi (detect) yerine bu sıra çalışır: önce builder'daki Java grubu, sonra
    // health-checker. Builder'da health-checker yok; olmadan BP_HEALTH_CHECKER_ENABLED sessizce hiçbir şey yapmaz.
    buildpacks.set(
        listOf(
            "urn:cnb:builder:paketo-buildpacks/java",
            "docker.io/paketobuildpacks/health-checker:${versionOf("paketo-health-checker")}",
        ),
    )
    environment.putAll(
        mapOf(
            // Spring Boot 4.2: Paketo'nun Spring Cloud Bindings kütüphanesi açılışı düşürür (4.2 sürüm notları).
            // Bağlamalar (binding) kullanılmıyor; ayarlar ortamdan ve /run/secrets'tan gelir (ADR-0045).
            "BP_SPRING_CLOUD_BINDINGS_DISABLED" to "true",
            // Kabuksuz imajda sağlık denetimi için küçük bir HTTP istemcisi (thc):
            // /layers/paketo-buildpacks_health-checker/thc/bin/thc (compose.apps.yaml).
            "BP_HEALTH_CHECKER_ENABLED" to "true",
            // JVM belleği (ADR-0064): Paketo memory calculator bölgeleri konteynerin bellek sınırından böler; girdileri Kubernetes'te
            // yük altında ölçüldü. Yüklenen sınıf hesaplayıcının saydığından yüzde 14 fazla (metaspace sınıra dayandı: yüzde 20
            // pay), kod önbelleği 240 MB'tan en çok 29 MB kullanıldı. BPE_DEFAULT: ortam aynı adı verirse onunki geçer. Thread
            // sayısı (BPL_JVM_THREAD_COUNT, sanal thread'lerle 50) burada verilemez: Spring Boot buildpack'inin kendi .default
            // dosyası sonraki katmanda ve kazanır; compose.apps.yaml ve Helm global.env verir.
            "BPE_DEFAULT_BPL_JVM_CLASS_ADJUSTMENT" to "120%",
            // bootRun'daki gibi (JEP 519): nesne başlığı 12 bayttan 8 bayta. Pyroscope'un async-profiler'ı yerel kütüphanesini
            // System::load ile yükler (ADR-0063); JEP 472 bunu uyarıyla karşılıyor, ilerde hata: yerel erişim açıkça verilir.
            "BPE_DELIM_JAVA_TOOL_OPTIONS" to " ",
            "BPE_APPEND_JAVA_TOOL_OPTIONS" to "$runtimeJvmFlags --enable-preview",
            // Project Leyden AOT cache (ADR-0067): Spring Boot buildpack'i jar'ı açar (-Djarmode=tools extract), uygulamayı bir
            // kez eğitim koşusunda çalıştırır (-XX:AOTCacheOutput, JEP 514/515) ve cache'i launch katmanına koyar; çalışma
            // zamanında -XX:AOTCache ile yüklenir. Eğitim koşusu "training" profiliyle: altyapı yok, context yenilenince çıkar
            // (platform-starter TrainingDefaultsEnvironmentPostProcessor). TRAINING_RUN_JAVA_TOOL_OPTIONS eğitimdeki JVM'in
            // bütün JAVA_TOOL_OPTIONS'ıdır (yukarıdakiler eklenmez): cache yalnızca aynı bayraklarla yüklenir, başlık biçimi,
            // önizleme, yerel erişim ve GC aynı olmalı. GC ZGC: Helm values'taki (ADR-0066) ile aynı; G1 ile kaydedilen cache'i ZGC
            // "Unable to map shared spaces" diye reddeder (compressed oops farkı). Heap boyutu farklı olabilir (hesaplayıcı).
            "BP_JVM_AOTCACHE_ENABLED" to "true",
            "TRAINING_RUN_JAVA_TOOL_OPTIONS" to
                "$runtimeJvmFlags --enable-preview -XX:+UseZGC -Dspring.profiles.active=training -Dspring.context.exit=onRefresh",
        ),
    )
}
