# step-05.15: Sağlayıcı kimliği kaynakta

Karar: [ADR-0057](../adr/0057-saglayici-kimligi-kaynakta.md) · Araştırma:
[backoffice ve rapor için analitik veritabanı](../research/backoffice-ve-rapor-analitik-veritabani.md) · İlgili:
[ADR-0046](../adr/0046-rezervasyon.md) (teklif), [ADR-0047](../adr/0047-odeme-ve-idempotency-key.md) (ödeme),
[ADR-0048](../adr/0048-sozlesme-testi.md) (sözleşme) · Issue: #23

## Bu adımda ne yaptık?

Raporlamanın (step-14) en önemli ön koşulunu kaynağa taşıdık. PROVIDER rolündeki kullanıcı yalnızca kendi satışlarını
görecek; kapsamın anahtarı `provider_id = sub`. Bu anahtar şimdiye kadar yalnızca inventory'de duruyordu. Artık her
rezervasyon ve her ödeme kendi sağlayıcısını taşıyor.

* **Teklif sağlayıcıyı taşır.** inventory'nin teklifi (`HoldQuoteResponse`) `providerId` alanını döner. Slot ve adette
  bu, etkinliğin sağlayıcısıdır; aralıkta kaynağın sahibi.
* **booking yazar ve iletir.** Rezervasyon sağlayıcıyı tekliften alır (`booking.provider_id`, V5) ve ödeme isteğiyle
  payment'a iletir (`payment.provider_id`, V3). Alan iki serviste de yanıtta görünür.
* **Eski satırlar doldurulur.** booking'in Quartz işi (`provider-backfill`, saatte bir), kapanmış eski rezervasyonların
  sağlayıcısını inventory'den alır. Önce o rezervasyonun ödemelerine, sonra rezervasyona yazar.
* **Dağıtım sırası serbest.** Teklifte alan yoksa (eski inventory) rezervasyon yine açılır; sağlayıcıyı doldurma işi
  sonra yazar.
* **Yalnızca ekleme.** OpenAPI'de kırıcı değişiklik yok, sözleşmeler genişledi. Smoke testi rezervasyonun sağlayıcısını
  denetler.

```text
inventory-service/.../domain/HoldQuote.java                     providerId: etkinliğin sağlayıcısı ya da kaynağın sahibi
inventory-service/.../application/service/*HoldService.java     quote(): değeri doldurur
inventory-service/.../adapter/in/web/EventController.java       GET /events/{id}: SERVICE de okur
inventory-service/.../adapter/in/web/ResourceController.java    GET /resources/{id}: SERVICE de okur
inventory-service/src/contractTest/.../contracts/booking/       teklifte providerId; getEvent.yml, getResource.yml
booking-service/src/main/resources/db/migration/V5__booking_provider.sql
booking-service/.../domain/Booking.java, HoldQuote.java         providerId (geçişte boş olabilir)
booking-service/.../application/service/ProviderBackfillService.java  doldurma: önce payment, sonra rezervasyon
booking-service/.../adapter/in/scheduling/ProviderBackfillJob.java    Quartz, tekrarlayan, saatte bir
booking-service/.../adapter/out/inventory/HttpInventoryHolds.java     providerOf(): etkinlik ya da kaynak
booking-service/.../adapter/out/payment/HttpPayments.java       ödeme isteğinde providerId; assignProvider()
payment-service/src/main/resources/db/migration/V3__payment_provider.sql
payment-service/.../adapter/in/web/PaymentController.java       POST /payments/provider-assignments (deprecated)
payment-service/src/contractTest/.../contracts/booking/         ödeme isteğinde providerId; assignProvider.yml
platform-starter/.../openapi/AuthorizationOperationCustomizer   hasAnyRole(...) da çözülür
platform-starter/src/contractTestFixtures/.../AbstractProducerContractBase  servis token'ının sub'ı UUID
infra/smoke/smoke.sh                                            rezervasyonun sağlayıcısı = etkinliğin sağlayıcısı
```

