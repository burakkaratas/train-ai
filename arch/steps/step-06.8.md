# step-06.8: Modern Java, adıyla (önizleme özellikleri, Loom, Amber, Valhalla'ya hazırlık)

Issue: #41. ADR: [ADR-0065](../adr/0065-onizleme-ozellikleri-ve-modern-java.md). Önceki adım:
[step-06.7](step-06.7.md) (JVM ve Kubernetes kaynakları). Sonraki: step-06.9 (GC seçimi ve ZGC).

Bu adımda yeni bir özellik yazılmadı; var olan kod Java 25'in olanaklarıyla yeniden okundu. Her değişiklik bir işi daha
açık ya da daha doğru yaptığı için var ve JEP numarasıyla aşağıda. Önizleme özellikleri bütün projelerde açıldı.

## Bu adımda ne yaptık?

Önce tarama (`*/src/main`): 197 record, 8 sealed tip, 44 pattern `switch`, 133 text block, 38 `var`; `ThreadLocal`,
`synchronized`, `ScopedValue`, `StructuredTaskScope`, `Gatherers`, `StableValue` ve `instanceof` pattern'i yok. Elle
kurulmuş eşzamanlılık iki yerde (`ReadinessWarmup`: sanal thread + `join(timeout)` + `interrupt`;
`RetryingSubscriptionStarter`: yeniden deneme döngüsü); bağımsız dış çağrıların paralel yapılabileceği tek yer
`ProviderBackfillService`; tembel kurulan tek alan `TracingDataSourceBeanPostProcessor.telemetry`; `long → int`
daraltması Redis betik sonucunda ve `RentalEmbeddable`'da. ADR-0003 "öğreticide önizleme kullanılmaz" diyordu, ADR-0000
"önizleme de kullanılır": çelişki ADR-0065 ile çözüldü (önizleme açık; ADR-0003'e güncelleme notu).

Kararlar ve değişiklikler:

* **`--enable-preview` build-logic'ten, her JVM'e.** Derleme (`-Xlint:all,-preview`), test, `bootRun`, Gatling (derleme
  ve JVM), PIT minion'ları, imajın `JAVA_TOOL_OPTIONS`'ı. Derleyen bayrak çalıştıran her JVM'de olmak zorunda: sınıf
  dosyası `69.65535`, bayraksız JVM `UnsupportedClassVersionError` verir (Kır ve gör 1). `[preview]` uyarısı `-Werror`'ı
  düşürüyordu (Kır ve gör 3); kategori kapalı, javac'ın "uses preview features" notu kalır.
* **Structured Concurrency (JEP 505).** `ReadinessWarmup`: ısınma bir kapsamın alt görevi, süre kapsamın ayarı
  (`withTimeout`); dolunca kapsam iptal edilir, alt görev kesilir, kapsam onun bitmesini bekler, `join`
  `TimeoutException` atar. `ProviderBackfillService`: sayfadaki yerler 8'lik pencerelerle (`Gatherers.windowFixed`) paralel
  sorulur, `Joiner.allSuccessfulOrThrow` biri düşünce kardeşleri iptal eder (Kır ve gör 4). OpenTelemetry `Context`
  alt görevlere miras kalmaz, açıkça sarıldı.
* **Scoped Values (JEP 506).** `RequestScope.USER_ID`: `UserLogContextFilter` `sub`'ı MDC'ye koyduğu yerde Scoped Value
  olarak da bağlar; alt görevler onu görür, MDC'yi görmez (test). `ScopedValue.where(...).call` tek checked tip taşır,
  `doFilter` iki tane atar: `run` ile çalıştırıldı, hata tipi korunarak dışarı taşındı (yeni exception yaratılmadı,
  ArchUnit'in exception kuralı ilk denemeyi düşürdü; Kır ve gör 6). `orElse(null)` kabul edilmez (`isBound` ile okunur).
* **Stable Values (JEP 502).** `TracingDataSourceBeanPostProcessor`: `StableValue.supplier`, ilk `get`'te bir kez,
  thread-güvenli; `volatile` alan ve "null ise kur" dalı kalktı.
* **İlkel pattern'ler (JEP 507).** `RedisQuantityHoldStore.hold`: betiğin `long` sonucu `case long held when held < 0`,
  `case int available`, kalan `long` bozuk sayaç; `(int)` daraltması taşmayı sessizce keserdi.
* **Valhalla'ya hazırlık.** Error Prone `ReferenceEquality` açıkça `ERROR` (record `==` derlenmez, Kır ve gör 2); ArchUnit
  `VALUE_OBJECTS_HAVE_NO_IDENTITY` (`System.identityHashCode`, `IdentityHashMap` yok).
* **Pinning (JEP 491).** `VirtualThreadPinningIT`: JFR `jdk.VirtualThreadPinned` eşiksiz açık, 40 paralel adet tutma.
* **Uygulanmayanlar, gerekçesiyle.** JEP 513 (esnek kurucu gövdesi): `super`'den önce doğrulama gereken sınıf yok. JEP 511
  (`import module`): palantir-java-format ayrıştıramıyor (Kır ve gör 5). JEP 512 (kompakt kaynak dosyası): küçük Java aracı
  yok. Gatherers kiralama ızgarasında: pencereleme işi yok (adım aritmetikle denetlenir). `RetryingSubscriptionStarter`:
  döngü yaşam döngüsüyle biter, kapsam değil. Scoped Value'un bugün tüketicisi yok: alt görev açan istek kodu yok, değer
  hazır ve maliyeti ölçüldü.

| Dosya | Değişiklik |
|---|---|
| `infra/build-logic/.../reservation.java-conventions.gradle.kts` | derleme `--enable-preview`, `-Xlint:all,-preview`; test JVM'leri `--enable-preview` |
| `reservation.spring-boot-service`, `reservation.load-test`, `reservation.mutation-testing`, `reservation.container-image` | `bootRun`, Gatling derleme ve JVM, PIT minion, imaj `JAVA_TOOL_OPTIONS` |
| `infra/build-logic/.../reservation.error-prone.gradle.kts` | `ReferenceEquality` ERROR |
| `infra/architecture-rules/.../ReservationArchitectureRules.java` | `VALUE_OBJECTS_HAVE_NO_IDENTITY` |
| `platform-starter/.../management/ReadinessWarmup.java` | `StructuredTaskScope` + `withTimeout` |
| `platform-starter/.../logging/RequestScope.java` (yeni), `UserLogContextFilter.java` | Scoped Value bağlama ve okuma |
| `platform-starter/.../tracing/TracingDataSourceBeanPostProcessor.java` | `StableValue.supplier` |
| `booking-service/.../service/ProviderBackfillService.java` | pencereli paralel sağlayıcı sorgusu |
| `inventory-service/.../redis/RedisQuantityHoldStore.java` | ilkel pattern `switch` |
| `inventory-service/src/integrationTest/.../VirtualThreadPinningIT.java` (yeni) | JFR'lı pinning denetimi |
| `ReadinessWarmupTest`, `UserLogContextFilterTest`, `ProviderBackfillServiceTest`, `BookingServiceTest` | kesilme, miras, iptal testleri; sahte liste thread-güvenli |
| ADR-0065; ADR-0003, 0009, 0010, 0018, 0051, 0057 notları; `arch/adr/0000`; roadmap; README; `arch/testing.md` | dokümanlar |

## Öğrenilecekler

### Kapsam, thread'den daha iyi bir birimdir

Elle başlatılan bir thread'in sahibi yoktur: kim bekler, kim keser, hata nereye gider? `StructuredTaskScope` bunları
sözdizimine bağlar: alt görevler `try` bloğunda doğar ve bloktan çıkarken bitmiş olur; süre, iptal ve hata politikası
(`Joiner`) kapsamın ayarıdır. `ReadinessWarmup`'ta üç satır elle iş (`start`, `join(timeout)`, `interrupt`) bir
`withTimeout`'a indi ve "kesilen alt görev gerçekten bitti mi" sorusu kapsam kapanırken kendiliğinden yanıtlandı.

### İptal kardeşleri de keser, ama kibarca

`allSuccessfulOrThrow` ile bir alt görev düşünce kapsam iptal edilir: kardeşler `interrupt` alır. Kesilmeye yanıt vermeyen
bir alt görev (bloklanmayan, bayrağa bakmayan döngü) kapsamı da bekletir; `close()` onun bitmesini bekler. Bu yüzden
alt görevin içi kesilebilir çağrılardan oluşmalı (HTTP, `sleep`, kilit); testteki sahte inventory `sleep` ile bekler ve
`InterruptedException`'ı sayar.

### Scoped Value, `ThreadLocal`'ın miras ve temizlik sorununu çözer

`ThreadLocal` thread'e yazılır: alt göreve geçmez (ya da `InheritableThreadLocal` ile kopyalanır, pahalı), istek bitince
silinmezse sızar. Scoped Value çağrı yığınında taşınır: `where(...).run` bloğunun içinde görünür, dışında yoktur,
`StructuredTaskScope` alt görevleri onu okur. MDC ve `SecurityContextHolder` `ThreadLocal` kaldı çünkü onları
kütüphaneler okur; `RequestScope` aynı değeri alt görevler için taşır.

### Önizleme API'si bir sözleşme değil, bir tekliftir

JEP 505'in zaman aşımı JDK 24'te `joinUntil(Instant)` idi, 25'te `Configuration.withTimeout`, 26'da `Joiner.onTimeout`
eklendi. Java 25'te kaldıkça kod sabittir; JDK 29 (LTS) geçişinde önizleme kullanan dosyalar (ADR-0065'te liste)
elden geçer. `-Xlint:-preview` bunu görünmez yaptığı için liste ADR'dedir.

### Değer nesnesinin kimliği yoktur

`record Money(...)` iki eşit değeri `equals` ile eşitler; `==` kimliği karşılaştırır ve iki eşit `Money` için `false`
döner. JDK 28'de record'lar value class olabildiğinde kimlik tamamen kalkar: `==` yine değer karşılaştırmasıdır ya da
derlenmez, `synchronized` derlenmez. Bugünden `==`'ü yasaklamak (Error Prone) geçişi mekanik yapar.

### Java özellikleri

* Structured Concurrency (JEP 505, 5. önizleme): `ReadinessWarmup` (süre sınırı), `ProviderBackfillService` (paralel
  sorgu, iptal), `VirtualThreadPinningIT` ve `UserLogContextFilterTest` (test kapsamları).
* Scoped Values (JEP 506, final): `RequestScope`, `UserLogContextFilter`.
* Stream Gatherers (JEP 485, final): `Gatherers.windowFixed` backfill pencereleri.
* Stable Values (JEP 502, önizleme): `TracingDataSourceBeanPostProcessor`.
* Pattern'lerde ilkel tipler (JEP 507, 3. önizleme): `RedisQuantityHoldStore`.
* Sanal thread'ler (JEP 444) ve pinning'siz `synchronized` (JEP 491): JFR `jdk.VirtualThreadPinned` ile denetlendi.
* JDK Flight Recorder API'si (`jdk.jfr.Recording`, `RecordingFile`): testin içinde kayıt.
* Uygulanmadı: JEP 513, 511, 512 (gerekçe yukarıda); JEP 401 (Valhalla) JDK 28'de.

## Kendin dene

```bash
# 1. Önizlemeyle derlenen sınıf dosyası ve bayrak: minor sürüm 65535
cd platform-starter && ./gradlew compileJava -q && javap -v build/classes/java/main/com/reservation/platform/management/ReadinessWarmup.class | grep -E 'minor|major'

# 2. Önizleme kullanan dosyalar (ADR-0065'teki liste güncel mi):
grep -rlE 'StructuredTaskScope|StableValue|case (int|long) ' --include=*.java */src

# 3. Isınmanın kesilmesi, backfill'in iptali, Scoped Value mirası:
cd platform-starter && ./gradlew test --tests '*ReadinessWarmupTest' --tests '*UserLogContextFilterTest'
cd ../booking-service && ./gradlew test --tests '*ProviderBackfillServiceTest'

# 4. Pinning (Docker gerekir: Keycloak ve PostgreSQL Testcontainers):
cd ../inventory-service && ./gradlew integrationTest --tests '*VirtualThreadPinningIT' -i | grep 'Virtual thread pinning'

# 5. Çalışan bir serviste JFR ile pinning (compose): kayıt al, olayları yazdır
docker compose -f infra/compose.yaml -f infra/compose.apps.yaml exec inventory-service jcmd 1 JFR.start name=pin settings=profile duration=60s filename=/tmp/pin.jfr
docker compose -f infra/compose.yaml -f infra/compose.apps.yaml exec inventory-service jfr print --events jdk.VirtualThreadPinned /tmp/pin.jfr
```

## Ölçüm

Kod değişikliği dört noktada (ısınma, backfill, filtre, JDBC enstrümantasyonu); hepsi birim testle önce/sonra denetlendi
(bkz. Kır ve gör 4 ve ADR-0065 Doğrulama). Sıcak yoldaki tek değişiklik filtrenin Scoped Value bağlaması olduğu için
Gatling (`SameSlotHoldSimulation`, kind, step-06.7'nin ortamı: iki kopya, 768Mi, CPU sınırı yok) bu imajla koşuldu:

| Koşu | GC | Gatling OK p50 / p95 / p99 | KO | Not |
|---|---|---|---|---|
| ADR-0064 tabanı (step-06.7, Scoped Value yok) | Serial (bayraksız ergonomi) | 0,41 s / 2,3 s / 2,5 s | refused 253, 502 yok | |
| Bu adım, aynı ayarlar | Serial | 2,74 s / 4,72 s / 6,39 s | refused 286, 502 yok | inventory'de 30 dk penceresinde GC p99 8,5 s (rollout sırasında Serial tam toplama) |
| Bu adım, `-XX:+UseG1GC` (step-06.9'un ilk turu) | G1 | 1,08 s / 3,16 s / 3,32 s | refused 295, 502 yok | |

Sonuç: Scoped Value bağlamasının maliyeti (nanosaniye mertebesi) bu ölçümde görünmez; aynı imajla ardışık koşular arasındaki
fark (p99 6,4 s'ye karşı 3,3 s) ortamın ve GC'nin etkisidir. "Connection refused" sayısı Docker Desktop port eşlemesinin
500 eşzamanlı bağlantıdaki gürültüsüdür (ADR-0064'te de 253). Yan bulgu: pod'lar 768Mi'de bayraksız Serial GC ile
açılıyordu (JVM'in "server-class machine" eşiği 2 işlemci ve 1792 MB); GC seçimi step-06.9'un konusu oldu (ADR-0066).

CI (5205979) yeşil: build matrisi, imajlar, compose ve kind smoke önizleme bayrağıyla geçti; ADR-0065 kabul edildi.

## Kır ve gör

1. **Önizleme bayrağı olmadan derleme.** build-logic'ten `--enable-preview` kaldırıldı (`-Xlint:all` kaldı), platform-starter derlendi: dokuz hata,
   `error: StructuredTaskScope is a preview API and is disabled by default. (use --enable-preview to enable preview APIs)`,
   aynısı `Joiner`, `TimeoutException` ve `StableValue` için. Önizleme API'si bayraksız yalnızca uyarı değil, derleme
   hatasıdır; sözdizimi (ilkel pattern) için de `primitive patterns are a preview feature and are disabled by default`.
2. **Değer record'unda `==`.** `record Price(int cents)` ile `a == b` yazıldı: Error Prone
   `[ReferenceEquality] Comparison using reference equality instead of value equality`, `-Werror` ile derleme düştü.
   `System.identityHashCode(a)` derlemeyi geçti; onu ArchUnit kuralı yakalar.
3. **`-Xlint:all` ile önizleme sözdizimi.** `case int i when i > 40` yazıldı: javac her kullanıma
   `warning: [preview] primitive patterns are a preview feature and may be removed in a future release` verdi, `-Werror`
   derlemeyi düşürdü. `-Xlint:all,-preview` ile yalnızca `Note: ... uses preview features of Java SE 25.`
4. **Structured Concurrency'de iptal.** `ProviderBackfillServiceTest.aFailedLookupCancelsItsSiblingsAndEndsTheRun`: bir yer
   30 s uyur, diğeri `ApiCallException` atar. Tur 15 ms içinde bitti, uyuyan `InterruptedException` aldı, hiçbir
   rezervasyon yazılmadı.
5. **`import module java.base;` (JEP 511).** Derleme geçti; Spotless düştü:
   `palantir-java-format(FormatterException) error: Expected ; after import`. palantir 2.103.0 modül import'unu tanımıyor;
   kullanılmadı.
6. **Filtrede `new ServletException(cause)`.** Scoped Value'un `call`'ı iki checked tipi `Exception`'a indirgeyince hata
   `ServletException`'a sarıldı: ArchUnit `ONLY_RESERVATION_EXCEPTIONS_ARE_THROWN` düştü ("sadece dört exception tipi").
   `run` ve hatayı tipiyle taşıyan iki `AtomicReference` ile çözüldü; kural doğru yerde durdu.
7. **`ScopedValue.orElse(null)`.** `NullPointerException`: `orElse` null kabul etmez (değerler null olamaz). `isBound()`
   ile okundu.
8. **NullAway ve `switch (failed.getCause())`.** `getCause()` `@Nullable`: `switch selector expression is @Nullable`
   derleme hatası. `Objects.requireNonNullElse(failed.getCause(), failed)` ile çözüldü.
