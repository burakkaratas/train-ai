# step-05.8: Servisler arası HTTP sözleşmesi, Stubborn Contract

Karar: [ADR-0048](../adr/0048-sozlesme-testi.md) · Servis çağrısı: [ADR-0041](../adr/0041-servisler-arasi-cagri.md) ·
Teklif: [ADR-0046](../adr/0046-rezervasyon.md) · Satış: [ADR-0042](../adr/0042-satis-onayi.md) ·
Ödeme: [ADR-0047](../adr/0047-odeme-ve-idempotency-key.md) · OpenAPI: [ADR-0015](../adr/0015-api-belgesi-openapi-springdoc.md)

## Bu adımda ne yaptık?

booking iki servisi çağırıyor: inventory'den teklif ve satış, payment'tan ödeme, iade ve ödeme listesi. Şimdiye kadar
booking'in testleri bu servislerin elle yazılmış sahteleriyle konuşuyordu; inventory bir alanın adını değiştirse kimse
fark etmezdi. Artık iki taraf aynı sözleşmeye bağlı ve bu build sırasında, Docker'sız sınanıyor.

```text
inventory-service/src/contractTest/resources/contracts/booking/*.yml    booking'in inventory'den beklediği (12 senaryo)
inventory-service/src/contractTest/java/.../adapter/in/web/BookingBase  üreticinin tarafı: @WebMvcTest, sahte use case'ler
payment-service/src/contractTest/resources/contracts/booking/*.yml      booking'in payment'tan beklediği (6 senaryo)
payment-service/src/contractTest/java/.../adapter/in/web/BookingBase
booking-service/src/contractTest/java/.../InventoryContractTest         booking'in istemcisi, inventory'nin stub'ına karşı
booking-service/src/contractTest/java/.../PaymentContractTest           booking'in istemcisi, payment'ın stub'ına karşı
platform-starter/src/contractTestFixtures/                              AbstractProducerContractBase, @ServiceClientContractTest
infra/build-logic/.../reservation.contract-test.gradle.kts              contractTest suite'i, sözleşmelerin kopyası
.github/workflows/ci.yml                                                "Sözleşme testleri" aşaması, Docker'sız
```

1. **Araç: Stubborn Contract.** Issue Spring Cloud Contract diyordu. Spring onu Temmuz 2026'da Spring Cloud'dan çıkardı;
   devamı Stubborn Contract (aynı dil, yeni koordinatlar `sh.stubborn`). Spring Boot 4.2'de çalıştığını bu adımda ölçtük.
2. **Sözleşme üreticide, tüketicinin adıyla.** `contracts/booking` klasörü "booking bunlara dayanıyor" der. İçinde
   yalnızca booking'in okuduğu alanlar (teklifte `holdId`, `holderId`, `price`, `expiresAt`) ve booking'in kendi
   kararına çevirdiği hata kodları (`INV-BUS-0012` → `BKG-BUS-0001` gibi) var.
3. **Üreticide sözleşmeden test üretilir.** `generateContractTests` her senaryo için bir test yazar (`BookingTest`); test
   `BookingBase`'i miras alır. Taban sınıf `@WebMvcTest` ile gerçek denetleyicileri, güvenlik zincirini ve hata
   işleyicisini açar; use case'ler sözleşmedeki kimliklere göre yanıt verir.
4. **Tüketici sözleşmeyi depo içinden alır.** build-logic, üreticilerin `contracts/booking` klasörlerini booking'in
   test sınıf yoluna kopyalar; stub runner YAML'ı çalışırken WireMock stub'ına çevirir. Stub jar'ı yayınlanmaz, build
   sırası yok.
5. **Tüketicinin testi gerçek istemciyle.** `HttpInventoryHolds` ve `HttpPayments` stub'a gider: yanıt okunur, hata
   kodu booking'in kararına çevrilir. Bağlamda veritabanı, Redis ve güvenlik zinciri yok.
6. **Docker'sız, ayrı aşama.** `contractTest` suite'inin sınıf yolu `test`'inkinden ayrı: platformun testFixtures'ı
   (Testcontainers) oraya girmez. Girerse `contractTest` başlamadan düşer: Docker'sızlığı sınıf yolu kanıtlar.

## Öğrenilecekler

* **Sözleşme testi neyi kapatır?** OpenAPI ve oasdiff üreticinin belgesindeki kırıcı değişikliği gösterir; ama
  tüketicinin istemci kodu belgeye bakmaz. Sözleşme testi iki tarafın gerçek kodunu aynı örneğe bağlar.
