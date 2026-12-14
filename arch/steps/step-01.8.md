# step-01.8: Convention plugin'ler (`build-logic`)

Karar: [ADR-0007](../adr/0007-ortak-build-mantigi-build-logic-convention-plugin.md)

## Bu adımda ne yaptık?

step-01.7'de beş servisin build dosyasının neredeyse aynı olduğunu gördük. Ortak olan her şeyi
`build-logic` adlı ayrı bir Gradle build'ine, iki **convention plugin**'e taşıdık:

```
build-logic/src/main/kotlin/
├── Catalog.kt                                   library("..."), bundle("...") yardımcıları
├── ticketing.java-conventions.gradle.kts        Java 25, BOM, test suite'leri, Mockito agent, javac argümanları
└── ticketing.spring-boot-service.gradle.kts     java-conventions + Spring Boot, Actuator, bootRun
```

Servis build dosyası artık sadece servise özgü olanı içeriyor:

```kotlin
// event-service/build.gradle.kts (88 satırdan 10 satıra)
plugins {
    id("ticketing.spring-boot-service")
}

dependencies {
    implementation(libs.spring.boot.starter.webmvc)
}
```

Her servis `settings.gradle.kts` dosyasında `build-logic`'i dahil ediyor:

```kotlin
pluginManagement {
    includeBuild("../build-logic")
}
```

Davranış değişmedi: aynı 11 test geçiyor, Mockito hâlâ `-javaagent` ile yükleniyor, her servis yine tek başına
build ediliyor.

## Eski ve yeni

| | Eski (step-01.7) | Yeni (step-01.8) |
|---|---|---|
| Ortak ayarlar | 5 dosyada kopya | `build-logic`'te tek kopya |
| Servis build dosyası | 65-88 satır | 10-12 satır |
| Spring Boot eklentisi | `alias(libs.plugins.spring.boot)` (sürüm `[plugins]`'ten) | Convention plugin'de sürümsüz `id("org.springframework.boot")` |
| Eklentinin sürümü | catalog `[plugins]` | catalog `[libraries]`: `spring-boot-gradle-plugin`, `build-logic`'in bağımlılığı |
| Catalog erişimi | `libs.mockito.core` | Convention plugin içinde `library("mockito-core")` |
| JVM argümanı değiştirmek | 5 dosya | 1 dosya |

## Öğrenilecekler

1. **`buildSrc` değil `build-logic`:** `buildSrc` tek bir build'e aittir. Bizim beş bağımsız build'imiz var, bu yüzden
   her birinde ayrı bir `buildSrc` gerekirdi. `build-logic` ise kendi başına bir build'dir ve `includeBuild` ile istediğiniz kadar
   build'e dahil edilebilir. Gradle 9 en iyi uygulamaları da bunu önerir: *"Favor build-logic Composite Builds"*.

2. **Precompiled script plugin:** `kotlin-dsl` eklentisi, `src/main/kotlin/*.gradle.kts` dosyalarını derlenmiş
   eklentilere çevirir. **Dosya adı eklenti id'sidir:** `ticketing.java-conventions.gradle.kts` dosyası `id("ticketing.java-conventions")` olur.
   İçerik normal bir build dosyası gibi yazılır, ama IDE desteği vardır ve derlenir.

3. **Eklentiler üst üste kurulur:** `ticketing.spring-boot-service` dosyasının ilk satırı `id("ticketing.java-conventions")`.
   İleride platform-starter (kütüphane) yalnızca alttaki katmanı kullanacak.

4. **Catalog erişimcileri neden yok?** Servis build dosyasında `libs.xxx` çalışıyor, convention plugin'de çalışmıyor.
   Plugin derlenirken Gradle onun hangi catalog'a sahip bir projeye uygulanacağını bilemez, o yüzden erişimci üretemez
   ([gradle/gradle#15383](https://github.com/gradle/gradle/issues/15383)). Çözüm, catalog'a isimle erişmek:
   `VersionCatalogsExtension.named("libs").findLibrary("mockito-core")`. `Catalog.kt` bunu tek satıra indiriyor.

5. **Eklenti, bir kütüphanedir:** `id("org.springframework.boot")` aslında `org.springframework.boot:spring-boot-gradle-plugin`
   adlı bir jar'dır. `build-logic`, bu jar'ı `implementation` bağımlılığı olarak alır. Böylece convention plugin onu sürüm
   yazmadan uygulayabilir ve sürüm yine catalog'daki `spring-boot` değerinden gelir. Bu, ADR-0004'teki `[plugins]` kuralını değiştirdi.

6. **İlk build pahalı, sonrası ucuz:**

   ```
   .\gradlew.bat cleanAll buildAll   ->  4 dk 4 sn   (build-logic ilk kez derleniyor)
   .\gradlew.bat buildAll            ->  2 sn        (48 görevin 46'sı UP-TO-DATE)
   ```

## Kendin dene

```powershell
# Bir servisin hangi eklentileri nereden aldığını görün
cd event-service
.\gradlew.bat buildEnvironment

# Ortak ayarı tek yerde değiştirin, beş servise birden yansıdığını görün (kökten)
cd ..
.\gradlew.bat buildAll
```

## Alıştırmalar

Her alıştırmadan sonra değişikliği geri alın (`git checkout -- .`).

1. `build-logic/src/main/kotlin/ticketing.java-conventions.gradle.kts` içinde `library("mockito-core")` ifadesini
   `library("mockito-cor")` yapın, `cd payment-service; .\gradlew.bat help` çalıştırın.
   Hata ne zaman çıkıyor: derlemede mi, yapılandırmada mı? Mesaj hangi dosyayı gösteriyor?
   (Beklenen: `gradle/libs.versions.toml içinde 'mockito-cor' kütüphanesi yok`)
2. `payment-service/build.gradle.kts` dosyasının `plugins {}` bloğuna
   `id("org.springframework.boot") version "4.1.0"` satırını ekleyin. Build kırılıyor mu?
   `.\gradlew.bat buildEnvironment` çıktısında `org.springframework.boot` satırına bakın: `4.1.0 -> 4.2.0` ne demek?
   Bir servisin eklenti sürümünü neden yazmaması gerektiğini ADR-0007'deki "Sonuçlar" bölümüyle karşılaştırın.
3. `payment-service/settings.gradle.kts` içindeki `includeBuild("../build-logic")` satırını yorum satırı yapın ve
   `.\gradlew.bat help` çalıştırın. Gradle eklentiyi hangi kaynaklarda aradı, neden bulamadı?
4. `ticketing.spring-boot-service.gradle.kts` içindeki `-XX:+UseCompactObjectHeaders` argümanının yanına
   `-Xshare:auto` ekleyin. Kaç dosya değiştirdiniz, kaç servis etkilendi? step-01.7'deki 2. alıştırmayla karşılaştırın.

## Sonraki adım

[`step-01.9`](step-01.9.md): Kod stili, Spotless ve Checkstyle (ADR-0008). Bu araçlar convention plugin olarak eklenecek.
