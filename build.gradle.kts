// Kök build: kendi kodu yoktur, sadece included build'lerdeki görevleri toplu çalıştırır (ADR-0005).

// Tüm servisleri derleyip test eder.
tasks.register("buildAll") {
    group = "ticketing"
    description = "Tüm bağımsız servislerin build görevini çalıştırır."
    dependsOn(gradle.includedBuilds.map { it.task(":build") })
}

// Tüm servislerin build çıktılarını temizler.
tasks.register("cleanAll") {
    group = "ticketing"
    description = "Tüm bağımsız servislerin build çıktılarını siler."
    dependsOn(gradle.includedBuilds.map { it.task(":clean") })
}

// Tüm servislerin kodunu formatlar (Spotless, ADR-0008). Commit'ten önce çalıştırın.
tasks.register("formatAll") {
    group = "ticketing"
    description = "Tüm bağımsız servislerde spotlessApply çalıştırır."
    dependsOn(gradle.includedBuilds.map { it.task(":spotlessApply") })
}
