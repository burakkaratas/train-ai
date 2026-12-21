---
status: "accepted"
date: 2026-12-20
decision-makers: [proje ekibi]
---

# Sağlayıcı kimliği kaynakta: inventory'nin teklifi taşır, booking ve payment yazar; eski satırlar genişlet, doldur, daralt ile

## Bağlam ve Problem

Backoffice ve raporlama (step-14) için okuma modeli araştırması
([analitik veritabanı araştırması](../research/backoffice-ve-rapor-analitik-veritabani.md)) bir ön koşul buldu. PROVIDER
rolündeki kullanıcı yalnızca kendi satışlarını görmeli; kapsamın anahtarı `provider_id = sub`. Ancak sağlayıcı yalnızca
inventory'de duruyor: etkinliğin `provider_id`'si ve kaynağın `owner_id`'si. `booking` ve `payment` tablolarında yok. "Sağlayıcının
günlük geliri" raporu bu yüzden üç servisin verisini birleştirmek zorunda. Servis başına şema kuralı (ADR-0022) bu birleştirmeyi
veritabanında yasaklıyor. Olaylarla (step-08.2) birleştirmek de kolay değil: servisler arasında küresel bir sıra yok, ödeme
olayı rezervasyon olayından önce gelebilir, okuma modeli eksik olayı bekletmek zorunda kalır.

Araştırmanın önerisi: güvenlik anahtarı kaynakta dursun. Her satır, ve sonra her olay, kendi sağlayıcısını taşısın.

Sorular:

1. **booking sağlayıcıyı nereden öğrensin?** Teklif (ADR-0046) zaten her rezervasyonda inventory'ye soruluyor.
2. **Bugünkü satırlar ne olacak?** Sağlayıcıları inventory'de, booking'in göçü inventory'nin şemasını okuyamaz.
3. **payment'ın eski satırları?** payment yalnızca `booking_id`'yi biliyor.
4. **Dağıtım sırası:** inventory'den önce booking güncellenirse teklifte alan olmaz; booking ne yapsın?
5. **Ad:** payment'ta "provider" ödeme sağlayıcısı demek (`PaymentProvider`, `provider_reference`).

## Karar Etkenleri

* **Servis sınırı:** her servis yalnızca kendi şemasını okur ve yazar (ADR-0022). Veri, sahibinin API'sinden gelir.
* **Yalnızca ekleme:** API'lerde kırıcı değişiklik yok. `oasdiff` yalnızca ekleme görmeli, sözleşmeler (ADR-0048) geçmeli.
* **Kesintisiz dağıtım:** göçler kilitlemez (ADR-0052). Servisler herhangi bir sırayla güncellenebilir, rolling update
  sırasında eski ve yeni kod yan yana çalışır.
* **Bağımlılık yönü:** bugün booking → inventory ve booking → payment çağırır. Yeni bir yön, özellikle bir döngü, açılmaz.
* **Olay şeması:** ilk olay şeması (step-08.2) alanı baştan zorunlu taşıyabilmeli; bunun için eski satırlar dolmalı.
* **Ölçülür:** her karar bir testle düşürülebilir.

## Değerlendirilen Seçenekler

Sağlayıcının kaynağı:

* **Teklif yanıtında `providerId`** (seçilen)
* booking, rezervasyonu açarken ayrıca etkinliği ya da kaynağı okur
* Sağlayıcı kaynakta tutulmaz; okuma modeli inventory'nin verisiyle birleştirir

Eski satırlar:

* **Genişlet, doldur, daralt; doldurma booking'in işi, değer inventory'nin API'sinden** (seçilen)
* Flyway Java göçü inventory'yi çağırır
* Operasyon betiği iki şemayı birleştirir
* Eski satırlara işaret değeri (`00000000-…`)
* Eski satırlar boş kalır; okuma modeli ilk yüklemede birleştirir

payment'ın eski satırları:

* **booking doldururken payment'a yazdırır (geçiş uç noktası)** (seçilen)
* payment'ın kendi işi booking'e sorar

Teklifte alan yoksa:

* **Rezervasyon açılır, sağlayıcı boş kalır, doldurma yazar** (seçilen)
* Teklif reddedilir

## Karar

