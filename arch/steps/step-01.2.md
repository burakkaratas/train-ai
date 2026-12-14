# step-01.2: Build aracı, Gradle Kotlin DSL

Karar: [ADR-0002](../adr/0002-build-araci-gradle-kotlin-dsl.md)

## Bu adımda ne yaptık?

`event-service/` klasöründe henüz kodu olmayan, ama build alabilen bir Gradle projesi oluşturduk:

```
event-service/
├── settings.gradle.kts           # build'in kökü, proje adı
├── build.gradle.kts              # build tanımı (şimdilik sadece `java` eklentisi)
├── gradle.properties             # build cache, configuration cache, paralel çalıştırma
├── gradlew / gradlew.bat         # wrapper betikleri: Gradle kurulu olmasa da çalışır
└── gradle/wrapper/
    ├── gradle-wrapper.jar
    └── gradle-wrapper.properties # Gradle sürümü (9.9.4) ve SHA-256 özeti
```

## Öğrenilecekler

1. **Wrapper neden var?** `gradlew` ilk çalıştığında `gradle-wrapper.properties`'teki sürümü indirir.
   Böylece herkes ve CI birebir aynı Gradle sürümünü kullanır. Bilgisayara Gradle kurmanıza gerek yoktur.
2. **`distributionSha256Sum`:** İndirilen Gradle zip'inin özeti doğrulanır. Biri indirme adresini
   değiştirse bile değiştirilmiş dağıtım çalışmaz. Bu, basit ama etkili bir tedarik zinciri önlemidir.
3. **`settings.gradle.kts` ve `build.gradle.kts` farkı:** Settings dosyası build'e *hangi projelerin* dahil
   olduğunu söyler. Build dosyası *bir projenin nasıl* derleneceğini söyler.
4. **Build cache ve configuration cache:** Aynı build'i iki kez çalıştırın ve farkı görün.

## Kendin dene

```powershell
cd event-service
.\gradlew.bat build          # ilk sefer: Gradle indirilir (birkaç dakika)
.\gradlew.bat build          # ikinci sefer: "Configuration cache entry reused", saniyeler sürer
.\gradlew.bat tasks          # mevcut görevler
.\gradlew.bat help --task build
```

Bu projede ölçülen süreler: ilk build **4 dk 3 sn**, ikinci build **7 sn**.

**Alıştırma:** `build.gradle.kts` içinde `java` yerine `jav` yazın. IDE'nin hatayı build'den
önce, yazarken gösterdiğine dikkat edin. Groovy DSL'de bu hata ancak build çalışınca ortaya çıkardı.

## Sonraki adım

[`step-01.3`](step-01.3.md): Java 25 ve Spring Boot 4.2 (ADR-0003)