## Öğrenilecekler

### Güvenlik anahtarı neden kaynakta?

Raporlamada "Orhan yalnızca kendi gelirini görür" kuralının uygulanması için her satırda Orhan'ın kimliği olmalı. Bu
adımdan önce bir ödemenin hangi sağlayıcıya ait olduğunu bulmak üç adım gerektiriyordu:

```text
payment.booking_id → booking.event_id ya da resource_id → inventory'de event.provider_id ya da resource.owner_id
```

Bu üç tablo üç ayrı şemada duruyor. Servis başına şema kuralı (ADR-0022) bu birleştirmeyi veritabanında yasaklıyor.
Birleştirmeyi okuma modeline bırakmak da sorunlu. Olaylar servisler arasında sıralı gelmez; ödeme olayı rezervasyon
olayından önce gelirse, okuma modeli o ödemenin kime ait olduğunu bilemez ve olayı bekletmek zorunda kalır. Güvenlik
anahtarı bir birleştirmenin sonucuna bağlı kalır. Kaynakta tutmak bu sorunu baştan ortadan kaldırır.

### Kim satıyor?

| Tür | Sağlayıcı | Neden |
|---|---|---|
| Slot, adet | etkinliğin `providerId`'si | Etkinliği açan satar. Kaynağın sahibi başka biri olabilir |
| Aralık | kaynağın `ownerId`'si | Doğrudan kiralamada satan kaynağın sahibidir |

inventory bu farkı biliyor, booking bilmiyor. Bu yüzden değer teklifle gelir; booking sağlayıcıyı kendisi hesaplamaz.

### Genişlet, doldur, daralt

