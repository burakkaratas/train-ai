// Kök build: kendi kodu yoktur, sadece included build'lerdeki görevleri toplu çalıştırır (ADR-0005).

// Tüm servisleri derleyip test eder.
tasks.register("buildAll") {
    group = "reservation"
    description = "Tüm bağımsız servislerin build görevini çalıştırır."
    dependsOn(gradle.includedBuilds.map { it.task(":build") })
}

// Tüm servislerin build çıktılarını temizler.
tasks.register("cleanAll") {
    group = "reservation"
    description = "Tüm bağımsız servislerin build çıktılarını siler."
    dependsOn(gradle.includedBuilds.map { it.task(":clean") })
}

// Tüm servislerin kodunu formatlar (Spotless, ADR-0008). Commit'ten önce çalıştırın.
tasks.register("formatAll") {
    group = "reservation"
    description = "Tüm bağımsız servislerde spotlessApply çalıştırır."
    dependsOn(gradle.includedBuilds.map { it.task(":spotlessApply") })
}

// Sekiz build'in bütün kaynak kümeleri derlenir (Error Prone, NullAway), test çalışmaz. SonarQube Cloud'un analizi
// (ADR-0055) derlenmiş sınıfları buradan okur: ardından depo kökünde SonarScanner (sonar-project.properties).
tasks.register("compileAll") {
    group = "reservation"
    description = "Tüm bağımsız build'lerde compileAll çalıştırır."
    dependsOn(gradle.includedBuilds.map { it.task(":compileAll") })
}

// Tüm servislerin bağımlılıklarını bilinen açıklara karşı tarar (OWASP dependency-check, ADR-0021).
// Sekiz build aynı NVD veritabanını (~/.gradle/dependency-check-data) kullanır; bir proje kırılsa da diğerleri
// taransın diye --continue ile çalıştırın: ./gradlew --continue dependencyCheckAll
tasks.register("dependencyCheckAll") {
    group = "reservation"
    description = "Tüm bağımsız servislerde dependencyCheckAnalyze çalıştırır."
    dependsOn(gradle.includedBuilds.map { it.task(":dependencyCheckAnalyze") })
}

// Bütün build'lerin kilit dosyalarını yeniler (ADR-0058): ./gradlew lockAll
// Katalog ortak; bir sürüm değişikliği on iki kilidi birden değiştirir. Her build kendi dizininde, kendi wrapper'ıyla
// çalışır, Dependabot'un yaptığı gibi. Included build üzerinden (it.task(":dependencies")) kilit aynı yazılır ama başlık
// satırı değişir (":dependencies" yerine ":booking-service:dependencies"): on iki dosyada gereksiz diff.
val lockedBuilds = listOf(
    "api-gateway", "inventory-service", "booking-service", "payment-service", "notification-service", "saga-service",
    "reporting-service", "backoffice-service",
    "platform-starter", "infra/architecture-rules", "infra/load-tests",
)
// Wrapper kabuk betiği yerine doğrudan wrapper'ın jar'ı (gradlew betiğinin yaptığı): kabuğa bağımlılık yok, Windows'ta da aynı.
val javaExe = File(System.getProperty("java.home"), "bin/java").path
val gradlew = listOf(javaExe, "-cp", "gradle/wrapper/gradle-wrapper.jar", "org.gradle.wrapper.GradleWrapperMain")
val writeLocks = lockedBuilds.map { dir ->
    tasks.register<Exec>("writeLocks-${dir.substringAfterLast('/')}") {
        workingDir = file(dir)
        commandLine(gradlew + listOf("dependencies", "--write-locks", "-q"))
    }
}
// build-logic'in kendi wrapper'ı yok: bir servisinkiyle, -p ile.
val writeBuildLogicLocks = tasks.register<Exec>("writeLocks-build-logic") {
    workingDir = file("booking-service")
    commandLine(gradlew + listOf("-p", "../infra/build-logic", "dependencies", "--write-locks", "-q"))
}
tasks.register("lockAll") {
    group = "reservation"
    description = "Tüm bağımsız build'lerde dependencies --write-locks çalıştırır; on kilit dosyası yenilenir."
    dependsOn(writeLocks, writeBuildLogicLocks)
}