Sağlayıcı inventory'nin teklifiyle gelir. booking rezervasyona yazar ve ödeme isteğiyle payment'a iletir. Eski satırlar üç
aşamada dolar: genişlet (boş olabilen sütun), doldur (booking'in tekrarlayan işi) ve daralt (`NOT NULL`, ayrı bir adım).

### 1. Teklif sağlayıcıyı taşır

| Ayırma türü | Sağlayıcı | Neden |
|---|---|---|
| `SLOT`, `QUANTITY` | etkinliğin `providerId`'si | Satan, etkinliği açan sağlayıcıdır; kaynağın sahibi başka biri olabilir |
| `RANGE` | kaynağın `ownerId`'si | Doğrudan kiralamada satan, kaynağın sahibidir |

* inventory: `HoldQuote` ve `HoldQuoteResponse` alana sahip, üç teklif servisi değeri doldurur.
* booking: `Booking.providerId`, `booking.provider_id` (V5), `BookingResponse.providerId`.
* payment: `CreatePaymentRequest.providerId`, `Payment.providerId`, `payment.provider_id` (V3),
  `PaymentResponse.providerId`.

Ad her yerde `provider_id`. payment'ta bu ad ödeme sağlayıcısıyla karışabilir, bu yüzden ayrım göçte, kayıtta ve OpenAPI
açıklamasında yazılı: ödeme sağlayıcısı `PaymentProvider`'dır, işlemi `provider_reference`'tır. `seller_id` gibi bir ad
değerlendirildi; ama rol (PROVIDER), raporlamanın kapsam kuralı ve olay alanı bütün servislerde aynı adı istiyor.

### 2. Genişlet: sütun boş olabilir

`alter table booking add column provider_id uuid` ve `alter table payment add column provider_id uuid`. Varsayılansız ve
boş olabilen bir sütun yalnızca kataloğu değiştirir, tablo yeniden yazılmaz
([PostgreSQL ALTER TABLE](https://www.postgresql.org/docs/current/sql-altertable.html)). Bölünmüş `booking` tablosunda sütun
her partition'a iner.

Sütun hemen `NOT NULL` olamaz. Sebep yalnızca eski satırlar değil: rolling update sırasında eski kodun kopyaları göçten
sonra da sağlayıcısız satır yazar. Bu yüzden eski satırların bir zaman sınırı da yok.

Doldurma sorgusu için indeks yok. Bölünmüş tabloda indeks `CONCURRENTLY` ile tek adımda kurulamıyor (ADR-0052: önce
`ON ONLY`, sonra partition partition), indeks de yalnızca geçiş süresince işe yarardı. Bedeli: doldurma işinin her turu
tabloyu bir kez tarar.

### 3. Doldur: booking'in işi, değer sahibinden

`ProviderBackfillService`, Quartz'ta tekrarlayan bir işle çalışır (`provider-backfill`, ADR-0044). Aralık
`booking.provider-backfill.interval`, varsayılanı bir saat; iş cluster'da her turda tek kopyada koşar.

* **Ne doldurulur:** sağlayıcısı boş ve kapanmış rezervasyonlar (`status <> 'PENDING_PAYMENT'`). Ödeme bekleyen
  rezervasyona yeni bir ödeme açılabilir; o ödeme de sağlayıcısız gider. Rezervasyon kapandığında ödemeleri bellidir,
  ikisi birlikte doldurulur.
* **Nereden:** inventory'nin `GET /events/{id}` ve `GET /resources/{id}` uçları. İkisi `SERVICE` rolüne açıldı. Servis
  yönetici değildir: başkasının taslağı ona da "yok" görünür. Aynı etkinlik bir turda bir kez sorulur.
* **Sıra:** önce payment (`POST /payments/provider-assignments`), sonra rezervasyon. Rezervasyonun satırı "doldu"
  işaretidir; bir kez yazılınca o rezervasyon bir daha gezilmez. Sıra tersine çevrilse ve payment'a ulaşılamasa,
  rezervasyon dolu, ödemeleri boş kalırdı ve bir daha sorulmazdı.
* **Hata:** inventory'ye ya da payment'a ulaşılamazsa tur yarıda kalır, kalanlar sonraki turda işlenir (`StalePaymentJob`
  gibi). Etkinlik ya da kaynak inventory'de yoksa (404) rezervasyon boş kalır ve bir uyarı yazılır.
* **Tekrarlanabilir:** iki yazma da `where provider_id is null` koşuluyla yapılır, yazılmış değere dokunulmaz.

Bu desen GitLab'in toplu arka plan göçlerine ve Stripe'ın çevrimiçi göçlerine benziyor: şema önce genişler, veri kodla
taşınır, eski hâl en sonda kaldırılır ([Parallel Change](https://martinfowler.com/bliki/ParallelChange.html),
[Stripe: Online migrations at scale](https://stripe.com/blog/online-migrations),
[GitLab: Batched background migrations](https://docs.gitlab.com/development/database/batched_background_migrations/)).

### 4. payment'a booking yazdırır

payment `POST /api/v1/payments/provider-assignments` uç noktasını alır (`SERVICE`, gövde `{bookingId, providerId}`, 204).
Uç nokta, rezervasyonun sağlayıcısız ödemelerine (reddedilenler dahil) değeri yazar. OpenAPI'de `deprecated: true`
işaretli: daraltmada kaldırılacak.

payment'ın booking'e sorması bir döngü açardı (booking → payment → booking). Yeni uç nokta ise var olan yönde akar.

### 5. Teklifte alan yoksa rezervasyon yine açılır

booking'in okuduğu `Quote.providerId` ve domain'deki `HoldQuote.providerId` boş olabilir. inventory step-05.15'ten eskiyse
(booking önce güncellendiyse) rezervasyon açılır, sağlayıcısı boş kalır, doldurma işi sonra yazar. Teklifi reddetmek iki
servisin aynı anda dağıtılmasını gerektirirdi ([Tolerant Reader](https://martinfowler.com/bliki/TolerantReader.html)).
Sözleşme ise alanı yazar: inventory alanı döndürmeyi bırakırsa sözleşme testleri düşer (Doğrulama).

### 6. Daralt: ayrı bir adımda

`NOT NULL`, doldurma işinin ve payment'ın geçiş uç noktasının kaldırılması step-08.2'nin ilk göçüyle gelir. O göç önce boş
satır sayısını denetler; doldurma bitmemişse göç düşer ve servis açılmaz. Böylece ilk olay şeması alanı zorunlu taşıyabilir.
Daraltma aynı adımda yapılamaz: göç uygulandığı anda eski satırlar daha dolmamış olur.

### Sonuçlar

* İyi: raporlamanın kapsamı (step-14) servisler arası birleştirmeye ihtiyaç duymaz. Her satır, ve sonra her olay, kendi
  güvenlik anahtarını taşır.
* İyi: API'ler yalnızca genişledi. Servisler herhangi bir sırayla dağıtılabilir.
* İyi: doldurma, veriyi sahibinin API'sinden alır; hiçbir servis başka bir şemayı okumaz.
* Kötü: geçiş süresince kod iki biçimi taşır: domain'de boş olabilen alan, iş ve uç nokta. Daraltma unutulursa bunlar kalır.
  Bu riski azaltmak için roadmap'te step-08.2 satırına yazıldı.
* Kötü: doldurma işi saatte bir tabloyu tarar. Booking'in bugünkü boyutunda bu ucuz, ama tablo büyüdükçe pahalılaşır.
* Kötü: SERVICE rolü, müşterinin görebildiği etkinlik ve kaynak okumalarına da girebilir.
* Nötr: payment'ın yeni uç noktası geçiş sonrasında kaldırılır. `deprecated` işaretli olduğu için kaldırılması oasdiff'te
  bilinçli bir değişiklik olarak görünür.

### Doğrulama

step-05.15'te ölçüldü ([adım dokümanı](../steps/step-05.15.md#ölçüm)):

* **Yalnızca ekleme.** `openapi-breaking.sh`, adımdan önceki sözleşmelere karşı beş serviste de "kırıcı değişiklik
  yok" dedi. `oasdiff changelog`: inventory 3, booking 5, payment 7 değişiklik, hepsi bilgi düzeyinde.
* **Yeni satırlar dolu.** `BookingApiIT` rezervasyonun yanıttaki ve tablodaki `provider_id`'sini, `BookingPaymentIT`
  ödeme isteğindeki `providerId`'yi, `PaymentApiIT` ödemenin sakladığı sağlayıcıyı denetliyor. Smoke testi
  rezervasyonun sağlayıcısını etkinliğin sağlayıcısıyla karşılaştırıyor.
* **Eski satırlar dolduruluyor.** `ProviderBackfillIT`: SQL ile yazılmış sağlayıcısız rezervasyonlar, yerlerinin
  sağlayıcısını alıyor ve ödemeleri payment'a yazdırılıyor. Ödeme bekleyen atlanıyor; yeri silinmiş olan boş kalıyor;
  tetik saatte bir.
* **Sözleşme alanı şart koşuyor.** inventory alanı yazmayı bırakınca kendi sözleşme testinden üç teklif düşüyor.
  Alan sözleşmeden silinince booking'in `InventoryContractTest`'i düşüyor. Servis etkinliği okuyamayınca iki sözleşme
  403 alıyor.
* **Sıra ve süzgeç testle korunuyor.** Doldurma önce rezervasyona yazınca, payment'a ulaşılamadığında rezervasyonun
  işaretlendiğini birim testi yakalıyor. Ödeme bekleyen süzgeçten çıkarılınca entegrasyon testi düşüyor.
* **Tolerant reader.** booking `HoldQuote`'unda sağlayıcı zorunlu tutulunca, sağlayıcısız tekliften rezervasyon açan
  test düşüyor.
* **Kapsam ve PIT.** inventory %98.7 satır, %95.3 dal; booking %97.4, %97.7; payment %98.8, %94.6. booking'in yeni
  sınıflarında PIT'in bulduğu tek boşluk (yarışta sayacın artması) testle kapatıldı.
* CI (4214259) yeşil: kalite kapısı, build, imaj, compose ve kind smoke (rezervasyonun sağlayıcısı etkinliğinki).
  İlk koşuda SonarQube Cloud'un kapısı customizer'ın rol deseni yüzünden düştü (`java:S5998`, tekrarlanan grup);
  desen düzeltildi. İkinci koşuda iki iş bu adımla ilgisiz biçimde düştü, yeniden denemede geçti:
  `SlotHoldFallbackIT`'in bağlantı sayacı ve kind smoke'unda soğuk payment'ın ilk ödemesi (booking 2 saniyelik okuma
  zaman aşımıyla 502 döndü; ödeme alınmıştı).

## Seçeneklerin Artıları ve Eksileri

### Teklif yanıtında `providerId` (seçilen)

* İyi: rezervasyon zaten teklifi soruyor. Yeni bir çağrı ya da gecikme eklenmez.
* İyi: inventory satışın kurallarını teklifte uyguluyor (ADR-0046), sağlayıcıyı da aynı yerde verir.
* Kötü: üç teklif servisi ve üç sözleşme değişir.

### booking, rezervasyonu açarken ayrıca etkinliği ya da kaynağı okur

* İyi: teklifin biçimi değişmez.
* Kötü: her rezervasyonda inventory'ye ikinci bir çağrı. İki çağrı arasında etkinlik değişebilir.

### Sağlayıcı kaynakta tutulmaz, okuma modeli birleştirir

* İyi: booking ve payment değişmez.
* Kötü: okuma modeli inventory'nin boyut tablolarını önceden almak, sıra dışı gelen olayları bekletmek zorunda kalır
  ([CQRS](https://microservices.io/patterns/data/cqrs.html)). Güvenlik anahtarı bir birleştirmenin sonucuna bağlı olur.

### Genişlet, doldur, daralt; doldurma booking'in işi (seçilen)

* İyi: değer sahibinin API'sinden alınır, servis sınırı korunur.
* İyi: tekrarlanabilir ve kesintiye dayanıklı; yarıda kalan tur sonraki turda devam eder.
* Kötü: geçici kod (iş, uç nokta, boş olabilen alan) ve ayrı bir daraltma adımı gerekir.

### Flyway Java göçü inventory'yi çağırır

* İyi: "göçle dolduruldu" kelimesi kelimesine doğru olur.
* Kötü: göç ağa ve inventory'ye bağımlı hâle gelir, token ister. inventory kapalıysa booking açılmaz. Göç testi
  ağa bağımlı olur ve tekrarlanamaz.

### Operasyon betiği iki şemayı birleştirir

* İyi: tek bir `update ... from` ile en hızlı yol.
* Kötü: servis başına rol ve şema kuralını (ADR-0022) operasyonda deler. Elle yapılır, her ortamda tekrarlanması gerekir.

### Eski satırlara işaret değeri

* İyi: sütun hemen `NOT NULL` olur.
* Kötü: değer yanlış. Sağlayıcı eski satışlarını hiçbir zaman göremez, yalnızca yönetici görür. Rolling update'te eski
  kodun yazdığı satırlar yine boş olur; sütun `NOT NULL` olduğu için bu yazmalar hata verir.

### Eski satırlar boş kalır, okuma modeli ilk yüklemede birleştirir

* İyi: booking ve payment'ta geçici kod olmaz.
* Kötü: sütun hiçbir zaman `NOT NULL` olamaz. Olay şeması alanı zorunlu taşıyamaz. Birleştirme ihtiyacı ortadan kalkmaz,
  yalnızca ertelenir.

### booking doldururken payment'a yazdırır (seçilen)

* İyi: var olan çağrı yönünde akar. Rezervasyonla ödemeleri aynı turda dolar.
* Kötü: yalnızca geçiş için var olan bir uç nokta. Kaldırılması unutulmamalı.

### payment'ın kendi işi booking'e sorar

* İyi: her servis kendi doldurmasını yapar.
* Kötü: payment → booking yönünü açar, servisler arasında döngü oluşur. booking'in bugün servislere açık bir okuması da
  yok; bu yüzden yeni bir uç nokta gerekir.

### Teklifte alan yoksa rezervasyon yine açılır (seçilen)

* İyi: dağıtım sırası serbest kalır. Eski inventory ile yeni booking birlikte çalışır.
* Kötü: domain'de boş olabilen bir alan, daraltmaya kadar.

### Teklif reddedilir

* İyi: domain'de alan hiç boş olmaz.
* Kötü: inventory'den önce dağıtılan booking rezervasyon açamaz. Kayıt yapıcısı (`Objects.requireNonNull`) bunu 500
  olarak gösterirdi.

## Ek Bilgiler

* Araştırma: [Backoffice ve rapor için analitik veritabanı](../research/backoffice-ve-rapor-analitik-veritabani.md)
* İlgili kararlar: ADR-0022 (servis başına şema), ADR-0044 (Quartz), ADR-0046 (rezervasyon ve teklif), ADR-0047 (ödeme),
  ADR-0048 (servisler arası HTTP sözleşmesi), ADR-0052 (indeksler ve partition)
* Adım: [step-05.15](../steps/step-05.15.md)
* **Güncelleme (2026-12-20, [ADR-0065](0065-onizleme-ozellikleri-ve-modern-java.md)):** `ProviderBackfillService` sayfadaki yerleri inventory'ye paralel sorar: 8'lik
  pencereler (`Gatherers.windowFixed`, JEP 485), her pencere bir `StructuredTaskScope` (JEP 505,
  `Joiner.allSuccessfulOrThrow`). Bir soru düşünce kardeşleri iptal edilir ve tur eskisi gibi yarıda kalır; takılan
  sorunun zaman aşımı beklenmez. Sıra ve yazma kuralları (önce ödeme, sonra rezervasyon) değişmedi.
* **Güncelleme (2026-12-21, [ADR-0072](0072-kafka-avro-olaylar-bildirim.md)):** daralt adımı yapıldı. booking (V6) ve payment (V4) `provider_id`'yi `NOT NULL`
  yapar; boş satır varsa göç sayısını söyleyerek düşer, hiçbir değişiklik kalmaz. `ProviderBackfillJob`/`Service`, booking'in
  `findWithoutProvider`/`assignProvider`'ı, inventory istemcisinin etkinlik ve kaynak sorguları (ve inventory'nin onlar için
  yazdığı iki sözleşme) ve payment'ın `provider-assignments` uç noktası kalktı (oasdiff: bilinçli kırıcı değişiklik; tek
  istemcisi silinen işti). Quartz'ın `provider-backfill` satırları V6'da silinir. Rezervasyon olayı `providerId`'yi her zaman
  taşır.