Bir sütunu `NOT NULL` yapmanın güvenli yolu üç aşamadan geçer
([Parallel Change](https://martinfowler.com/bliki/ParallelChange.html)):

| Aşama | Bu projede | Ne zaman |
|---|---|---|
| Genişlet | `provider_id uuid` boş olabilir; yeni satırlar dolu yazılır | step-05.15 (V5, V3) |
| Doldur | `ProviderBackfillService` eski satırları inventory'ye sorarak yazar | step-05.15'ten itibaren, saatte bir |
| Daralt | `NOT NULL`; iş ve geçiş uç noktası kaldırılır | step-08.2'nin ilk göçü |

Daraltma neden aynı adımda yapılmıyor? Göç, servis açılırken uygulanır. O anda eski satırlar daha doldurulmamış olur,
`set not null` de hata verir. İkinci bir neden daha var: rolling update sırasında eski kodun kopyaları göçten sonra da
çalışmaya devam eder ve sağlayıcısız satır yazar. Yani eski satırları "göçten önce yazılanlar" diye bir zaman sınırıyla
ayırmak mümkün değil.

### Doldurmada sıra: önce ödeme, sonra rezervasyon

Rezervasyonun `provider_id`'si "bu rezervasyon doldu" işaretidir. Doldurma işi her turda sağlayıcısı boş olan
rezervasyonları arar; işaret bir kez yazılınca o rezervasyon bir daha gezilmez.

```java
// ProviderBackfillService.fill
payments.assignProvider(booking.id(), provider.get());          // 1: ödemeler
return bookings.assignProvider(booking.id(), provider.get());   // 2: işaret
```

Sıra ters olsaydı ve payment'a ulaşılamasaydı, rezervasyon işaretlenir ama ödemeleri boş kalırdı. Bir sonraki tur o
rezervasyonu artık aramadığı için ödemeler hiç doldurulmazdı. "Kır ve gör"de bu senaryo bir testle düşürülüyor.

Ödeme bekleyen rezervasyon neden bekletiliyor? Ona hâlâ yeni bir ödeme açılabilir ve bu ödeme de sağlayıcısız gider,
çünkü rezervasyonda değer yok. Rezervasyon kapandığında (ödendi ya da düştü) ödemeleri artık bellidir; ikisi birlikte
doldurulur.

### Bağımlılık yönü

payment'ın eski satırlarını doldurmanın iki yolu vardı: payment booking'e sorar ya da booking payment'a yazdırır. İlki
yeni bir yön açar ve servisleri döngüye sokar (booking → payment → booking). İkincisi var olan yönde akar:

```text
booking → inventory   teklif, satış; şimdi: tek etkinlik, tek kaynak (SERVICE)
booking → payment     ödeme, iade, ödemeler; şimdi: POST /payments/provider-assignments (deprecated)
```

Geçiş uç noktası OpenAPI'de `deprecated: true` olarak işaretli. Daraltmada kaldırıldığında oasdiff bunu kullanımdan
kalkmış bir uç noktanın silinmesi olarak görür.

### Tolerant reader

booking'in okuduğu `Quote.providerId` boş olabilir. inventory'den önce dağıtılan booking, eski inventory'den sağlayıcısız
teklif alır. Rezervasyon yine açılır, sağlayıcısını doldurma işi sonra yazar
([Tolerant Reader](https://martinfowler.com/bliki/TolerantReader.html)). Ters yönde de sorun yok: eski booking, yeni
inventory'nin teklifindeki fazladan alanı okumaz; Jackson tanımadığı alanı yok sayar. booking'in istemci kayıtları
zaten böyle çalışıyor: `PaymentClient.Payment` payment yanıtının on alanından yalnızca üçünü okur.

Sözleşme ise alanı açıkça yazar. inventory alanı döndürmeyi bırakırsa testler düşer.

### `ProviderId` ve ödeme sağlayıcısı

payment'ta "provider" kelimesi şimdiye kadar ödeme sağlayıcısı anlamına geliyordu (`PaymentProvider`,
`provider_reference`). Yeni sütunun adı yine de `provider_id`, çünkü raporlamanın kapsam kuralı ve olay alanı bütün
servislerde aynı adı istiyor. Karışmasın diye ayrım her yerde yazılı: göçte, `Payment` kaydının belgesinde ve OpenAPI
açıklamasında ("ödeme sağlayıcısı değil").

## Java özellikleri

* **Record'lar (JEP 395)**: `ProviderBackfillService.Place` iki türü (etkinlik, kaynak) tek bir anahtara indirir. Aynı
  etkinliğin slot ve adet rezervasyonları aynı yere düşer ve inventory'ye bir kez sorulur.
* **`switch`'te desen eşleme (JEP 441)**: `HttpInventoryHolds.providerOf` ve `Place.of`, mühürlü `HoldRef`'in üç türünü
  `default` olmadan ayırır. Yeni bir tür eklenirse derleyici bu yerleri gösterir.
* **Adsız değişken (JEP 456)**: `providers.computeIfAbsent(place, _ -> inventory.providerOf(booking.hold()))`. Anahtar
  zaten elde olduğu için lambda'nın parametresi kullanılmıyor.
* **Sıralı koleksiyonlar (JEP 431)**: `page.getLast().id()` bir sonraki sayfanın imleci olur.
* **Metin blokları (JEP 378)**: doldurma sorgusu ve payment'ın koşullu `update`'i.

## Kendin dene

```bash
# Altyapı ve servisler
docker compose -f infra/compose.yaml -f infra/compose.apps.yaml up -d --wait

# Smoke: rezervasyonun sağlayıcısı etkinliğin sağlayıcısı
infra/smoke/smoke.sh

# Doldurma, uçtan uca: sağlayıcısız eski satırlar SQL ile yazılır, iş beklenmeden çalıştırılır
cd booking-service && ./gradlew integrationTest --tests '*ProviderBackfillIT'

# Sözleşmeler: üreticiler ve tüketici
cd inventory-service && ./gradlew contractTest
cd payment-service && ./gradlew contractTest
cd booking-service && ./gradlew contractTest
```

## Ölçüm

### Sözleşmede kırıcı değişiklik yok

CI'ın betiği (`.github/scripts/openapi-breaking.sh`), bu adımdan önceki commit'in sözleşmelerine karşı yerelde
çalıştırıldı (oasdiff 1.45.0):

```text
api-gateway: kırıcı değişiklik yok.
booking-service: kırıcı değişiklik yok.
inventory-service: kırıcı değişiklik yok.
notification-service: kırıcı değişiklik yok.
payment-service: kırıcı değişiklik yok.
```

`oasdiff changelog` ile değişikliklerin hepsi bilgi düzeyinde (`0 error, 0 warning`):

| Servis | Değişiklik | Ne |
|---|---|---|
| inventory | 3 | üç teklif yanıtına zorunlu `providerId` (`response-required-property-added`) |
| booking | 5 | rezervasyon yanıtlarına isteğe bağlı `providerId` |
| payment | 7 | ödeme isteğine ve yanıtlarına isteğe bağlı `providerId`; yeni uç nokta `POST /payments/provider-assignments` |

Yanıta zorunlu alan eklemek istemciyi bozmaz: eski istemci alanı okumaz. İsteğe zorunlu alan eklemek bozardı. Bu
yüzden payment'ın `CreatePaymentRequest.providerId`'si isteğe bağlı; eski booking alanı göndermeden ödeme açabilir.

### Testler

Her servis `./gradlew build` ile sırayla (birim, sözleşme, entegrasyon, mimari, PIT, kapsam kapısı):

| Proje | Birim | Sözleşme | Entegrasyon | Satır | Dal | PIT |
|---|---|---|---|---|---|---|
| inventory-service | 227 | 16 (+4) | 255 | 1604/1625 (%98.7) | 388/407 (%95.3) | 264/265 |
| booking-service | 79 | 13 (+2) | 164 (+3) | 485/498 (%97.4) | 170/174 (%97.7) | 58/58 |
| payment-service | 52 | 7 (+1) | 148 (+3) | 245/248 (%98.8) | 35/37 (%94.6) | 24/24 |
| platform-starter | 278 | | | 1428/1473 (%96.9) | 398/437 (%91.1) | 53/58 |

Parantez içindekiler bu adımda eklenen sözleşme ve entegrasyon testleri. booking'in PIT satırında bir mutant
zaman aşımıyla yakalandı (`while (page.size() == PAGE)` tersine dönünce döngü bitmiyor); PIT bunu öldürülmüş
sayar. inventory'de hayatta kalan tek mutant bu adımdan önce de vardı: `QuantityHoldService.availability`'de
yalnızca uyarı yazan bir dal.

İki boşluk ölçümle bulundu:

* **booking**: PIT, `fill`'in her zaman `true` döndüğü mutantı öldüremedi. Sayaç, satırı okuma ile yazma arasında
  başkası doldurduğunda da artıyordu ve bunu ölçen bir test yoktu. `aBookingFilledMeanwhileIsNotCounted` bu yarışı
  kuruyor: koşullu `update` satır bulamaz, sayaç artmaz.
* **payment**: satır kapsamı %98.7'den %96.0'a düştü. Geçiş uç noktası ve `assignProvider` sorgusu yalnızca sözleşme
  testinde çalışıyordu; sözleşme testi kapsama sayılmıyor. `PaymentApiIT`'e üç test geldi: sağlayıcı ödemeyle saklanır;
  eski ödemeler doldurulur, dolu olan değişmez, başka rezervasyonunkine dokunulmaz; uç noktayı yalnızca servis çağırır ve
  iki kimlik de zorunludur. Kapsam %98.8'e çıktı.

### Smoke

`infra/smoke/smoke.sh`'a bir denetim eklendi: rezervasyonun `providerId`'si, aynı akışta açılan etkinliğin
`providerId`'sine eşit olmalı. Betik shellcheck'ten temiz geçiyor.

### CI

CI (4214259) yeşil: kalite kapısı, sekiz build, beş imaj, compose ve kind smoke'u. Yeşile üç koşuda ulaşıldı:

1. SonarQube Cloud'un kapısı düştü. Neden customizer'ın ilk rol deseniydi (`java:S5998`, Bulunanlar'da).
2. Düzeltmeden sonra iki iş bu adımla ilgisiz biçimde düştü; yalnızca düşen işler yeniden çalıştırıldı:
   * `SlotHoldFallbackIT.noDatabaseConnectionIsHeldWhileTheStoreIsCalled`: Redis beklenirken etkin bağlantı sayısı
     sıfır değildi. Ölçüm bütün havuzu sayıyor; arka planda bağlantı alan bir iş (Quartz) da aynı anda sayılabilir.
   * kind smoke'u, ikinci ödemede 502 (`PLT-API-0001`): payment ödemeyi almıştı, ama yanıtı booking'in 2 saniyelik okuma
     zaman aşımını geçti. payment pod'ları smoke'tan yaklaşık 30 saniye önce açılmıştı; bu, soğuk JVM'nin ilk ödemesiydi.
3. Yeniden denemede ikisi de geçti.

İkisi de kalıcı bir düzeltme istiyor: ilkinde ölçümü yalnızca isteğin thread'ine bağlamak, ikincisinde smoke'tan önce
ısınma ya da payment için daha uzun okuma süresi. Bu düzeltmeler bu adımın kapsamında değil.

## Kır ve gör

Her deney bir satırı bozdu, ilgili testi çalıştırdı ve dosyayı geri yükledi.

### 1. inventory alanı döndürmeyi bırakır (üretici)

`HoldQuoteResponse.providerId`'nin üstüne `@JsonIgnore` eklendi: alan kodda duruyor ama yanıta yazılmıyor.

```text
$ cd inventory-service && ./gradlew contractTest
BookingTest > validate_quoteSlotHold() FAILED
BookingTest > validate_quoteRangeHold() FAILED
BookingTest > validate_quoteQuantityHold() FAILED
  IllegalStateException: Parsed JSON [{"holdId":"019b1c3e-...","holderId":"4444...","price":{...},"expiresAt":"..."}]
  doesn't match the JSON path [$[?(@.['providerId'] == '11111111-1111-4111-8111-111111111111')]]
16 tests completed, 3 failed
```

Sözleşmeyi booking yazdı; inventory onu kırınca kendi build'i düşüyor, booking'e daha ulaşmadan.

### 2. Sözleşmeden alan çıkar (tüketici)

`quoteSlotHold.yml`'den `providerId` satırı silindi. Bu kez booking'in sözleşme testi, inventory'nin stub'ından gelen
yanıtı okuyor:

```text
$ cd booking-service && ./gradlew contractTest
InventoryContractTest > theQuoteOfEachKindIsRead() FAILED
  Expecting actual: HoldQuote[holdId=..., holderId=..., providerId=null, price=..., expiresAt=...]
  to be equal to:   HoldQuote[..., providerId=11111111-1111-4111-8111-111111111111, ...]
```

Tolerant reader'ın bedeli bu: üretimde boş sağlayıcı kabul ediliyor, ama sözleşme alanın gelmesini şart koşuyor.
Kabul ölçütündeki "inventory `providerId` dönmezse booking'in sözleşme testi düşer" deneyi bu.

### 3. Doldurmada sıra ters

`ProviderBackfillService.fill` önce rezervasyona, sonra ödemelere yazacak şekilde değiştirildi:

```text
$ ./gradlew test --tests '*ProviderBackfillServiceTest'
ProviderBackfillServiceTest > anUnreachablePaymentLeavesTheBookingForTheNextRun() FAILED
  expected: null
   but was: 0801e7b0-f78e-4654-9fcf-6f6ecf260345
```

payment'a ulaşılamadı, ama rezervasyon işaretlendi. Bir sonraki tur onu artık bulmaz; ödemeleri sağlayıcısız kalırdı.

### 4. Ödeme bekleyen de doldurulur

Doldurma sorgusundan `status <> 'PENDING_PAYMENT'` çıkarıldı. Birim testi bunu yakalamaz, çünkü sahte depo süzmeyi
kendisi yapıyor. Gerçek SQL'i entegrasyon testi sınıyor:

```text
$ ./gradlew integrationTest --tests '*ProviderBackfillIT'
ProviderBackfillIT > oldBookingsGetTheProviderOfTheirPlace() FAILED
3 tests completed, 1 failed
```

### 5. Servis etkinliği okuyamaz

`EventController.get`'in yetkisi `hasRole('CUSTOMER')`'a geri alındı:

```text
$ cd inventory-service && ./gradlew contractTest
BookingTest > validate_getEvent() FAILED          expected: 200  but was: 403
BookingTest > validate_getEventNotFound() FAILED  expected: 404  but was: 403
```

Yetki kuralı da sözleşmenin parçası: doldurma işi servis token'ıyla soruyor.

### 6. booking sağlayıcıyı zorunlu tutar

booking'in `HoldQuote`'una `requireNonNull(providerId)` eklendi:

```text
$ ./gradlew test --tests '*BookingTest'
BookingTest > aQuoteWithoutAProviderStillOpensABooking() FAILED
  java.lang.NullPointerException: providerId
```

Böyle bir booking, inventory'den önce dağıtılırsa eski teklifle hiç rezervasyon açamazdı. Dağıtım sırası serbest
kalmasın diye alan boş olabilir; zorunluluk daraltmada (step-08.2) gelir.

### Bulunanlar

* **`hasAnyRole` OpenAPI'de kayboluyordu.** Platformun `AuthorizationOperationCustomizer`'ı yalnızca `hasRole('X')`
  biçimini çözüyordu. `hasAnyRole('CUSTOMER', 'SERVICE')` yazılınca açıklamada ham ifade görünüyor,
  `x-required-roles` hiç yazılmıyordu. Artık birden çok rolün ulaştığı rollerin birleşimi yazılıyor; bilinmeyen rol
  korunuyor. İki yeni test bunu sınıyor.
* **İlk desen kalite kapısından geçmedi.** Rol listesini tek bir düzenli ifadeyle okumak için yazılan desen,
  `('A'(?:\s*,\s*'B')*)`, CI'da SonarQube Cloud'un kapısını düşürdü (`java:S5998`, güvenilirlik notu C). Java, bir
  grubun tekrarını özyinelemeyle eşler; çok uzun bir listede yığın taşabilir. Desen artık yalnızca parantezin içini
  alıyor; liste virgülle bölünüyor ve her öğe ayrı denetleniyor. Tırnaksız öğe içeren liste, rol listesi sayılmıyor ve
  olduğu gibi yazılıyor; bunu da bir test sınıyor.
* **Error Prone 2.53.0 çöküyor.** `StringConcatToTextBlock` denetimi, `UUID.fromString(...)` sabitinin hemen ardından
  gelen Javadoc'ta (`/** ... */`) `NoSuchElementException` ile düşüyor (`Iterables.getLast`). Bu iki yerde görüldü:
  inventory'nin `BookingBase`'i ve booking'in `InventoryContractTest`'i. Geçici çözüm olarak Javadoc satır yorumuna
  çevrildi; kök neden araştırılmadı.
* **Servis token'ının `sub`'ı.** Sözleşme tabanının servis token'ında `sub` istemci kimliğiydi (`booking-service`).
  Keycloak'ta servis hesabının `sub`'ı bir UUID'dir. `AuthenticatedUser`'ı çözen bir uç nokta (etkinliği okumak) servis
  token'ıyla çağrılınca kimlik UUID olarak çözülemiyordu. Taban artık istemci kimliğinden türeyen sabit bir UUID
  kullanıyor.
