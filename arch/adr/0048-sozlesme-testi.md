---
status: "accepted"
date: 2026-12-18
decision-makers: [proje ekibi]
---

# Servisler arası HTTP sözleşmesi: Stubborn Contract; sözleşme üreticide, tüketicinin adıyla; tüketici depo içinden okur, Docker'sız

## Bağlam ve Problem

booking-service iki servisi çağırır (ADR-0041): inventory'den teklif ve satış (ADR-0046, ADR-0042), payment'tan ödeme,
iade ve rezervasyonun ödemeleri (ADR-0047). Bugün bu çağrıları üç şey koruyor, hiçbiri iki tarafı birbirine bağlamıyor:

* **OpenAPI sözleşmesi ve oasdiff** (ADR-0015): üreticinin belgesi koddan üretilir, kırıcı değişiklik PR'da görünür.
  Ama booking'in istemcisi (`InventoryClient`, `PaymentClient`) belgeye bakmaz; kendi kayıtlarını (record) elle yazar.
* **booking'in IT'lerindeki sahte servisler** (`FakeInventory`, `FakePayment`): booking'in içinde, elle yazılmış.
  inventory bir alanın adını değiştirse sahteler değişmez, booking'in testleri geçmeye devam eder.
* **Uçtan uca test** (step-13) iki servisi birlikte çalıştırır; geç ve pahalı.

Soru: üretici bir yanıtı ya da bir hata kodunu değiştirince bunu iki servisi birlikte çalıştırmadan, build sırasında
nasıl görürüz? Sözleşme kimin, nerede durur, tüketiciye nasıl ulaşır?

## Karar Etkenleri

* İki yön de korunmalı: üretici sözleşmeyi bozamaz; sözleşme değişince tüketicinin build'i etkiyi gösterir.
* Hata yanıtları da sözleşme: booking'in bilinen kodları kendi kararına çevirmesi (`HttpInventoryHolds`,
  `HttpPayments`) `errorCode`'a dayanır.
* CI'da ayrı aşama ve Docker gerektirmez (issue #5).
* Servisler bağımsız Gradle build'leri (ADR-0005): build sırası ya da yayınlanmış artefakt beklemesin.
* Özellik bütün servislere build-logic ve platform-starter'dan gelir.
* Araç bakımlı olmalı: Spring Cloud 2026.0 ve Spring Boot 4.2 ile çalışmalı.

## Değerlendirilen Seçenekler

