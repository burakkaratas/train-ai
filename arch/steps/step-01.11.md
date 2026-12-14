# step-01.11: Hexagonal paket yapısı ve ArchUnit

Karar: [ADR-0010](../adr/0010-hexagonal-paket-yapisi-ve-archunit.md)

## Bu adımda ne yaptık?

1. **Hexagonal paket yapısı.** event-service artık şöyle (diğer servisler iş mantığı geldikçe aynı yapıyı alacak):

   ```
   com.ticketing.event
   ├── EventServiceApplication
   ├── domain/                       iş kuralları (Spring yok)
   ├── application/
   │   ├── port/in/                  use case arayüzleri
   │   ├── port/out/                 dış dünyadan ihtiyaçlar (arayüz)
   │   └── service/                  use case gerçekleştirimleri
   └── adapter/
       ├── in/web/ThreadInfoController   (eskiden: system/)
       └── out/                      port/out gerçekleştirimleri (step-02'de persistence)
   ```

   Boş katmanların her birinde, o katmanın görevini anlatan `@NullMarked` bir `package-info.java` var.

2. **Yeni bağımsız build: `architecture-rules`.** Kurallar burada bir kez yazıldı (`TicketingArchitectureRules`, 6 kural).
   Beş servis onu kullanıyor:

   ```kotlin
   // her servisin settings.gradle.kts dosyası
   includeBuild("../architecture-rules")

   // build-logic: ticketing.spring-boot-service
   testImplementation(library("architecture-rules"))   // com.ticketing:architecture-rules, sürüm yok
   ```

3. **Her serviste 5 satırlık bir test:**

   ```java
   @AnalyzeClasses(packagesOf = EventServiceApplication.class, importOptions = ImportOption.DoNotIncludeTests.class)
   class ArchitectureTest {
       @ArchTest
       static final ArchTests TICKETING = ArchTests.in(TicketingArchitectureRules.class);
   }
   ```

İlk çalıştırmada kurallar gerçek bir ihlal buldu:

```
Rule 'classes that are annotated with @RestController should reside in a package '..adapter.in.web..',
because HTTP, dış dünyadan gelen bir adapter'dır (ADR-0010)' was violated (1 times):
Class <com.ticketing.event.system.ThreadInfoController> does not reside in a package '..adapter.in.web..'
```

`ThreadInfoController` (ve testleri) `adapter.in.web` paketine taşındı.

## Eski ve yeni

| | Eski (step-01.10) | Yeni (step-01.11) |
|---|---|---|
| Paket yapısı | `com.ticketing.event.system` | Hexagonal: `domain`, `application.port.in/out`, `adapter.in/out` |
| Domain'e Spring importu | Serbest | `DOMAIN_IS_FRAMEWORK_FREE` build'i kırar |
| `package-info.java` olmayan paket | NullAway sessizce atlar (ADR-0009) | `CODE_IS_NULL_MARKED` build'i kırar |
| `@Autowired` alan | Serbest | `NO_FIELD_INJECTION` build'i kırar |
| Kuralların yeri | — | `architecture-rules` (bir kez, beş servis kullanır) |
| `buildAll` | 5 servis | 5 servis + `architecture-rules` |

## Öğrenilecekler

1. **Ports & adapters:** Uygulama dış dünyayı **arayüzlerle** (port) tanır. `port/in`: dışarıdan içeriye (ör. `CreateEventUseCase`).
   `port/out`: içeriden dışarıya (ör. `LoadEventPort`). Gerçekleştirimler adapter'lardadır. step-02'de veritabanı geldiğinde
   `port/out`'u bir JPA adapter'ı gerçekleştirecek, uygulama kodu ise JPA'yı hiç görmeyecek. Bu, **bağımlılığın tersine çevrilmesidir** (DIP).

2. **Composite build ile kütüphane paylaşımı (dependency substitution):** `com.ticketing:architecture-rules` hiçbir Maven deposunda yok.
   `includeBuild("../architecture-rules")` satırı sayesinde Gradle, bu koordinatı (`group` + `rootProject.name`) tanıyor ve
   kütüphaneyi kaynak koddan derliyor. step-01.8'deki `build-logic` eklentiler için `pluginManagement { includeBuild }` kullanıyordu;
   burada normal bir bağımlılık için `includeBuild` kullanıyoruz. Catalog'da sürüm de yazmıyoruz.

