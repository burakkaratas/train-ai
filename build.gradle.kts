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
