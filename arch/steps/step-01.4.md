# step-01.4: Sürüm yönetimi, version catalog ve BOM

Karar: [ADR-0004](../adr/0004-surum-yonetimi-version-catalog-ve-bom.md)

## Bu adımda ne yaptık?

- Depo kökünde ortak bir catalog oluşturduk: `gradle/libs.versions.toml`. Tüm servisler bu dosyayı kullanacak.
- event-service'in `settings.gradle.kts` dosyası catalog'u içe aktarıyor. Depolar da artık burada, merkezi olarak tanımlı.
- `build.gradle.kts` içinde tek bir sabit sürüm kalmadı:

```kotlin
// Önce (step-01.3)
id("org.springframework.boot") version "4.2.0"
implementation(platform(SpringBootPlugin.BOM_COORDINATES))
implementation("org.springframework.boot:spring-boot-starter-webmvc")
testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
testImplementation("org.springframework.boot:spring-boot-resttestclient")

// Şimdi
alias(libs.plugins.spring.boot)
implementation(platform(libs.spring.boot.bom))
implementation(libs.spring.boot.starter.webmvc)
testImplementation(libs.bundles.webmvc.test)
```

## Öğrenilecekler

1. **Catalog'un dört bölümü:** `[versions]` sürüm değişkenleri, `[libraries]` bağımlılıklar,
   `[bundles]` bağımlılık grupları, `[plugins]` eklentiler.
2. **İsimden erişimciye:** `spring-boot-starter-webmvc` adı Kotlin DSL'de `libs.spring.boot.starter.webmvc` olur.
   Bunlar Gradle'ın ürettiği tip güvenli erişimcilerdir.
3. **BOM nedir?** *Bill of Materials*: birlikte test edilmiş sürümlerin listesi. Spring Boot 4.2.0 BOM'u
   yüzlerce kütüphanenin uyumlu sürümünü tanımlar. Biz bu kütüphanelere sürüm yazmayız.
4. **`platform()` ve `enforcedPlatform()` farkı:** İlki sürümleri öneri olarak uygular, ikincisi zorunlu kılar.
5. **Deneyle öğrendiğimiz:** Spring Boot eklentisi tek başına sürüm yönetmez. BOM satırı kaldırılınca build
   `Could not find org.springframework.boot:spring-boot-starter-webmvc:.` hatasıyla kırılır. Sürüm boş kalır.

## Kendin dene

```powershell
cd event-service

# Bir kütüphanenin sürümü nereden geliyor?
.\gradlew.bat dependencyInsight --dependency jackson-databind --configuration runtimeClasspath
#   tools.jackson.core:jackson-databind:3.1.8 (by constraint)   <-- BOM'dan gelen kısıt

# Tüm bağımlılık ağacı
.\gradlew.bat dependencies --configuration runtimeClasspath
```

## Alıştırmalar

1. `build.gradle.kts` içinde `libs.spring.boot.starter.webmvc` yerine `libs.spring.boot.starter.webmv` yazın.
   IDE'nin ve build'in verdiği hataya bakın. String ile yazılmış bir koordinatta bu hata ne zaman fark edilirdi?
2. `build.gradle.kts` dosyasına `repositories { mavenCentral() }` ekleyin ve build alın.
   `FAIL_ON_PROJECT_REPOS` ne dedi? Bu kural neyi engelliyor?
3. `implementation(platform(...))` satırını `implementation(enforcedPlatform(...))` yapın ve şunu çalıştırın:
   ```powershell
   .\gradlew.bat dependencyInsight --dependency spring-core --configuration runtimeClasspath
   ```
   "Selection reasons" bölümünde `By constraint` yanında yeni bir neden belirir: `Forced`.
   Bu, BOM sürümünün artık öneri değil zorunluluk olduğu anlamına gelir.
4. `gradle/libs.versions.toml` dosyasında `spring-boot` sürümünü `4.1.3` yapın ve aynı komutu çalıştırın:
   ```
   4.2.0 ile:  org.springframework:spring-core:7.1.0  (by constraint)
   4.1.3 ile:  org.springframework:spring-core:7.0.11 (by constraint)
   ```
   Tek satır değişti: eklenti, BOM ve Spring Framework sürümü birlikte değişti. Aynı `version.ref`'i kullanmanın faydası bu.
   Bir de `jackson-databind`'a bakın: iki sürümde de `3.1.8`. Her Boot yükseltmesi her kütüphaneyi değiştirmez.
   BOM'un neyi değiştirdiğini görmenin yolu `dependencyInsight`. (Sonra 4.2.0'a geri alın.)

## Sonraki adım

[`step-01.5`](step-01.5.md): Mikroservisler ve bağımsız projeler (ADR-0005)
