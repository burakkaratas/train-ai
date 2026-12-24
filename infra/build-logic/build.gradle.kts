plugins {
    // kotlin-dsl: src/main/kotlin altındaki *.gradle.kts dosyalarını "precompiled script plugin"lere derler.
    // Dosya adı eklenti id'si olur: reservation.java-conventions.gradle.kts -> id("reservation.java-conventions")
    `kotlin-dsl`
}

// ADR-0058: build-logic'in sınıf yolu (eklentiler ve onların geçişlileri) de kilitli; servislerin build'leri bu
// sınıf yoluyla çalışır. Güncelleme: (cd infra/build-logic && ../../booking-service/gradlew dependencies --write-locks).
dependencyLocking {
    lockAllConfigurations()
    lockMode = LockMode.STRICT
}

dependencies {
    // Derleme ve çalışma sınıf yolu ayrı çözülür: stubborn eklentisi Jackson 3.1.5 ister; çalışırken Spring Boot eklentisi
    // onu 3.1.8'e çeker, derlerken çeken olmaz ve açıklı 3.1.5 kalır. BOM ikisine de aynı tabanı koyar.
    // consistentResolution { useRuntimeClasspathVersions() } işe yaramaz: Gradle'ın gömülü Kotlin'ini (kotlin-stdlib
    // strictly 1.9.10) derleme tarafına da dayatır, kotlin-dsl kırılır.
    implementation(platform(libs.jackson.build.logic.bom))
    // Convention plugin'lerin uyguladığı üçüncü taraf eklentiler build-logic'in classpath'inde olmalı.
    // Burada (normal bir build dosyasında) catalog erişimcileri çalışır.
    implementation(libs.spring.boot.gradle.plugin)
    implementation(libs.spotless.gradle.plugin)
    implementation(libs.errorprone.gradle.plugin)
    implementation(libs.dependency.check.gradle.plugin)
    implementation(libs.pitest.gradle.plugin)
    implementation(libs.gatling.gradle.plugin)
    implementation(libs.stubborn.contract.gradle.plugin)
    implementation(libs.avro.compiler)
    implementation(libs.vaadin.flow.gradle.plugin)
}