* **İki yönlü kırılma.** Üretici sözleşmedeki bir alanı değiştirirse önce kendi build'i düşer. Sözleşmeyi de
  değiştirirse (bilinçli bir karar, PR'da görünür) tüketicinin build'i düşer. İkisi aynı PR'da: CI her push'ta bütün
  projeleri çalıştırıyor.
* **Sözleşme davranış değil, biçim.** Zaman aşımı, yeniden deneme, çağrı sayısı sözleşmeye yazılmaz; booking'in IT'lerindeki
  sahte servisler (`FakeInventory`, `FakePayment`) onları sınamaya devam eder.
* **Hata yanıtı da sözleşme.** booking'in kararları `errorCode`'a dayanıyor; sözleşme durumu ve kodu sabitler,
  `detail` gibi metinleri sabitlemez.
* **Tüketicinin okuduğu kadarı.** Sözleşmeye yazılmayan alan (satışta `soldBy`, `slotIds`) üreticide serbestçe
  değişebilir; yazılan değişemez.
* **Bir aracın Gradle'a etkisi.** Stubborn `contractTest`'i `test`'in üstüne kuruyor; o sınıf yolu Testcontainers taşıyordu.
  Bir eklentinin varsayılanları "Docker gerekmez" gibi bir ilkeyi sessizce bozabilir; ilkeyi build denetlemeli.
* **Docker'ı "kapatmak" kanıt değil.** `DOCKER_HOST` geçersiz bir adres olsa da Testcontainers yerel soketi dener
  (Windows'ta npipe, Linux'ta `/var/run/docker.sock`) ve bağlanır; testler "Docker'sız geçti" sanılır. Kanıt, sınıf
  yolunda Testcontainers'ın olmaması.

## Kendin dene

Üreticinin testleri (inventory'de 12, payment'ta 6):

```bash
cd inventory-service && ./gradlew contractTest
ls build/generated-test-sources/contractTest/java/com/reservation/inventory/adapter/in/web/   # BookingTest.java
```

Üretilen testi aç: her sözleşme bir metot (`validate_quoteSlotHold`), istek MockMvc ile, yanıt JSON yoluyla denetlenir.

Tüketicinin testleri (booking'de 11):

```bash
cd booking-service && ./gradlew contractTest
find build/producer-contracts -name '*.yml'
# META-INF/com.reservation/inventory-service/0.0.1-SNAPSHOT/contracts/quoteSlotHold.yml ... ve payment-service'inkiler
```

Sınıf yolunda Testcontainers yok:

```bash
cd booking-service && ./gradlew dependencies --configuration contractTestRuntimeClasspath | grep -c testcontainers   # 0
./gradlew dependencies --configuration testRuntimeClasspath | grep -c testcontainers           # 13
```

## Kır ve gör

Kodu bozup testin düştüğünü gör, sonra geri al:

| Bozma | Düşen test |
|---|---|
| inventory: `HoldQuoteResponse`'ta `expiresAt` → `expiresOn`, sözleşme aynı | inventory'nin `BookingTest`'i: `validate_quoteSlotHold`, `validate_quoteQuantityHold`, `validate_quoteRangeHold` (yanıtta `$.expiresAt` yok). Hata yanıtları ve satışlar geçer |
| Üstüne sözleşmede de `expiresAt` → `expiresOn` (üç teklif dosyası) | inventory geçer; booking'in `InventoryContractTest.theQuoteOfEachKindIsRead` düşer (`NullPointerException: expiresAt`) |
| booking: satış gövdesinde `holderId` → `holder` (`InventoryClient.Confirmation`) | `eachKindIsSold` ve `aSaleThatLostItsPlacesIsSoldOut`: stub gövdeyi eşleştiremez, WireMock 404 → `PLT-API-0002` |
| booking: `INV-BUS-0006` (kaynak yok) "tutma yok" kodlarından çıkarıldı | `aMissingHoldEventOrResourceIsAMissingHold`: `BKG-BUS-0001` yerine `PLT-API-0002` |
| build-logic: `contractTest`'in `test`'ten miras bağı geri geldi | `contractTest` başlamadan düşer: "contractTest Docker'a bağlanmamalı (ADR-0048); sınıf yolunda: [org.testcontainers:…]" (5 modül; configuration cache yeniden kullanılınca da) |
| Aynısı, koruma olmadan, `DOCKER_HOST=tcp://127.0.0.1:1` ile | düşmesi gerekirken geçer: Testcontainers npipe'a döner, Docker Desktop'a bağlanır, PostgreSQL kabı açılır. Korumanın sebebi bu |
