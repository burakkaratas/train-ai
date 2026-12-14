// Kotlin DSL: derleme zamanında tip kontrolü yapılır, IDE otomatik tamamlama sunar (bkz. ADR-0002).
plugins {
    java
}

group = "com.ticketing"
version = "0.0.1-SNAPSHOT"

repositories {
    mavenCentral()
}

// Java sürümü (toolchain), Spring Boot ve bağımlılıklar sonraki adımlarda eklenecek:
//   step-01.3 -> Java 25 + Spring Boot 4 (ADR-0003)
//   step-01.4 -> version catalog ile sürüm yönetimi (ADR-0004)
