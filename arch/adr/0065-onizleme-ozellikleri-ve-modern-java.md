---
status: "accepted"
date: 2026-12-20
decision-makers: [proje ekibi]
---

# Önizleme özellikleri ve modern Java: `--enable-preview` bütün projelerde, Structured Concurrency ve Scoped Values yerinde, Valhalla'ya hazırlık kuralı

## Bağlam ve Problem

Platform Java 25 (LTS) ve sanal thread'lerdir (ADR-0003). ADR-0000 "Modern Java, adıyla" der: dilin ya da JDK'nın yeni
bir olanağı bir işi daha açık ya da daha doğru yapıyorsa kullanılır ve adımın rehberinde JEP numarasıyla yazılır. Issue #41
bunun mevcut koda uygulanmasını ister. ADR-0003 ise 2025'te "öğreticide önizleme özellik kullanılmayacaktır" demişti; o
günden bu yana Structured Concurrency (JEP 505) beşinci, Stable Values (JEP 502) ve ilkel pattern'ler (JEP 507) üçüncü
önizlemesine geldi ve ADR-0000 önizlemeyi açtı. İki kural çelişiyor; bu ADR çözer.

Tarama (2026-12-20, `*/src/main`): 197 record, 8 sealed tip, 44 pattern `switch`, 133 text block, 38 `var`;
`ThreadLocal`, `synchronized`, `ScopedValue`, `StructuredTaskScope`, `Gatherers`, `StableValue` ve `instanceof` pattern'i
hiç yok. Elle kurulmuş eşzamanlılık iki yerde: `ReadinessWarmup` (sanal thread'i başlat, `join(timeout)`, `interrupt`;
ADR-0051) ve `RetryingSubscriptionStarter` (yeniden deneme döngüsü). Bağımsız dış çağrıların paralel yapılabileceği tek
yer `ProviderBackfillService` (ADR-0057): sayfadaki farklı yerlerin sağlayıcısı inventory'ye sırayla sorulur, ilk
ulaşılamama turu keser. Booking'in istek akışları (teklif → ödeme → onay) sıralıdır, paralel çağrı adayı değildir.
Tembel kurulan tek alan `TracingDataSourceBeanPostProcessor.telemetry` (`volatile` ve "null ise kur"). `long → int`
daraltması `RedisQuantityHoldStore` (betik sonucu `(int) outcome`) ve `RentalEmbeddable`'da. Değer nesneleri (`Money`,
kimlikler, teklif, aralık) record'dur; hiçbir yerde `==` ile karşılaştırılmaz, ama bunu koruyan bir kural yok.

