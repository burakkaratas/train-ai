---
status: "accepted"
date: 2026-12-29
decision-makers: [proje ekibi]
---

# Üyelik ve ücreti: payment bir konu kazanır, üyelik ücreti ayrı topic'lerden gider, açık üyelik sağlayıcı başına tektir

## Bağlam ve Problem

[ADR-0101](0101-uyelik-modeli.md) üyeliğin durumlarını ve ücretin payment'tan alınmasını, [ADR-0103](0103-uyelik-plani-surumleri.md)
planı kararlaştırdı. Bu adım müşterinin üye olmasını ve ilk ücretin alınmasını ekler (#91). payment bugüne kadar yalnızca
rezervasyon biliyordu: `booking_id` zorunlu, sonuçları `payment.events`'te; saga ve raporlama o topic'teki her olayı bir
rezervasyonun ödemesi sayar.

Açık kalanlar: ödemenin konusu tabloda ve olaylarda nasıl ayrılsın, tekrarlanan istek ve mesaj parayı neden bir kez alsın, ödeme
sürerken üyelik düşer ya da iptal edilirse ne olsun, hangi değişiklik yayınlansın.

## Karar Etkenleri

* Çift istek, yinelenen komut ve yinelenen sonuç tek ödeme.
* Reddedilen ödeme üyeliği başlatmaz; alınan ödeme kaybolmaz.
* Rezervasyon ödemesinin sözleşmeleri (`payment.commands`, `payment.events`) ve günlük mutabakat değişmez.
* payment göçü dolu ve çalışan bir tabloda, eski sürümün podları açıkken koşar ([ADR-0052](0052-sifir-kesintili-goc.md)).
* Sonraki adımların (indirim, yenileme) ihtiyacı olan veri olayda hazır olsun.

## Değerlendirilen Seçenekler

* **Ödemenin konusu:** boş olabilen iki sütun ve `CHECK` (seçilen) · `subject_type` + `subject_id` · ayrı `membership_payment` tablosu
* **Sonucun yolu:** ayrı topic (seçilen) · `payment.events`'e yeni tür · HTTP ile sorgulama
* **Ödeme anahtarı:** üyelik + dönem + deneme (seçilen) · üyelik + dönem
* **Ödeme sürerken süre ya da iptal:** sonuç beklenir (seçilen) · üyelik kapanır, sonradan gelen para iade edilir
* **Dönem sonu:** tek `due_at` sütunu ve tek iş (seçilen) · durum başına ayrı iş · okurken hesaplama

## Karar

Kararlar kullanıcıya sorulmadı, önerilen seçildi.

### 1. payment'ın konusu

* Domain'de `PaymentSubject`: `Booking` ya da `MembershipPeriod` (üyelik ve dönem). Tabloda `booking_id` boş olabilir, yanına
  `membership_id` ve `membership_period` gelir; `payment_subject_check` tam birinin dolu olmasını zorunlu tutar.
* Etkin ödeme konu başına tekildir: rezervasyonda var olan indeks, üyelikte `(membership_id, membership_period)`.
* **Göç üç parça:** V8 sütunlar ve `NOT VALID` kısıt (anlık kilit), V9 `CONCURRENTLY` indeksler, V10 `VALIDATE`. Daraltma adımı yok:
  `booking_id` kalıcı bir sütun.
* **Üyelik ücreti rezervasyon API'sinde görünmez:** `GET /payments/{id}` 404 verir ve iade edilemez. Mutabakatın okuduğu günlük
  toplamlarda da sayılmaz; raporlama bu ödemeleri bilmediği için sayılsaydı mutabakat her gün sapardı.

### 2. Ayrı topic'ler

* `membership-payment.commands` (`CHARGE`, şeması membership'te) ve `membership-payment.events` (`CAPTURED`, `DECLINED`, `FAILED`,
  şeması payment'ta). Rezervasyonun şemaları, topic'leri ve sözleşme testleri aynı.
* Sonuç, komutun anahtarını (`requestKey`) geri taşır.

### 3. Tek ödeme

| Tekrar eden | Durduran |
|---|---|
| Aynı istek, aynı `Idempotency-Key` | Platformun idempotency kaydı: aynı 202 ve aynı üyelik |
| Aynı anda iki istek, farklı anahtar | `membership_open_key`: müşteri ve sağlayıcı başına bir açık üyelik; ikincisi 409 `MBR-BUS-0006` |
| Aynı komut (Kafka tekrarı, yeniden gönderme) | payment'ın istek anahtarı; aynı sonuç yeniden yayınlanır |
| Aynı dönem, farklı anahtar | payment'ın dönem başına etkin ödeme indeksi |
| Aynı sonuç | Durum makinesi: ACTIVE üyelikte yok sayılır |

* **Anahtar `membership:<üyelik>:<dönem>:<deneme>`.** ADR-0101 "üyelik + dönem" demişti. Yalnızca o olsaydı reddedilen ödemeden sonraki
  deneme eski reddi geri alırdı; deneme sırası bunun için eklendi.
* Süren denemeye ait olmayan bir **ret** atlanır. **Alınan para** ise her denemeden kabul edilir.

### 4. Üyeliğin durumları

* Üye olmak 202 döner; istek müşterinin **gördüğü plan sürümünü** taşır. Sürüm bu arada değiştiyse 409 (`MBR-BUS-0005`): kimse
  görmediği ücreti ödemez.
* İlk ücret için süre 24 saat. Reddedilen ödeme üyeliği `PENDING_PAYMENT`'ta bırakır, müşteri başka yöntemle dener; süre dolarsa
  `EXPIRED`.
* **Sonucu beklenen ödeme varken üyelik düşmez ve iptal edilemez** (`MBR-BUS-0009`). Sonuç bir dakikada gelmezse komut aynı anahtarla
  yeniden gider. Böylece "üyelik kapandı ama para alındı" durumu oluşmaz ve iade akışı gerekmez.
* `ACTIVE` üyeliğin iptali dönem sonunda geçerli olur ve geri alınmaz. Dönem sonunda iptal istenmişse `CANCELED`, istenmemişse
  `PAST_DUE`. Yenileme step-15.6'da.
* Dönem takvim ayıyla hesaplanır (UTC); 31 Ocak'ta başlayan bir aylık dönem Şubat'ın son günü biter.
* **Tek saat:** üyeliğin bir sonraki işinin anı `due_at`'ta. Quartz işi 10 saniyede bir vakti gelenleri kilitleyip ilerletir.

### 5. `membership.events`

Başlamış üyeliğin her değişikliği, üyeliğin tam haliyle: durum, dönem sonu, avantajlar, sürüm (`version`). Topic sıkıştırılır
(compact), anahtar üyelik: yeni bir tüketici son halleri okuyarak kopyasını kurar. Hiç başlamamış üyelik yayınlanmaz. E-posta yok;
bildirimler step-15.6'da.

### AWS'de

Yeni altyapı yok: iki topic çifti ve `membership.events` MSK'da, şemalar kayıt servisinde. MSK'da otomatik topic oluşturma kapalı
kalır; topic'leri servisler açılışta kurar.

### Sonuçlar

* İyi, çünkü saga, booking ve raporlama hiç değişmedi.
* İyi, çünkü tek ödeme kuralını kodun yanında iki veritabanı indeksi de tutuyor.
* Kötü, çünkü üyelik geliri raporlarda ve mutabakatta yok; #94'e kadar yalnızca payment'ın tablosunda.
* Kötü, çünkü ödeme sonucu beklenirken müşteri vazgeçemez. payment uzun süre kapalıysa üyelik o süre açık ve ücretsiz bekler.
* Kötü, çünkü dönem sonunda yenileme henüz yok: step-15.6'ya kadar her üyelik bir dönem sonra `PAST_DUE` olur.
* Kötü, çünkü dağıtım sürerken eski payment podu üyelik satırını okuyamaz. Yalnızca takılı ödemeleri toplayan işi etkilenir; o tur düşer,
  yeni pod işi tamamlar.
* Kötü, çünkü müşteri iptal ettiği üyeliği dönem bitmeden yeniden başlatamaz.

### Doğrulama

Yerelde (2026-12-29):

| Denetim | Sonuç |
|---|---|
| PIT | `payment-service` 62/62 mutasyon (%100), `membership-service` 121/127 (%95) |
| `MembershipApiIT` | 7 test: çift anahtar aynı üyelik; aynı anda altı istekten biri açar, tek ücret istenir; ret üyeliği açmaz ve yayınlamaz; gecikmiş ret yeni denemeyi bitirmez; dönem sonu |
| `MembershipPaymentsIT` | Yinelenen komut tek ödeme; `payment.events`'e üyelik yazılmaz; veritabanı konusuz ya da iki konulu ödemeyi reddeder |
| Sözleşme testleri | İki yönde yeni dört sözleşme geçti; rezervasyonun sözleşme dosyaları değişmedi |
| `MembershipQueryPlanIT` | 20 000 üyelik: liste `(customer_id, id)`'den, vakti gelenler kısmi indeksten, `Seq Scan` yok |
| Tam build | `membership`, `payment`, `saga`, `api-gateway` ve `reporting` geçti. `platform-starter`'ın testleri geçti, dal kapsamı eşiği Windows'ta tutmadı (796/916, eşik %87); CI'ın önceki raporunda 803/916, fark yalnızca Linux'ta koşan 7 dal (Pyroscope, AOT önbelleği) |
| `check-charts.sh` | Bağlantı bütçesi değişmedi (test 193/200); 177 kaynak geçerli |
| Kır ve gör: mutabakat koşulu · tekil indeks · deneme sırası · ret anahtarı | 4/4 düştü; sonuncusu ancak test güçlendirilince (`arch/steps/step-15.4.md`) |
| Smoke (üyelik senaryosu) | CI'da geçti: compose'da ve kind'da |

CI: `201cd08` (koşu 52549804003) yeşil; 34 işten 32 geçti, 2 atlandı (yalnızca PR'da koşanlar). İlk koşu (`75f01ef`) smoke'un outbox
denetiminde düştü: betik tam dört yayıncı bekliyordu, `membership-service` beşinci oldu. Denetim artık yayıncıları adıyla arıyor.

## Seçeneklerin Artı ve Eksileri

### Ödemenin konusu

* **İki sütun ve `CHECK` (seçilen):** var olan sorgular, indeksler ve eski podlar aynen çalışır; konu başına tekillik doğrudan yazılır.
  Üçüncü bir konu yeni sütun ister.
* **`subject_type` + `subject_id`:** üçüncü konu sütun istemez. Var olan satırların taşınması, iki sütuna birden yazan bir ara sürüm ve
  sonra daraltma gerekir.
* **Ayrı tablo:** rezervasyon tablosuna dokunulmaz. Sağlayıcı çağrısı, istek anahtarı ve takılı ödemeyi toplama iki kez yazılır.

### Sonucun yolu

* **Ayrı topic (seçilen):** var olan tüketiciler üyeliği hiç görmez. Topic ve şema sayısı artar.
* **`payment.events`'e yeni tür:** topic sayısı aynı. `bookingId` şemada zorunlu; saga ve raporlama yeni türü atlamayı bilmeli.
* **HTTP:** topic yok. payment kapalıyken üye olunamaz; sonucu beklemek için yoklama gerekir.

### Ödeme sürerken süre ya da iptal

* **Sonuç beklenir (seçilen):** para ile üyelik ayrışmaz. Müşteri kısa süre vazgeçemez.
* **Kapatıp iade etmek:** müşteri istediği an çıkar. Para alınır ve geri verilir; iadenin de başarısızlığı ele alınmalı.

## Ek Bilgiler

* [PostgreSQL 18, ALTER TABLE](https://www.postgresql.org/docs/18/sql-altertable.html): `NOT VALID` ve `VALIDATE CONSTRAINT`'in kilitleri
* [PostgreSQL 18, CREATE INDEX CONCURRENTLY](https://www.postgresql.org/docs/18/sql-createindex.html#SQL-CREATEINDEX-CONCURRENTLY)
* [Kafka, Log Compaction](https://kafka.apache.org/documentation/#compaction): anahtarın son değeri
* [Stripe, Idempotent requests](https://docs.stripe.com/api/idempotent_requests): anahtarın ret sonucunu da saklaması
* [Stripe, Cancel subscriptions](https://docs.stripe.com/billing/subscriptions/cancel): dönem sonunda iptal
* [ADR-0075](0075-transactional-outbox.md), [ADR-0076](0076-saga-orkestrasyon.md), [ADR-0087](0087-okuma-modeli-tazelik-ve-mutabakat.md)
