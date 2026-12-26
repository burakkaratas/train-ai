// Ortak ayarların tamamı (Java 25, test suite'leri, Mockito agent, BOM, Actuator, bootRun, imaj) convention
// plugin'den gelir: infra/build-logic/src/main/kotlin/reservation.spring-boot-service.gradle.kts (ADR-0007).
// Burada sadece bu servise özel olanlar durur.
plugins {
    id("reservation.spring-boot-service")
    // ADR-0096: oturum Redis'te (Spring Session), kendi kullanıcısı ve öneki (reservation.redis.namespace).
    id("reservation.redis")
}

dependencies {
    // Spring Cloud release train BOM'u: Spring Boot 4.2 ile uyumlu sürüm 2026.0 (Paddington).
    implementation(platform(libs.spring.cloud.bom))
    // ADR-0095: /api/** api-gateway'e, oturumdaki kullanıcının token'ıyla (TokenRelay). api-gateway'deki kütüphane.
    implementation(libs.spring.cloud.starter.gateway.server.webmvc)
    // ADR-0096: HTTP oturumu Redis'te; ikinci kopya yapışkan oturum istemez.
    implementation(libs.spring.boot.starter.session.data.redis)
}

// --- Ön yüz (ADR-0095, ADR-0096): web/ pnpm workspace'i bu jar'ın statik dosyalarını üretir. ---
//
// Gradle Node'u indirmez, eklenti yok (com.github.node-gradle.node son sürümü Eylül 2024; Gradle 9'un configuration
// cache'i ve Corepack'le açık sorunları var, #350 #351): pnpm PATH'ten çalışır. Sürüm web/package.json'daki
// packageManager alanından: pnpm 9.7+ o sürümü kendisi indirip çalıştırır; CI'da pnpm/action-setup aynı alanı okur.
//   webInstall  pnpm install --frozen-lockfile (kilit dosyası dışına çıkmaz)
//   webBuild    pnpm run build: apps/customer/dist ve apps/provider/dist (Vite)
//   processResources dist'leri static/ ve static/provider/ altına koyar; SPA geri dönüşü SpaResourceConfiguration'da.
// Yalnızca Java derlemek (compileAll, codeStyle) pnpm'siz çalışır: iki görev processResources'a bağlı.
val webDir = layout.projectDirectory.dir("../web")
val pnpm = if (System.getProperty("os.name").lowercase().contains("windows")) "pnpm.cmd" else "pnpm"
val webSources = webDir.asFileTree.matching {
    exclude("**/node_modules/**", "**/dist/**", "**/playwright-report/**", "**/test-results/**", "**/coverage/**")
}

val webInstall by tasks.registering(Exec::class) {
    group = "web"
    description = "web/ workspace'inin bağımlılıklarını kilit dosyasıyla kurar (pnpm install --frozen-lockfile)."
    workingDir(webDir)
    commandLine(pnpm, "install", "--frozen-lockfile")
    inputs.files(webDir.file("pnpm-lock.yaml"), webDir.file("pnpm-workspace.yaml"), webDir.file(".npmrc"))
        .withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.files(webSources.matching { include("**/package.json") }).withPathSensitivity(PathSensitivity.RELATIVE)
    // pnpm'in kurulum özeti: kilit ve ayarlar değişmediyse görev güncel sayılır.
    outputs.file(webDir.file("node_modules/.modules.yaml"))
}

val webBuild by tasks.registering(Exec::class) {
    group = "web"
    description = "İki uygulamayı derler (pnpm run build): apps/customer/dist, apps/provider/dist."
    dependsOn(webInstall)
    workingDir(webDir)
    commandLine(pnpm, "run", "build")
    inputs.files(webSources).withPathSensitivity(PathSensitivity.RELATIVE)
    outputs.dirs(webDir.dir("apps/customer/dist"), webDir.dir("apps/provider/dist"))
}

tasks.named<ProcessResources>("processResources") {
    dependsOn(webBuild)
    from(webDir.dir("apps/customer/dist")) { into("static") }
    from(webDir.dir("apps/provider/dist")) { into("static/provider") }
}
