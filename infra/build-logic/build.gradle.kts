plugins {
    // kotlin-dsl: src/main/kotlin altındaki *.gradle.kts dosyalarını "precompiled script plugin"lere derler.
    // Dosya adı eklenti id'si olur: reservation.java-conventions.gradle.kts -> id("reservation.java-conventions")
    `kotlin-dsl`
}

dependencies {
    // Convention plugin'lerin uyguladığı üçüncü taraf eklentiler build-logic'in classpath'inde olmalı.
    // Burada (normal bir build dosyasında) catalog erişimcileri çalışır.
    implementation(libs.spring.boot.gradle.plugin)
    implementation(libs.spotless.gradle.plugin)
    implementation(libs.errorprone.gradle.plugin)
    implementation(libs.dependency.check.gradle.plugin)
    implementation(libs.pitest.gradle.plugin)
    implementation(libs.gatling.gradle.plugin)
    implementation(libs.stubborn.contract.gradle.plugin)
}