3. **ArchUnit'in boş kural koruması:** Bir kural hiçbir sınıfı denetlemezse ArchUnit onu **hata** sayar (`failOnEmptyShould`).
   İlk denemede `NO_FIELD_INJECTION` dört serviste bu yüzden kırıldı: bu servislerde henüz hiç alan yok. Bu bir koruma:
   yanlış yazılmış bir paket deseni (`"..domian.."`) sessizce geçmez. Bilinçli olarak boş geçebilecek kurallara
   `.allowEmptyShould(true)` ekledik.

4. **İlk savunma hattı Java'nın kendisi:** domain'den package-private `ThreadInfoController`'a erişmeye çalışınca hata ArchUnit'ten değil,
   derleyiciden geldi: `ThreadInfoController is not public ... cannot be accessed from outside package`. Sınıfları mümkün olduğunca
   package-private tutmak, ArchUnit'in yükünü azaltır. ArchUnit, `public` sınıflar arasındaki istenmeyen bağımlılıkları yakalar.

5. **Hazır kurallar:** `onionArchitecture()` hexagonal katmanları tek ifadede tanımlıyor. `GeneralCodingRules` ise yaygın kuralları
   hazır sunuyor (alan enjeksiyonu, `java.util.logging`, genel exception fırlatma...). Özel bir kural (`@NullMarked` denetimi) ise
   `ArchCondition` ile 15 satırda yazıldı.

## Kendin dene

```powershell
cd event-service
.\gradlew.bat test --tests "*ArchitectureTest"
start build\reports\tests\test\index.html
```

## Alıştırmalar

Her alıştırmadan sonra değişikliği geri alın (`git checkout -- .` ve yeni dosyaları silin). Hepsini event-service'te
`.\gradlew.bat test` ile deneyin ve hangi kuralın kırıldığını raporda bulun.

1. `domain/Event.java` oluşturun ve içinde `org.springframework.util.Assert` kullanın:

   ```java
   package com.ticketing.event.domain;

   import org.springframework.util.Assert;

   public record Event(String name) {
       public Event {
           Assert.hasText(name, "name");
       }
   }
   ```

   Hangi kural kırıldı? Aynı denetimi Spring olmadan nasıl yazarsınız?
2. `adapter/out/EventStore.java` adında `public` bir sınıf oluşturun (`public String name()` metoduyla). Sonra `domain/Event.java` içinde
   `static Event load(EventStore store)` metodu yazın. ArchUnit ihlali kaç kez ve hangi satırlarla raporluyor?
   Doğru çözüm nedir? (İpucu: `application/port/out` içinde bir arayüz.)
3. Aynı `EventStore`'u `ThreadInfoController` içinde bir metot parametresi olarak kullanın. Gelen adapter giden adapter'ı neden tanımamalı?
4. `adapter/out/persistence/EventEntity.java` oluşturun ama `package-info.java` eklemeyin. Hangi kural kırıldı?
   step-01.10'un 5. alıştırmasıyla karşılaştırın: orada NullAway sessizce geçmişti.
5. `application/service/EventService.java` içinde `@Autowired private Environment env;` yazın. Constructor injection'a çevirin.
6. `ThreadInfoController`'ı `adapter.in.web` paketinden çıkarıp `com.ticketing.event.controller` paketine taşıyın. Hangi kurallar kırılıyor?
   (İpucu: yeni paketin `package-info.java` dosyası da yok.)
7. `TicketingArchitectureRules.NO_FIELD_INJECTION` kuralındaki `.allowEmptyShould(true)` ifadesini kaldırın ve kökten
   `.\gradlew.bat buildAll` çalıştırın. Hangi servisler kırılıyor, event-service neden kırılmıyor?

## Sonraki adım

[`step-01.12`](step-01.12.md): REST API kuralları ([ADR-0011](../adr/0011-rest-api-kurallari.md)). `/api/v1/events`; hexagonal yapının ilk gerçek kullanımı.