* **Stubborn Contract** (Spring Cloud Contract'ın devamı): üreticide sözleşmeden test, tüketicide WireMock stub'ı
* **Spring Cloud Contract 5.0.3**
* **Pact JVM** (tüketici odaklı sözleşme, pact dosyası)
* **OpenAPI'den sözleşme testi** (Specmatic)
* **Yalnızca OpenAPI ve oasdiff** (bugünkü durum)
* **WireMock kayıtları** (gerçek üreticiden kaydedilen yanıtlar)

## Karar

**Stubborn Contract 0.2.5**, YAML sözleşmeler.

Issue Spring Cloud Contract diyordu. Spring, Temmuz 2026'da onu Spring Cloud'dan çıkardı: release train'lerden
kaldırıldı, etkin train'lerde de bakımı bitti. Spring Cloud 2026.0.0'ın BOM'u onu artık yönetmez; son sürüm 5.0.3
(Haziran 2026). Proje, kurucularından birinin yönetiminde Stubborn Contract adıyla sürüyor: aynı sözleşme dili ve stub
runner, yeni koordinatlar (`sh.stubborn`), Apache 2.0, kütüphaneler ve Gradle eklentisi Maven Central'da.

1. **Sözleşme üreticide, tüketicinin adıyla:** `inventory-service/src/contractTest/resources/contracts/booking/*.yml`.
   Klasör "booking bunlara dayanıyor" der. Sözleşme yalnızca tüketicinin okuduğu alanları ve çevirdiği hata kodlarını
   yazar: teklifte `holdId`, `holderId`, `price`, `expiresAt`; satışta `holdId`, `price`, `soldAt`; hatada durum ve
   `errorCode`. Üretici başka alan ekleyebilir, sözleşmedekini değiştiremez.
2. **Üreticide sözleşmeden test üretilir** (`generateContractTests`, JUnit 5, MockMvc). Üretilen test servisin taban
   sınıfını miras alır: sözleşme klasörünün adından, web adaptörünün paketinde (`contracts/booking` →
   `com.reservation.inventory.adapter.in.web.BookingBase`). Taban sınıf `@WebMvcTest` ile denetleyicileri seçer, use
   case'leri sözleşmedeki kimliklere göre doldurur. İstek tüketicinin token'ıyla gider (`SERVICE`, `azp` =
   `booking-service`; platformun `AbstractProducerContractBase`'i); güvenlik zinciri, JSON biçimi ve hata işleyicisi
   gerçek olandır.
3. **Tüketici depo içinden okur.** build-logic, üreticilerin bu servis için yazdığı klasörleri
   (`../*/src/contractTest/resources/contracts/booking`) tüketicinin `contractTest` sınıf yoluna kopyalar
   (`copyProducerContracts`, `META-INF/com.reservation/<üretici>/<sürüm>/contracts`). Stub runner YAML'ı çalışırken
   WireMock stub'ına çevirir (`generateStubs = true`). Stub jar'ı yayınlanmaz, Maven deposu yok, build sırası yok.
   Kopya bir Gradle görevi: üreticinin sözleşmesi değişince tüketicinin testi yeniden çalışır.
4. **Tüketicinin testi yalnızca HTTP istemcisi** (`@ServiceClientContractTest`): Jackson, RestClient, HTTP Interface
   grupları ve platformun hata çevirisi (`RemoteProblemHandler`); veritabanı, Redis, güvenlik zinciri yok. Gerçek
   adaptör (`HttpInventoryHolds`, `HttpPayments`) stub'a gider: yanıtın okunması ve kodların booking'in kararına
   çevrilmesi sınanır. Token yok: OAuth2 istemcisi açılmaz; token `ServiceCallIT`'te sınanır (ADR-0041).
5. **Ayrı suite, ayrı sınıf yolu:** her serviste `contractTest` (build-logic `reservation.contract-test`,
   `reservation.spring-boot-service` uygular). Stubborn bu suite'i `test`'in üstüne kurar; build-logic bağı koparır.
   `test`'in sınıf yolundaki platform testFixtures'ı her Spring testine PostgreSQL bağlar
   (`ReservationPostgresContextCustomizerFactory`); sözleşme yardımcıları bu yüzden ayrı bir feature'da
   (`platform-starter` `contractTestFixtures`). Testcontainers `contractTest` sınıf yolunda yok.
6. **CI'da ayrı aşama:** servis işlerinde `./gradlew contractTest`, `build`'den önce. Docker'sızlığı sınıf
   yolu kanıtlar: `contractTestRuntimeClasspath`'te `org.testcontainers` varsa `contractTest` başlamadan düşer.
   `DOCKER_HOST`'u bozmak yetmezdi: Testcontainers yapılandırılan adresi bulamayınca yerel soketi dener (Windows'ta
   npipe, Linux runner'da `/var/run/docker.sock`) ve bağlanır. `check` da `contractTest`'e bağlı: yerelde
   `./gradlew build` onu da çalıştırır.
7. **Kapsam:** booking → inventory (6 uç nokta, 12 senaryo: üç türde teklif ve satış; `INV-BUS-0001`, `0006`, `0011`,
   `0012`, `0019`, `0020`) ve booking → payment (3 uç nokta, 6 senaryo: alındı, reddedildi, `PAY-BUS-0001`,
   `PAY-API-0001`, iade, liste). Sözleşme davranışı yazmaz: zaman aşımı, yeniden deneme, çağrı sayısı booking'in
   IT'lerinde, sahte servislerle kalır.

### Neden

* *Spring Cloud Contract 5.0.3* bugün çalışır ama bakımsız: güvenlik düzeltmesi gelmez, sürümü kendimiz sabitleriz.
  Stubborn'a geçiş yalnızca koordinat ve paket adı; şimdi geçmek, sonra geçmekten ucuz.
* *Pact* tüketici odaklı ve iyi bilinen bir yol; ama pact dosyasını tüketici üretir, üretici doğrular: iki build'in
  sırası ya da bir Pact Broker gerekir. Ayrıca hata kodları ve `errorCode` için örnek eşleştiriciler (matcher) yazılır;
  Stubborn'da sözleşme üreticinin deposunda, düz YAML.
* *Specmatic* ve *yalnızca OpenAPI*: belge zaten var, oasdiff kırıcı değişikliği gösterir. Ama belge "booking hangi
  alanı okuyor, hangi kodu çeviriyor"u söylemez; booking'in istemci kayıtları belgeye bağlı değil. Sözleşme testi
  tüketicinin gerçek kodunu sınar.
* *WireMock kayıtları* tüketiciyi hızlandırır ama üreticiyi doğrulamaz: kayıt eskir, kimse fark etmez.

## Sonuçlar

* İyi: inventory sözleşmedeki bir alanı değiştirirse kendi build'i düşer; sözleşmeyi de değiştirirse booking'in build'i
  düşer. CI her push'ta bütün projeleri çalıştırdığı için ikisi aynı PR'da görünür.
* İyi: Docker'sız ve hızlı (üreticilerde 18, tüketicide 11 test, her biri saniyeler içinde); servisleri birlikte çalıştırmak
  gerekmez.
* İyi: hata kodlarının çevirisi, sahte değil gerçek üreticinin yanıtıyla sınanır.
* Kötü: Stubborn genç (0.2.x) ve tek bir kişinin önderliğinde; Spring Boot 4.2 resmi olarak yazılmıyor (4.1 ile
  sınanmış). Burada ölçüldü: Boot 4.2.0, Gradle 9.9.4, Java 25 ile çalışıyor.
* Kötü: stub runner'ın `stubs://file://` adresi Windows'ta çalışmıyor (yolu `/C:/...` diye açıyor). Bu yüzden klasör
  doğrudan okunmuyor, sınıf yoluna kopyalanıyor.
* Kötü: YAML'daki sayının ölçeği stub'da kaybolur (`250.00` → `250.0`). Tüketici tutarı değerle karşılaştırır; üretici
  testi de sayıyı sayı olarak sınar. Tutarı metin olarak döndüren bir API'de bu fark sözleşmede görünmezdi.
* **Güncelleme (2026-12-21, [ADR-0071](0071-jackson-3-json-politikasi-cok-bicimli-govde.md)):** ölçek kaybı Jackson'da
  değil, yalnızca stub'da: servisin kendisi `250.00` yazar (ölçüldü). Platformun JSON politikası tutarın dize olarak
  gelmesini (`"250.00"`) reddeder; sözleşmelerde tutar sayı kalmalı.
* Kötü: sözleşmedeki kimlikler (UUID'ler) taban sınıfta ve tüketicinin testinde elle tekrar edilir.
* Kötü: booking'in IT'lerindeki sahte servisler (`FakeInventory`, `FakePayment`) kaldı; biçimleri sözleşmeden
  türemiyor. Sözleşme biçimi, sahteler davranışı (yavaşlık, çağrı sayısı, reddedilen satış) sınar.

## Doğrulama

Ölçüldü (2026-12-18, Stubborn Contract 0.2.5, Spring Boot 4.2.0, Gradle 9.9.4, Java 25):

| Ne | Sonuç |
|---|---|
| inventory `contractTest` | üretilen `BookingTest` 12 test, 6,6 saniye; Docker yok |
| payment `contractTest` | üretilen `BookingTest` 6 test, 9,2 saniye |
| booking `contractTest` | `InventoryContractTest` 5 test (20,6 saniye, stub runner'ın ilk açılışı dahil), `PaymentContractTest` 6 test (2,5 saniye) |
| `contractTestRuntimeClasspath` | Testcontainers girdisi 0 (bağ koparılmadan önce: PostgreSQL ve Redis kapları açılıyordu) |
| Birim ve IT testleri | değişmedi: platform 202 + 84, inventory 245 + 214, payment 69 + 104, booking 85 + 112, notification 29 + 84, gateway 29 + 47 |
| PIT | değişmedi: platform 53/55, inventory 264/265, payment 23/23, booking 47/47 |
| OpenAPI belgeleri ve göçler | değişmedi; sözleşme mevcut API'yi yazar |
| notification, gateway | `contractTest` görevi var, sözleşmesi yok: boş geçer (`failOnNoContracts = false`) |

Geliştirme sırasında bulunanlar:

| Sorun | Düzeltme |
|---|---|
| Klasör `contracts/booking-service` iken taban sınıf `Booking_serviceBase` adını aldı | klasör tüketicinin kısa adı: `contracts/booking` → `BookingBase` |
| `stubs://file://...` Windows'ta `InvalidPathException` (`/C:/...`) | sözleşmeler `copyProducerContracts` ile sınıf yoluna kopyalanır, `CLASSPATH` kipiyle okunur |
| Koşan stub'ın portu `stubrunner.runningstubs.*` ile çözülmedi | Stubborn'da önek `stubborn.contract.stubrunner.runningstubs.<artifactId>.port` |
| Tüketici `250.00` bekledi, stub `250.0` döndü | tutarlar `BigDecimal::compareTo` ile karşılaştırılır |
| `contractTest` Docker'a bağlandı: PostgreSQL ve Redis kapları açıldı | `contractTest*` yapılandırmalarının `test*`'ten miras bağı koparıldı, sınıf yolu yeniden kuruldu; yardımcılar ayrı feature'da |
| `DOCKER_HOST=tcp://127.0.0.1:1` ile bağ koparılmamış `contractTest` de geçti: Testcontainers yapılandırılan adrese bağlanamayınca npipe'ı denedi, Docker Desktop'a bağlandı | CI'daki `DOCKER_HOST` kaldırıldı; `contractTest` sınıf yolunda `org.testcontainers` görürse başlamadan düşer |
| Checkstyle üretilen testi düşürdü (yöntem adları `validate_...`, yıldızlı import) | üretilen kaynak Checkstyle'dan, `build/**` Spotless'tan çıkarıldı |
| Configuration cache betik nesnesini saklayamadı (dışlama lambdası betiğin değişkenine başvuruyordu) | değişken görev bloğunun içinde yerel |
| `@WebMvcTest` dilimi `IdempotencyKey` parametresini çözemedi (payment'ın `POST /payments`'ı) | `ReservationIdempotencyWebAutoConfiguration` web dilimine kaydedildi |

Kır ve gör:

| Bozma | Sonuç |
|---|---|
| inventory `HoldQuoteResponse.expiresAt` → `expiresOn`, sözleşme aynı | inventory `contractTest` 3/12 düştü: üç türün teklif senaryosu (`validate_quote*Hold`) |
| Üstüne sözleşme de değişti | inventory 12/12 geçti; booking `InventoryContractTest.theQuoteOfEachKindIsRead` düştü (`NullPointerException: expiresAt`) |
| booking satış gövdesi `holderId` → `holder` | booking 2/11 düştü (`eachKindIsSold`, `aSaleThatLostItsPlacesIsSoldOut`): stub eşleşmedi, `PLT-API-0002` |
| booking `INV-BUS-0006`'yı çevirmeyi unuttu | booking 1/11 düştü (`aMissingHoldEventOrResourceIsAMissingHold`: `PLT-API-0002`, beklenen `BKG-BUS-0001`) |
| `contractTest`'in `test`'ten miras bağı geri geldi | `contractTest` başlamadan düştü: Testcontainers'ın 5 modülü sınıf yolunda; configuration cache yeniden kullanılınca da |
| Aynısı korumasız, `DOCKER_HOST=tcp://127.0.0.1:1` ve ortamdan strateji ile | geçti (beklenen düşmesiydi): Testcontainers npipe'a döndü, Docker Desktop'a bağlandı |

## Seçeneklerin Artı ve Eksileri

### Stubborn Contract

* İyi: Spring Cloud Contract'ın dili ve stub runner'ı, bakımlı; Gradle eklentisi `contractTest` suite'ini kurar.
* İyi: hem üreticide test hem tüketicide stub tek sözleşmeden.
* Kötü: genç proje, küçük topluluk; belgeler yer yer eski koordinatları anlatıyor.

### Spring Cloud Contract 5.0.3

* İyi: en çok örneği ve belgesi olan sürüm.
* Kötü: bakımı bitti; Spring Cloud BOM'u yönetmiyor.

### Pact JVM

* İyi: tüketici odaklı; sağlayıcı doğrulaması Spring 7 / Boot 4 için var (`au.com.dius.pact.provider:spring7`).
* Kötü: pact dosyası tüketicide üretilir; üreticinin doğrulaması tüketicinin build'ine bağlı ya da Broker ister.

### OpenAPI'den sözleşme testi (Specmatic)

* İyi: tek kaynak OpenAPI; yeni bir sözleşme dili yok.
* Kötü: tüketicinin neye dayandığını söylemez; projeye yeni bir araç ve çalışma biçimi getirir.

### Yalnızca OpenAPI ve oasdiff

* İyi: zaten var (ADR-0015), ek bir şey yok.
* Kötü: tüketicinin istemci kodu sınanmaz; hata kodlarının çevirisi elle yazılmış sahtelere dayanır.

### WireMock kayıtları

* İyi: gerçek yanıt; tüketicinin testi hızlı.
* Kötü: üretici doğrulanmaz, kayıt eskir.

## Daha Fazla Bilgi

* Spring, Spring Cloud Contract'ın Stubborn'a devri (6 Temmuz 2026):
  <https://spring.io/blog/2026/07/06/spring-cloud-contract-transition-to-stubbornsh/>
* Stubborn Contract: <https://docs.stubborn.sh/contract/>, <https://github.com/stubborn-sh/stubborn-contract>
* Stubborn, Gradle eklentisi: <https://docs.stubborn.sh/contract/reference/gradle-plugin.html>
* Stubborn, stub runner: <https://docs.stubborn.sh/contract/reference/stub-runner.html>
* Stubborn, YAML sözleşmeler: <https://docs.stubborn.sh/contract/reference/yaml-contracts.html>
* Spring Cloud Contract'tan geçiş: <https://docs.stubborn.sh/contract/migration/from-spring-cloud-contract>
* Pact JVM: <https://docs.pact.io/implementation_guides/jvm/readme>; Spring 7 sağlayıcısı:
  <https://central.sonatype.com/artifact/au.com.dius.pact.provider/spring7/>
* Specmatic, sözleşme testleri: <https://docs.specmatic.io/documentation/contract_tests.html>
* WireMock, kayıt ve oynatma: <https://wiremock.org/docs/record-playback/>
* Martin Fowler, Contract Test: <https://martinfowler.com/bliki/ContractTest.html>
* İlgili: ADR-0005 (bağımsız build'ler), ADR-0015 (OpenAPI ve oasdiff), ADR-0041 (servisler arası çağrı), ADR-0042,
  ADR-0046, ADR-0047; issue #5.
* **Güncelleme (2026-12-21, [ADR-0072](0072-kafka-avro-olaylar-bildirim.md)):** mesaj sözleşmeleri de Stubborn'la, Docker'sız: booking'in
  `contracts/notification/*.yml`'ı (`outputMessage`, `metadata.kafka.avro.schema`) üreticide yayıncının çıktısına karşı
  (`NotificationBase`: broker yerine şablon yakalar), tüketicide stub runner'ın Avro'ya çevirdiği gövde dinleyiciye karşı
  (`BookingEventsContractTest`) sınanır. Stub runner'ın Kafka doğrulayıcısı (`KafkaAvroContractVerifierConfiguration`,
  Confluent serializer'ı) iki dilimde de kapalı. Stubborn'un JSON'dan Avro'ya çevirisi birleşimde ilk uyan dalı seçer ve
  fazla alanı yok sayar: adet ayrımı (`QuantityAllocation`) slot dalına düşer; sözleşmeler slot ve aralık, adet birim ve
  entegrasyon testinde.
* **Güncelleme (2026-12-22, [ADR-0074](0074-saga-koreografi.md)):** mesaj sözleşmeleri üç yönde (booking, payment, inventory birbirinin olaylarını
  tüketir). Üretici tarafı platformda (`ProducerMessagingContract`, `SentMessages`), tüketici tarafı `ConsumerMessages`.
  Birleşimin dal sorunu çözüldü: `ConsumerMessages.strict` dalı gövdenin anahtarlarıyla seçer (dalın alanları bütün
  anahtarları kapsamalı); adet ayırması da sözleşmede (inventory'nin satış sözleşmesi). payment'ın `createPayment` HTTP
  sözleşmesi kalktı.