Sorular: önizleme özellikleri açılsın mı, hangi kapsamda; Loom'un Structured Concurrency ve Scoped Values'ı nerede
gerçek bir iş görür; Amber ve kütüphane yenilikleri (Gatherers, Stable Values, ilkel pattern'ler, esnek kurucu gövdesi,
modül import'u) mevcut kodda nereye oturur; value class'lar (Valhalla, JEP 401, JDK 28 önizlemesi) için bugünden ne
korunur; önizlemeyle derlenmiş sınıf dosyasını (69.65535) araç zinciri taşır mı.

## Karar Etkenleri

* Öğretici: özellik, gerçek kodda bir işi daha açık ya da daha doğru yaptığı yerde kullanılır; örnek olsun diye değil.
* Önizleme API'si her sürümde değişebilir: JEP 505'in zaman aşımı JDK 25'te `Configuration`'a taşındı, JDK 26 (JEP 525)
  `Joiner.onTimeout` ekledi. Java 25'te kaldıkça API sabittir; sonraki LTS (29, Eylül 2027) geçişinde ayrı iş.
* Araç zinciri: javac (`-Werror`), Error Prone, NullAway, palantir-java-format (Spotless), Checkstyle, JaCoCo, PIT,
  ArchUnit, Spring Boot'un test ve imaj görevleri; hepsi önizlemeyle derlenmiş sınıfı ve bayrağı taşımalı.
* Çalışma zamanı eşliği: derleyen bayrak çalıştıran her JVM'de de olmalı (test, `bootRun`, Gatling, PIT, imaj).
* Valhalla: değer nesneleri JDK 28'de value class olabilsin diye bugünden kimlikten arındırılır.

## Değerlendirilen Seçenekler

Önizleme politikası:

1. **Önizleme açık, bütün projelerde** (build-logic'ten).
2. Yalnızca final özellikler; önizlemeler ADR'de anlatılır, kod değişmez.
3. JDK 28 erken erişim dalı (Valhalla denemesi ayrı dalda, ana dal Java 25).

Structured Concurrency'nin yeri: ısınma ve backfill birlikte; yalnızca ısınma (iptal yalnızca testte gösterilir).

Scoped Values: proje değeri eklenir ve ölçülür; uygulanmaz, gerekçesi yazılır (ADR-0018'in 2025 kararı).

Pinning denetimi: JFR'lı entegrasyon testi; yalnızca elle (rehberde komut).

## Karar

Seçilenler: **önizleme bütün projelerde açık**, **Structured Concurrency ısınmada ve backfill'de**, **proje Scoped
Value'su eklenir ve ölçülür**, **pinning JFR'lı entegrasyon testiyle denetlenir**.

### 1. `--enable-preview` build-logic'ten, her JVM'e

`reservation.java-conventions`: derleme `--enable-preview` ve `-Xlint:all,-preview` (javac'ın her kullanıma verdiği
`[preview]` uyarısı `-Werror`'ı düşürürdü; karar burada, uyarı dosya başına bilgi vermez; "uses preview features" notu
kalır), test JVM'leri `--enable-preview`. `reservation.spring-boot-service`: `bootRun`. `reservation.load-test`:
simülasyonların derlemesi ve Gatling JVM'i. `reservation.mutation-testing`: PIT minion'ları. `reservation.container-image`:
imajın `JAVA_TOOL_OPTIONS`'ına (`BPE_APPEND`, ADR-0064 ile aynı yol). Bayrak tek yerde değil, derleyen ve çalıştıran her
JVM'de: önizlemeyle derlenmiş sınıf (`69.65535`) bayraksız JVM'de `UnsupportedClassVersionError` verir; Kır ve gör 1.

ADR-0003'ün "öğreticide önizleme kullanılmaz" cümlesi bu kararla değişti (güncelleme notu orada).

### 2. Loom

* **Structured Concurrency (JEP 505, beşinci önizleme).** `ReadinessWarmup` (ADR-0051): ısınma bir
  `StructuredTaskScope`'un alt görevi; süre kapsamın ayarıdır (`Configuration.withTimeout`), dolunca kapsam iptal edilir,
  alt görev kesilir, `join` `TimeoutException` atar; `Joiner.awaitAll` ısınmanın hatasını kapsamın hatası yapmaz (yalnızca
  log). Eskiden elle: `Thread.ofVirtual().start`, `join(timeout)`, `interrupt`. `ProviderBackfillService` (ADR-0057):
  sayfadaki henüz sorulmamış yerler 8'lik pencerelere bölünür (`Gatherers.windowFixed`, JEP 485) ve her pencere bir
  kapsamda paralel sorulur (`Joiner.allSuccessfulOrThrow`): bir soru düşünce kardeşler iptal edilir ve kapsam o hatayla
  kapanır; tur eskisi gibi yarıda kalır, ama takılan bir kardeşin zaman aşımı beklenmez. Alt görevler `ThreadLocal`
  bağlamı miras almaz: OpenTelemetry `Context` açıkça sarılır (`Context.current().wrap`), inventory'ye giden istekler işin
  izinde kalır. `RetryingSubscriptionStarter` değişmedi: sonsuz yeniden deneme döngüsü kapsamla değil, yaşam döngüsüyle
  (`stop`) biter.
* **Scoped Values (JEP 506, final).** `RequestScope.USER_ID`: `UserLogContextFilter` doğrulanmış token'ın `sub`'ını MDC'ye
  koyduğu yerde Scoped Value olarak da bağlar (`ScopedValue.where(...).call`). MDC ve `SecurityContextHolder`
  `ThreadLocal` kalır (Logback ve Spring Security okur); Scoped Value'un işi alt görevlere miras: istek içinde açılan bir
  kapsamın alt görevi kullanıcıyı `RequestScope.userId()` ile okur, MDC'yi okuyamaz (test gösterir). Bağ istek bitince
  kendiliğinden çözülür; temizlik yok, sızma yok. Bugün isteğin içinde alt görev açan kod yok; değer hazır durur,
  maliyeti ölçüldü (aşağıda). ADR-0018'in "kazanç yok" notu güncellendi.
* **Pinning (JEP 491).** `VirtualThreadPinningIT`: `jdk.VirtualThreadPinned` olayı eşiksiz açık bir JFR kaydında 40 adet
  tutma isteği paralel atılır (PostgreSQL ve Redis yolu); 20 ms'den uzun pinning kabul edilmez, sayı ve en uzunu loga
  yazılır.

### 3. Amber ve kütüphane

* **Stream Gatherers (JEP 485, final):** backfill'in pencereleri (`windowFixed`). Kiralama ızgarası için pencereleme işi
  bulunmadı: `RentalTerms` adımı aritmetikle denetler, program (`schedule`) dolu aralıkları listeler, boş aralık
  hesaplamaz.
* **Stable Values (JEP 502, önizleme):** `TracingDataSourceBeanPostProcessor.telemetry` `StableValue.supplier`: ilk
  `get`'te bir kez kurulur, thread-güvenli, JIT için sabit. Eski `volatile` alan iki `DataSource` aynı anda gelse iki kez
  kurabilirdi.
* **Pattern'lerde ilkel tipler (JEP 507, önizleme):** `RedisQuantityHoldStore.hold` betiğin `long` sonucunu `switch`
  ile ayırır: `case long held when held < 0`, `case int available` (yalnızca int'e kayıpsız sığan değer), kalan `long`
  bozuk sayaç. Eski `(int) outcome` taşan değeri sessizce keserdi. `RentalEmbeddable`'daki daraltmalar değişmedi: değer
  `RentalTerms`'te 31 gün sınırıyla doğrulanmıştır, dönüşüm kayıpsızdır.
* **Esnek kurucu gövdeleri (JEP 513, final):** aday yok. `super(...)`'dan önce doğrulama gereken sınıf bulunmadı; dört
  exception tipi `super(code, cause)` ile başlar, doğrulama record'ların kompakt kurucularında.
* **Modül import'u (JEP 511) ve kompakt kaynak dosyaları (JEP 512):** kullanılmadı. palantir-java-format 2.103.0
  `import module` satırını ayrıştıramıyor (`Expected ; after import`; Kır ve gör 5); kompakt kaynak dosyası için küçük
  bir Java aracı yok (betikler bash ve perl).

### 4. Valhalla'ya hazırlık

Değer nesneleri kimliğe dayanmayan record'lardır; JDK 28'de (JEP 401, önizleme, Mart 2027) value class olduklarında
kimlikleri kalmaz. Bugünden iki koruma: Error Prone `ReferenceEquality` açıkça `ERROR` (record `equals`'ı geçersiz kılar,
kontrol `==`/`!=` kullanımını yakalar; Kır ve gör 2) ve ArchUnit `VALUE_OBJECTS_HAVE_NO_IDENTITY` (hiçbir sınıf
`System.identityHashCode` çağırmaz, `IdentityHashMap` kullanmaz). `synchronized` bytecode'da `monitorenter`dır, ArchUnit
görmez; kodda yoktur, Sonar'ın kuralı ve kod incelemesi tutar. JDK 28'e geçiş ayrı bir adımdır (ADR-0000).

### 5. Araç uyumu (ölçüldü)

| Araç | Sürüm | Önizlemeyle | Not |
|---|---|---|---|
| javac | 25.0.3 | geçti | `[preview]` uyarıları `-Xlint:all` ile `-Werror`'ı düşürdü → `-Xlint:all,-preview` |
| Error Prone + NullAway | 2.53.0 | geçti | `ReferenceEquality` record `==`'ünü yakaladı |
| palantir-java-format (Spotless) | 2.103.0 / 8.12.0 | geçti | ilkel pattern'leri biçimler; `import module` ayrıştırılamaz |
| Checkstyle | 14.5.0 | geçti | |
| JaCoCo | 0.8.16 | geçti | `jacocoTestReport` ve `jacocoTestCoverageVerification` altı modülde önizleme sınıf dosyalarıyla |
| PIT | 1.31.0 | geçti | minion JVM'ine bayrak; booking 71 mutasyon, 69 öldürüldü (%97), test gücü %100 |
| ArchUnit | 1.5.1 | geçti | önizleme sınıf dosyalarını okudu (platform-starter, booking) |
| Spring Boot test / `bootBuildImage` | 4.2 | geçti | beş imaj alındı; pod logunda `Picked up JAVA_TOOL_OPTIONS: ... --enable-preview ...`; Paketo'nun calculator'ı bayrağı tanımaz, aynen geçirir |

### Sonuçlar

* İyi: eşzamanlılık kapsamlıdır: alt görevler kapsamla başlar ve biter, iptal ve zaman aşımı tek yerde; sızan thread yok.
* İyi: backfill turu takılan bir inventory sorusunu beklemez; sayfa başına en çok 8 eşzamanlı istek.
* İyi: değer nesnelerinde kimlik kullanımı derlemede ve mimari testte yakalanır; JDK 28 geçişi mekanik olur.
* Kötü: önizleme API'si sonraki JDK'da değişir; Java 25'te kaldıkça sabit, JDK 29 (LTS) geçişi bu kodu da değiştirir
  (JEP 525: `Joiner.onTimeout`, metot adları).
* Kötü: `-Xlint:-preview` önizleme kullanımını dosya bazında görünmez yapar; `grep StructuredTaskScope|StableValue|case
  int` ile bulunur, rehberde liste.
* Kötü: IDE'nin derleyicisi (Eclipse JDT) `switch (long)` ve önizleme API'lerini uyarır ya da hata gösterir; build
  javac'tır, doğru olan odur.

### Doğrulama

2026-12-21, yerelde (worktree'de sıralı `./gradlew -p <modül> build`: derleme, Spotless, Checkstyle, Error Prone + NullAway,
birim ve entegrasyon testleri, ArchUnit, JaCoCo, PIT; hepsi `--enable-preview` ile):

| Modül | Birim | Entegrasyon | Mimari | PIT |
|---|---|---|---|---|
| platform-starter | 389 | 111 | 13 | 53 / 58 öldürüldü (%91), test gücü %93 |
| api-gateway | 11 | 72 | 26 | mutasyon yok |
| inventory-service | 230 | 264 | 26 | 281 / 283 (%99) |
| booking-service | 81 | 172 | 26 | 69 / 71 (%97), test gücü %100 |
| payment-service | 53 | 156 | 26 | 33 / 33 (%100) |
| notification-service | 11 | 133 | 26 | mutasyon yok |

Yeni testler: `ReadinessWarmupTest` (süre dolunca kapsam alt görevi keser ve bekler), `ProviderBackfillServiceTest` (bir yer
düşünce kardeşler iptal, hiçbir rezervasyon yazılmaz; pencere boyu 8), `UserLogContextFilterTest` (Scoped Value alt görevlere
miras kalır, filtre bitince bağ çözülür; MDC alt görevde yok), `BookingServiceTest` (sahte liste thread-güvenli),
`VirtualThreadPinningIT` (JFR `jdk.VirtualThreadPinned`: 40 paralel tutmada 20 ms üstü pinning yok). İlk build'de Spotless
`VirtualThreadPinningIT`'in biçimini reddetti (`spotlessApply` ile düzeltildi). Gatling ve GC gözlemi
[step-06.8](../steps/step-06.8.md) Ölçüm bölümünde.

CI (5205979) yeşil: sonar kalite kapısı, yedi Gradle build'i (Error Prone, ArchUnit, JaCoCo, PIT önizleme bayrağıyla), beş imaj
(`JAVA_TOOL_OPTIONS`'ta `--enable-preview`), compose smoke, Helm/Trivy, Terraform ve kind smoke.

## Seçeneklerin Artıları ve Eksileri

### Önizleme açık, bütün projelerde (seçilen)

* İyi: öğretici Java 25'in bütün olanaklarını gerçek kodda gösterir; tek bayrak, tek yer (build-logic).
* İyi: araç zinciri ölçüldü, hepsi taşıyor.
* Kötü: sürüm geçişlerinde önizleme API'leri değişir; her önizleme kullanımı rehberde listelenir ki geçişte bulunsun.

### Yalnızca final özellikler

* İyi: sürüm geçişi risksiz.
* Kötü: Structured Concurrency ve Stable Values anlatılır ama gösterilmez; ADR-0000'ın kuralıyla çelişir.

### JDK 28 erken erişim dalı

* İyi: Valhalla bugün denenir.
* Kötü: iki JDK, iki build; EA'da Spring Boot ve araçlar desteklenmez; ana dal yararlanmaz.

### Structured Concurrency yalnızca ısınmada

* İyi: tek alt görev, küçük değişiklik.
* Kötü: iptal davranışı gerçek kodda görünmez; backfill'in turu takılan bir soruyu beklemeye devam eder.

### Scoped Values uygulanmaz

* İyi: iş yok.
* Kötü: alt görevlere bağlam taşıma sorusu açık kalır (ADR-0018 "saga'da yeniden bakılacak" demişti); maliyet ölçülmez.

## Ek Bilgiler

* ADR-0003 (önizleme cümlesi), ADR-0009 (Error Prone kuralı), ADR-0010 (ArchUnit kuralı), ADR-0018 (Scoped Values notu),
  ADR-0051 (ısınma), ADR-0057 (backfill) bu ADR'yle güncellendi (notlar oradadır).
* Önizleme kullanan dosyalar (JDK geçişinde bakılacak): `ReadinessWarmup`, `ProviderBackfillService`,
  `TracingDataSourceBeanPostProcessor`, `RedisQuantityHoldStore`, `VirtualThreadPinningIT`, `UserLogContextFilterTest`.
* Adım: [step-06.8](../steps/step-06.8.md). Issue #41.
* Kaynaklar:
  * [JEP 505: Structured Concurrency (Fifth Preview)](https://openjdk.org/jeps/505),
    [JEP 525: Structured Concurrency (Sixth Preview), JDK 26](https://openjdk.org/jeps/525),
    [InfoQ: JEP 525 timeout ve Joiner değişiklikleri](https://www.infoq.com/news/2026/01/timeout-joiner-refinements)
  * [JEP 506: Scoped Values](https://openjdk.org/jeps/506)
  * [JEP 491: Synchronize Virtual Threads without Pinning](https://openjdk.org/jeps/491),
    [JFR olayı `jdk.VirtualThreadPinned`](https://sap.github.io/SapMachine/jfrevents/25.html#virtualthreadpinned)
  * [JEP 485: Stream Gatherers](https://openjdk.org/jeps/485)
  * [JEP 502: Stable Values (Preview)](https://openjdk.org/jeps/502),
    [Oracle: Stable Values (JDK 25 Core Libraries)](https://docs.oracle.com/en/java/javase/25/core/stable-values.html),
    [inside.java: Just be lazy](https://inside.java/2025/07/29/just-be-lazy/)
  * [JEP 507: Primitive Types in Patterns, instanceof, and switch (Third Preview)](https://openjdk.org/jeps/507)
  * [JEP 511: Module Import Declarations](https://openjdk.org/jeps/511),
    [JEP 512: Compact Source Files and Instance Main Methods](https://openjdk.org/jeps/512),
    [JEP 513: Flexible Constructor Bodies](https://openjdk.org/jeps/513)
  * [JEP 401: Value Classes and Objects (Preview)](https://openjdk.org/jeps/401),
    [Valhalla erken erişim](https://jdk.java.net/valhalla),
    [inside.java: Try out JEP 401](https://inside.java/2025/10/27/try-jep-401-value-classes/),
    [InfoQ: JEP 401 JDK 28'e girdi](https://infoq.com/news/2026/08/jep401-value-objects-preview)
  * [Oracle: JDK 25 Language Changes](https://docs.oracle.com/en/java/javase/25/language/java-language-changes-summary.html)
  * [Error Prone: ReferenceEquality](https://errorprone.info/bugpattern/ReferenceEquality)
  * [javac: `--enable-preview` ve `-Xlint:preview`](https://docs.oracle.com/en/java/javase/25/docs/specs/man/javac.html)
* **Güncelleme (2026-12-21, [ADR-0066](0066-cop-toplayici-secimi.md)):** bu ADR'nin Kubernetes ölçümleri bayraksız pod'un
  çöp toplayıcısıyla alındı ve o toplayıcı G1 değil **Serial**'dır (768Mi'de JVM "server-class machine" değildir; eşik 2 işlemci
  ve 1792 MB). Metindeki "G1" ifadeleri bu notla okunur. step-06.9'dan sonra servisler Generational ZGC ve yüzde 20 head room ile
  koşar (heap 434 → 281 MB); açılış, çalışma kümesi ve p99 karşılaştırması ADR-0066 tablosunda.
