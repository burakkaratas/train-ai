---
status: "accepted"
date: 2026-12-22
decision-makers: [proje ekibi]
---

# Ödeme orkestrasyon saga ile: ayrı `saga-service`, elle yazılmış durum makinesi PostgreSQL'de, komutlar outbox'tan Kafka'ya, yanıtlar servislerin olaylarından; koreografi kalkar

## Bağlam ve Problem

step-09'dan (ADR-0074) beri ödeme bir koreografi: booking `PAYMENT_REQUESTED` yayınlar, payment onu dinleyip parayı
alır ve `CAPTURED` yayınlar, inventory onu dinleyip satışı onaylar, booking `SOLD`'u dinleyip `CONFIRMED` olur; ret ve
iade de aynı biçimde. step-10'dan (ADR-0075) beri her olay outbox'tan, en az bir kez gider. ADR-0074'ün bilinen
sınırları:

* Akış hiçbir yerde tek parça yazılı değil: dört servisin dinleyicilerine dağılmış. "Bu rezervasyon şimdi hangi
  adımda, ne bekliyor?" sorusunun cevabı üç tablonun ve izlerin birleşimi.
* Her servis başkalarının olaylarını tanıyor: payment inventory'nin `REJECTED`'ını, inventory payment'ın `CAPTURED`'ını,
  booking ikisinin de sonuçlarını. Yeni bir adım (ör. fatura) birden çok servisin dinleyicisini değiştirir.
* Topic'ler arası sıra yok: inventory ödemeyi ayırmadan önce görebilir, ayırmayı kendi tablosunda tutar
  (`booking_allocation`).
* Takılan saga'yı booking'in süre aşımı işi bulur ve payment'a HTTP ile sorar (emniyet ağı).

Soru: aynı akışı bir orkestratör yönetse, adımlar ve telafiler tek bir yerde yazılsa, sonuç nasıl olur? Durum nerede
kalıcı olur, zaman aşımları ve telafi nasıl çalışır? Koreografiyle karşılaştırma (karmaşıklık, gözlenebilirlik,
bağımlılık, gecikme) issue #13'ün kabul kriteri.

## Karar Etkenleri

* step-09 ile aynı senaryolar aynı sonuçla geçmeli (issue #13): satış, ret ve yeniden ödeme, ulaşılamayan sağlayıcı,
  satılamayan tutma ve iade, tekrar, eşzamanlı istek.
* İstemci akışı değişmez: `POST /bookings/{id}/payment` 202 döner, sonuç sorgulanır (ADR-0074).
* Her adım yerel bir işlem ve bir mesaj; mesaj durumla aynı işlemde yazılır (outbox, ADR-0075). Teslim en az bir kez,
  her katılımcı tekrara dayanıklı.
* Katılımcılar (payment, inventory, booking) birbirini bilmemeli; yalnızca kendi komutlarını ve kendi olaylarını.
* Yeni altyapı kind, compose, CI ve AWS'de ayrı bir işletme yükü; diskte yer dar (step-10).
* Şemalar FULL_TRANSITIVE evrilir (ADR-0072).

## Değerlendirilen Seçenekler

1. Yer: ayrı orkestratör servisi (seçildi) / booking'in içinde.
2. Araç: elle yazılmış durum makinesi (seçildi) / Temporal / Spring Statemachine / Eventuate Tram Sagas / Camunda 8 /
   Conductor.
3. Komut yolu: Kafka komut topic'leri, outbox'tan (seçildi) / senkron HTTP (payment'ın `POST /payments` ucu).
4. Koreografi: kalkar, orkestrasyon yerini alır (seçildi) / ikisi yan yana, ayarla seçilir.

## Karar

### Akış

```
müşteri ──POST /payment──▶ booking: PENDING_PAYMENT → PAYING (koşullu), 202 + Location
                           booking.events  PAYMENT_REQUESTED {method, requestKey, ayırma, fiyat}
                                │
                                ▼
saga-service: saga açılır (request_key tekil), CHARGING ──payment.commands CHARGE──▶ payment: tek ödeme
                                ◀── payment.events CAPTURED | DECLINED | FAILED ──────┘
   CAPTURED → CONFIRMING_SALE ──inventory.commands CONFIRM_SALE {ayırma, paymentId}──▶ inventory: satış onayı
                                ◀── inventory.events SOLD | REJECTED ─────────────────────┘
   SOLD     → CONFIRMED  ──booking.commands CONFIRM {paymentId}──▶ booking: PAYING → CONFIRMED
   DECLINED, FAILED → PAYMENT_FAILED ──booking.commands REOPEN {neden}──▶ booking: PAYING → PENDING_PAYMENT
   REJECTED → REFUNDING ──payment.commands REFUND {paymentId}──▶ payment: iade
                                ◀── payment.events REFUNDED
   REFUNDED → FAILED     ──booking.commands FAIL {paymentId}──▶ booking: PAYING → FAILED
```

Saga'yı booking'in var olan olayı açar: `PAYMENT_REQUESTED` rezervasyonun tamamını taşır (müşteri, sağlayıcı, ayırma,
fiyat, yöntem, anahtar). booking'in istek yolu değişmez; booking artık payment'ın ve inventory'nin olaylarını
dinlemez, yalnızca `booking.commands`'ı. payment yalnızca `payment.commands`'ı, inventory yalnızca
`inventory.commands`'ı dinler. Katılımcılar yanıtlarını var olan olay topic'lerine yazar (`payment.events`,
`inventory.events`); onları yalnızca saga okur.

### Saga'nın durumu

`saga` şemasında bir satır (V1): rezervasyon, ödeme isteğinin anahtarı (`request_key`, tekil), adım, son tarih, deneme
sayısı, ödemenin kimliği, ret nedeni ve rezervasyonun anlık görüntüsü (müşteri, sağlayıcı, ayırma, fiyat, yöntem).
Etkin saga rezervasyon başına bir tane (kısmi tekil indeks); reddedilen ödemeden sonra yeni anahtarla yeni saga açılır.
Her geçiş `saga_step`'e bir satır yazar (ne zaman, hangi adımdan hangisine, hangi mesajla): "bu rezervasyon şimdi
nerede" sorusu tek sorgu.

Geçiş saf bir fonksiyon (`Saga.on(reply)`): yanıt şimdiki adımın beklediği değilse (tekrar, geç gelen, ilgisiz)
atlanır; tutuyorsa yeni adım ve gönderilecek komut döner. Satır koşullu güncellenir (`version` = okunan), geçiş günlüğü
ve komut aynı işlemde yazılır (outbox, ADR-0075). İki pod aynı yanıtı işlerse biri yazar; öbürü güncel satırı okuyup
yeniden karar verir, yanıt artık beklenmediği için atlar.

### Zaman aşımı: komut yeniden gönderilir

Her adımın son tarihi var (`reservation.saga.step-timeout`, 30 s). Quartz işi (`SagaTimeoutJob`, ADR-0044) süresi geçen
saga'nın adımının komutunu yeniden gönderir; son tarih her denemede iki katına çıkar (en çok 5 dk). Komutların hepsi
tekrarlanabilir: `CHARGE` aynı anahtarla ikinci ödemeyi açmaz, sonuçlanmışsa sonucu yeniden yayınlar (ADR-0074); satış
onayı tekrarlanabilir (ADR-0042); iade tekrarlanırsa sonucu yeniden yayınlar; booking'in komutları durumla atlanır.
Saga vazgeçmez: payment'ın takılı ödeme işi sonuçsuz ödemeyi kapatır ve yayınlar. Metrikler `reservation.sagas`
(`saga.outcome`: started, confirmed, payment_failed, failed) ve `reservation.saga.resent` (`saga.step`); her yeniden
gönderim `saga.resend` olay logu.

booking'in süre aşımı işi `PAYING` rezervasyona artık dokunmaz (saga'nın işi; tetik `booking.expiry.retry` sonraya
kurulur); yalnızca ödenmemiş rezervasyonu `EXPIRED` yapar. Saga parayı alamadığını tutmanın bitişinden sonra söylerse
rezervasyon yeniden ödeme bekler ve sonraki tetik onu kapatır. step-09'un emniyet ağı (payment'a ve inventory'ye HTTP),
booking'in payment istemcisi ve inventory'nin satış ucunu çağıran istemcisi kalktı; `BKG-BUS-0006` (yer kalmadı) ve
`INV-SYS-0002` (ayırma henüz bilinmiyor) emekli, numaraları yeniden kullanılmaz. payment'ın ödeme listesi ve iade uçları,
inventory'nin satış uçları servis rolüyle yerinde kalır (elle kurtarma); tüketici sözleşmeleri yok.

### Komutlar ve topic'ler

| Topic | Üretici | Türler | Dinleyen |
| --- | --- | --- | --- |
| `payment.commands` (yeni) | saga | `CHARGE`, `REFUND` | payment |
| `inventory.commands` (yeni) | saga | `CONFIRM_SALE` | inventory |
| `booking.commands` (yeni) | saga | `CONFIRM`, `REOPEN`, `FAIL` | booking |
| `booking.events` | booking | değişmedi | saga (`PAYMENT_REQUESTED`), notification |
| `payment.events` | payment | değişmedi | saga |
| `inventory.events` | inventory | değişmedi | saga |

Komut şemaları saga-service'te (`src/main/avro`), FULL_TRANSITIVE: türün varsayılanı `UNKNOWN`, isteğe bağlı alanlar
`["null", ...]`. Anahtar rezervasyonun kimliği; her komutun kimliği (`eventId`, outbox ve olaylarla aynı ad) var, katılımcının günlüğünde ve
izinde görünür. inventory'nin `booking_allocation` tablosu artık yazılmıyor: ayırma komutla geliyor. Tablo bir sürüm
daha kalır (eski pod'lar), sonraki göçte silinir. inventory satışı saga'nın adına kaydeder (`sold_by` = `saga-service`).
Komut topic'lerini üretici (saga) açar, DLT'lerini tüketici (ADR-0072).

### Servis

`saga-service` (8085) bir hexagonal servis: domain'de `Saga` (durum makinesi), `Reply` ve `Command`; uygulamada
`SagaService` (başlat, yanıtla, süresi geçenleri yeniden gönder); adaptörlerde üç olay dinleyicisi, komutların outbox
yayıncısı, JDBC deposu ve Quartz işi. Kendi PostgreSQL şeması (`saga`), Redis kullanıcısı (platformun ortak bileşenleri
için), Keycloak istemcisi ve Helm chart'ı var; HTTP'si yalnızca yönetim (hata mesajları) ve Actuator.

### Ölçüm

kind, 2026-12-22, test values (beş veritabanı servisi × 2 kopya, saga dahil), iz oranı 0,1. Yük ADR-0074 ve ADR-0075'teki
koşularla aynı: `BookingFlowSimulation`, 15 rezervasyon/s, 20 s rampa + 60 s sabit (1060 rezervasyon). Saga'nın
süresi saga'nın açılışından `CONFIRMED` adımına kadar ölçüldü (`saga_step.at - saga.created_at`). Yayın gecikmesi
`sent_at - created_at` (ADR-0075).

| Koşu | Hata | p95 tut / rez / öde (ms) | Sorgu / ödeme | Sorgu p95 (ms) | Yayın p50 / p95 (ms): booking, payment, inventory, saga | Saga p50 / p95 (ms) |
| --- | --- | --- | --- | --- | --- | --- |
| step-10, ısınmış (ADR-0075, sabah) | 0 | 25 / 57 / 41 | 1,00 | 15 | 6 / 15, 4 / 9, 3 / 8, - | - |
| orkestrasyon, ilk koşu | 0 | 215 / 549 / 313 | 3,77 (4000) | 161 | 16 / 145, 10 / 71, 8 / 74, 15 / 106 | 189 / 2087 |
| orkestrasyon, ısınmış | 0 | 41 / 83 / 55 | 1,05 (1112) | 24 | 6 / 19, 5 / 11, 4 / 9, 6 / 18 | 83 / 160 |
| orkestrasyon, ısınmış (bir saat sonra) | 0 | 218 / 857 / 518 | 5,01 (5312) | 298 | 24 / 207, 16 / 89, 13 / 110, 25 / 134 | 322 / 3485 |
| koreografi (step-10 imajları), aynı cluster, A/B | 0 | 103 / 218 / 129 | 1,33 (1412) | 58 | 14 / 61, 10 / 40, 7 / 33, - | - |

Okuma:

* Temiz, ısınmış koşuda rezervasyonun p95'i 83 ms, ödemeninki 55 ms. Saga'nın p50'si 83 ms, p95'i 160 ms. 200 ms'lik
  ilk sorgu yetişiyor: ödeme başına 1,05 sorgu.
  * Zincirde Kafka geçişi üçten altıya çıktı (booking → saga → payment → saga → inventory → saga → booking), outbox
    yazması dörtten yediye.
  * Her geçişin yayın gecikmesi p50 4-6 ms.
* Kodun değişmediği tutma isteğinin p95'i de aynı oranda arttı: sabah 25 ms, akşam 41 ms. Ortam koşudan koşuya
  oynuyor, sabahki step-10 sayılarıyla birebir karşılaştırma yapılamaz.
* Bu yüzden aynı cluster'da A/B koşuldu. Katılımcılar step-10 imajlarına alındı, saga 0 kopyaya indi. Bunlar
  ofsetler sona alındıktan sonra yapıldı, tekrar seli olmasın diye.
  * Koreografinin dört koşusundan yalnızca biri temizdi (tablodaki satır).
  * Öbür üçü çöktü: 965, 531 ve 643 hata.
* Çöken koşular iki sürümde aynı biçimde düştü. Orkestrasyonun 25 ms sorgulu koşuları 774 ve 661 hata verdi, sonraki
  ısınmış koşular 517-596.
  * **İlk etki:** booking'in havuzu tükeniyor (`CannotGetJdbcConnectionException`, 500).
  * **Kendini besleyen döngü:** zincir uzayınca istemci daha çok sorguluyor (80 s'de 22-42 bin sorgu). Sorgular aynı
    havuzu ve CPU'yu kullanıyor, zincir daha da uzuyor. Düğümlerin CPU'su 16 çekirdekte 14'e çıktı.
  * **Orkestrasyonda ek belirti:** satış adımı (`CONFIRMING_SALE` → `CONFIRMED`) p50 13 s. inventory komutu ancak
    20 s sonra işleyebildi.
  * **Altta yatan neden:** kind'ın VM'i (16 GB) bellek sınırında.
    * 12 JVM yaklaşık 610 MB'tan 7,3 GB tutuyor.
    * LGTM zamanla 3 GB sınırına büyüyüp OOMKilled oluyor.
    * Kalan 115 MB'ta PostgreSQL ve Keycloak-db'nin canlılık yoklamaları zaman aşımına düştü, ikisi de yeniden başladı.
    * Saga'nın iki kopyası VM'e 1,2 GB ekledi.
    * Isınmış temiz koşu LGTM yeni açılmışken alındı, bir saat sonrakiyle fark buradan.
* Veritabanında en çok zaman alan sorgu booking'in Quartz kilidi: `QRTZ_LOCKS ... FOR UPDATE`, 54 bin çağrı, ortalama
  20 ms, toplam 1108 s. Rezervasyon başına tetik kurma ve silme küme kilidini alıyor (ADR-0044). Bu, koreografide de
  vardı; #65.
* Hiçbir koşuda bekleyen ya da kenara konan outbox satırı, takılan saga kalmadı. Çöken koşularda saga süresi geçen
  adımları yeniden gönderdi (92 ve 130 komut). Rezervasyonlar sonuçlarına ulaştı (`CONFIRMED` ya da isteği reddedilmiş
  `PENDING_PAYMENT`).
* Kaynak: temiz ısınmış koşuda saga iki pod'da 79 s CPU kullandı, toplamın %9'u (870 s). Boşta iki pod 0,2 çekirdek
  (komut tablosu taraması, 5 s'lik zaman aşımı işi).
* Sonuç: gecikme farkı bu cluster'da kesin ölçülemedi. Temiz koşularda orkestrasyonun zinciri 200 ms'lik ilk sorguya
  yetişiyor. Ek bellek ve geçişler, sınırdaki bir cluster'ı devirmeye yetecek kadar.

### Sonuçlar

Koreografiyle karşılaştırma (issue #13'ün kabul kriteri):

| | Koreografi (step-09/10, ADR-0074) | Orkestrasyon (step-11) |
| --- | --- | --- |
| Akış nerede yazılı | dört servisin dinleyicilerinde | tek yerde: `Saga.on` (bir `switch`), `SagaStatus`'ün diyagramı |
| Katılımcının bildiği | başkalarının olayları: payment `booking.events` ve `inventory.events`, inventory `booking.events` ve `payment.events`, booking `payment.events` ve `inventory.events` | yalnızca kendi komut topic'i ve kendi olayları |
| Kod | katılımcılarda 6 olay dinleyicisi, inventory'de `booking_allocation`, booking'de HTTP emniyet ağı | katılımcılarda 3 komut dinleyicisi (+316 / -770 satır main); yeni servis yaklaşık 900 satır (domain 178), 3 Avro şeması, 1 göç |
| "Bu rezervasyon nerede?" | üç tablo ve iz | tek sorgu: `saga` + `saga_step` (adım, zaman, komut, deneme) |
| Takılan adım | booking'in süre aşımı işi payment'a ve inventory'ye HTTP ile sorar | saga'nın son tarihi, aynı anahtarla yeniden gönderim (1, 2, 4, en çok 5 dk), `reservation.saga.resent` |
| Gözlenebilirlik | ödemenin izi beş serviste, 3 Kafka geçişi | ödemenin izi altı serviste, 6 Kafka geçişi; `reservation.sagas{saga.outcome}` |
| Bağımlılık | servisler birbirinin olay şemasına bağlı (her yön) | katılımcılar yalnızca saga'nın komut şemasına; saga üç katılımcının olaylarına |
| Gecikme (ısınmış, temiz koşu) | rez / öde p95 57 / 41 ms (sabah), A/B'de 218 / 129 | 83 / 55 ms, saga p95 160 ms; ilk sorgu yetişiyor (1,05) |
| İşletme | 4 veritabanı servisi | bir servis daha: imaj, chart, şema, Keycloak istemcisi, Redis kullanıcısı, iki pod (1,2 GB) |

* İyi, çünkü akış tek yerde ve test edilebilir bir saf fonksiyon: `SagaTest` dokuz senaryoyu (satış, ret, ulaşılamama,
  satış reddi ve iade, tekrar, geç gelen yanıt, geri çekilme, biten saga) Spring'siz sınıyor.
* İyi, çünkü katılımcılar sadeleşti: başkalarının olaylarını dinlemiyorlar, inventory ayırmayı saklamıyor, booking'in
  payment istemcisi ve satış çağrısı kalktı. Yeni bir adım (ör. fatura) saga'yı ve yeni katılımcıyı değiştirir.
* İyi, çünkü takılan saga'yı orkestratörün kendisi buluyor ve aynı anahtarla yeniden deniyor. HTTP emniyet ağına ve
  servisler arası istemcilere gerek kalmadı.
* İyi, çünkü durum sorgulanabilir: geçiş günlüğü her adımı, zamanını ve deneme sayısını tutuyor.
* Kötü, çünkü zincir uzadı: her adım bir komut ve bir yanıt, Kafka geçişi üçten altıya, outbox yazması dörtten yediye.
  Temiz koşuda fark onlarca ms; sınırdaki cluster'da ek bellek ve iş yükü çöküşü hızlandırıyor (Ölçüm).
* Kötü, çünkü bir servis daha işletiliyor ve saga tek hata noktası gibi görünür: saga dururken ödeme ilerlemez. Komutlar
  outbox'ta, olaylar Kafka'da bekler; saga dönünce kaldığı yerden sürer, ama kesinti boyunca sonuç gecikir.
* Kötü, çünkü rezervasyonun durumu iki yerde (booking ve saga); ikisi mesajlarla uzlaşır. Yanlış uzlaşmaya karşı
  sözleşme testleri üç yönde (komutlar saga'da, olaylar katılımcılarda).
* Kötü, çünkü var olan bir ortama eklemek elle adım istiyor: PostgreSQL init betiği, Keycloak realm içe aktarma ve
  write-only sırlar yeni servisi görmez (step-11.md "Kendin dene").

### Doğrulama

* Birim:
  * saga 37: `SagaTest` 9 (geçişler, geri çekilme), `SagaServiceTest` 8 (bellekte depo; sürüm yarışı ve araya giren
    yeniden gönderim), eşleyici 3, dinleyiciler 2, hata kataloğu 11, `UuidV7Test` 4.
  * payment 64 (`PaymentCommandListenerTest`), booking 73 (`BookingCommandListenerTest`; süre aşımı `PAYING`'i saga'ya
    bırakır), inventory 232.
* PIT (eşik 90): saga %100 (58/58), payment %100, booking %97,6, inventory %99,3.
* JaCoCo: saga satır %99,2, dal %94,3.
* Entegrasyon:
  * saga 153 test.
    * `SagaFlowIT` (Testcontainers Kafka, katılımcılar test yardımcısıyla): satış, satış reddi → iade → `FAILED`,
      ret → yeniden açma ve yeni anahtarla yeni saga, tekrarlanan yanıt.
    * `SagaTimeoutIT`: cevapsız `CHARGE` aynı anahtarla, ayrı `eventId`'lerle yeniden gider, sonra `CAPTURED` ile
      ilerler.
    * `JdbcSagaRepositoryIT` 6, `OutboxIT` 9.
    * Platformun ortak testleri: şema, Quartz cluster, metrikler, güvenlik.
  * Katılımcılar: payment 170 (`PaymentCommandsIT`: CHARGE ve REFUND, tekrarlanan iade, reddedilmiş ödemenin iadesi
    atlanır), booking 180 (`BookingPaymentIT`, `BookingEventsIT`, `BookingExpiryIT`), inventory 285 (`BookingSaleIT`:
    tekrarlanan komut bir kez satar).
* Sözleşme:
  * saga 11: komutların üretici sözleşmeleri (payment 2, inventory 3, booking 3) ve katılımcıların olaylarının
    tüketici testi (`SagaReplyContractTest`).
  * Katılımcıların tüketici sözleşmeleri saga'nın taslaklarıyla: `PaymentCommandContractTest`,
    `SaleCommandContractTest`, `BookingCommandContractTest`.
  * Olayların üretici sözleşmeleri `contracts/saga/` altında.
* Mimari: ArchUnit saga'da da (hexagonal paketler, `ONLY_RESERVATION_EXCEPTIONS_ARE_THROWN`).
  * Kullanılmayan iki kod emekli (`BKG-BUS-0006`, `INV-SYS-0002`, `everyMessageIsUsed`).
* Kır ve gör (step-11.md 1-7): altı deneyin altısı beklenen testi düşürdü. inventory'nin bağlantı denetimi havuzun
  tamamını sayıyordu ve arka plan işleriyle yarışıyordu; artık thread'e bağlı kaynağa bakıyor (open-in-view ile kırıldı).
  * Sürüm koşulu: depo testi.
  * Yeniden karar: yeni yarış testi (PIT bulgusu).
  * Geri çekilme: üç test.
  * Komutun anahtarı: saga'nın üretici ve payment'ın tüketici sözleşmesi; payment'ın birim testi bilerek değil.
  * booking'in `PAYING` ertelemesi: iki test.
* kind: yeni imajlarla smoke ilk koşuda geçti.
  * Ödemenin izi altı serviste; komut span'leri (`payment.commands`, `inventory.commands`, `booking.commands process`)
    izde.
  * Saga'lar `payment_failed` ve `confirmed` ile bitti, iade yok.
  * Dört yayıncının outbox'ı gönderdi.
  * Ölçüm tablosu ve A/B yukarıda.

## Seçeneklerin Artı ve Eksileri

### Ayrı orkestratör servisi (seçilen)

* İyi, çünkü saga'nın durumu ve adımları kendi şemasında, kendi kodunda: booking yalnızca rezervasyonu bilir.
* İyi, çünkü orkestratör ayrı ölçeklenir ve ayrı dağıtılır; bir adım eklemek tek servisi değiştirir.
* Kötü, çünkü bir servis daha: imaj, Helm chart, veritabanı rolü, CI matrisi, kind ve compose kurulumu.
* Kötü, çünkü rezervasyonun durumu iki yerde: booking'in satırı ve saga'nın satırı; ikisi mesajlarla uzlaşır.

### booking'in içinde

* İyi, çünkü yeni servis yok; saga'nın durumu rezervasyonun satırının yanında, aynı işlemde.
* Kötü, çünkü booking hem katılımcı hem yönetici olur: payment ve inventory'nin sonuçlarını yine booking bilir.

### Elle yazılmış durum makinesi (seçilen)

* İyi, çünkü her parça (durum, geçiş, son tarih, yeniden gönderim, telafi) kodda ve testte görünür; ek altyapı yok.
* İyi, çünkü var olan parçalar yetiyor: outbox (ADR-0075), Quartz cluster (ADR-0044), Kafka dinleyicileri (ADR-0072).
* Kötü, çünkü dayanıklı zamanlayıcı, yeniden deneme ve sürümleme bizim; motorların hazır verdiği şeyler.

### Temporal

* İyi, çünkü saga düz Java kodu (`Saga.addCompensation`, `compensate`), zamanlayıcılar ve yeniden denemeler dayanıklı;
  Java SDK 1.42 (Aralık 2026), Spring Boot 4 destekli (`temporal-spring-boot-starter`, 1.34+). Sunucu MIT, SDK
  Apache-2.0.
* Kötü, çünkü ayrı bir sunucu kümesi (frontend, history, matching, worker) ve kendi kalıcılığı (PostgreSQL ya da
  Cassandra, isteğe bağlı Elasticsearch); kind ve CI'da ağır.
* Kötü, çünkü iş akışı kodu deterministik olmalı (G/Ç, saat, rastgelelik yok; değişiklikte `Workflow.getVersion`);
  komutlar outbox yerine Temporal'ın aktivitelerinden gider, ADR-0075'in yolu ikiye bölünür.

### Spring Statemachine

* İyi, çünkü durum ve geçişler bildirimsel, JPA ile kalıcı.
* Kötü, çünkü artık bakımda değil: 4.0.x son açık kaynak sürüm (spring.io, Nisan 2025), Spring Boot 4 desteği yok;
  zamanlayıcılar dayanıklı değil.

### Eventuate Tram Sagas

* İyi, çünkü saga DSL'i (`step().invokeParticipant(...).withCompensation(...)`) ve `saga_instance` tablosu hazır;
  Apache-2.0, 0.27 Spring Boot 4.1 ile derleniyor.
* Kötü, çünkü kendi mesaj tabloları ve ayrı bir Eventuate CDC servisi istiyor: ADR-0075'in outbox'ıyla örtüşüyor.
  Tek bakımcı; zaman aşımı ilkesi belgelenmemiş.

### Camunda 8 (Zeebe)

* İyi, çünkü BPMN ile görsel akış, telafi ve zamanlayıcı olayları; Spring Boot 4 starter'ı var.
* Kötü, çünkü 8.6'dan beri self-managed üretim kullanımı lisanslı (Camunda License 1.0, OSI açık kaynak değil); Zeebe,
  Operate, Identity ve ikincil depolama gerekiyor.

### Conductor (conductor-oss)

* İyi, çünkü JSON iş akışı tanımları, görev başına zaman aşımı ve `failureWorkflow` ile telafi; Apache-2.0.
* Kötü, çünkü ayrı sunucu, Redis ya da PostgreSQL ve Elasticsearch/OpenSearch; Netflix projeyi Aralık 2023'te
  arşivledi, bakım Orkes'te.

### Kafka komut topic'leri, outbox'tan (seçilen)

* İyi, çünkü komut, saga'nın durumuyla aynı işlemde yazılır: orkestratör ölse de komut kaybolmaz (ADR-0075).
* İyi, çünkü katılımcı yavaşken orkestratör beklemez; istemci akışı (202 + sorgu) aynı kalır.
* Kötü, çünkü her adım iki mesaj (komut ve yanıt) ve iki topic geçişi; gecikme koreografiden biraz fazla.

### Senkron HTTP

* İyi, çünkü yanıt aynı çağrıda; kod düz.
* Kötü, çünkü step-08'in sınırları geri gelir (ADR-0074 Bağlam): orkestratör katılımcının süresi kadar bekler, yeniden
  deneme bütçesi istek yolunda; çağrı ile durum yazımı aynı işlemde değil.

### Koreografi kalkar (seçilen)

* İyi, çünkü kodda tek yol; katılımcılar yalnızca kendi komutlarını dinler.
* İyi, çünkü karşılaştırma ADR-0074'ün ölçümleriyle ve `step-10` etiketiyle yapılabiliyor (aynı kind, aynı Gatling).
* Kötü, çünkü iki kipi tek imajla ölçemiyoruz; eski koşu için eski imaj kurulur.

### İkisi yan yana, ayarla seçilir

* İyi, çünkü aynı testler ve aynı yük iki kipte koşar.
* Kötü, çünkü payment ve inventory'de iki dinleyici takımı birlikte yaşar; her değişiklik iki yolda.

## Ek Bilgiler

* Saga kalıbı, orkestrasyon: <https://microservices.io/patterns/data/saga.html> (orkestratör komut gönderir,
  yanıtlara tepki verir; telafi edilebilir, pivot ve yeniden denenebilir adımlar).
* Temporal: <https://docs.temporal.io/develop/java/integrations/spring-boot-integration>,
  <https://docs.temporal.io/design-patterns/saga-pattern>, <https://github.com/temporalio/sdk-java/releases>.
* Spring Statemachine'in bakımı: <https://spring.io/blog/2025/04/21/spring-cloud-data-flow-commercial>,
  <https://github.com/spring-projects/spring-statemachine>.
* Eventuate Tram Sagas: <https://github.com/eventuate-tram/eventuate-tram-sagas>.
* Camunda lisansı: <https://camunda.com/blog/2024/10/camunda-licensing-what-you-need-to-know/>.
* Conductor: <https://github.com/conductor-oss/conductor>.
* Axon 5'te saga kalktı (ticari Workflows'a taşındı):
  <https://docs.axoniq.io/axon-framework-reference/5.3/migration/paths/sagas/>.
* İlgili: ADR-0074 (koreografi), ADR-0075 (outbox), ADR-0072 (olaylar), ADR-0044 (Quartz), ADR-0047 (ödeme ve
  Idempotency-Key). Issue #13; ölçümde bulunan Quartz kilidi ve kind bellek sınırı #65, `http.server.request.duration`
  kardinalitesi #64. Yeniden değerlendirme: payment'ın ödeme listesi ve iade uçları (elle kurtarma), `booking_allocation`'ın
  silinmesi (sonraki göç), saga'nın kesinti süresi (kopya sayısı, PodDisruptionBudget).
* **Güncelleme (2026-12-25, [ADR-0092](0092-sure-asimi-tarama-isi.md)):** ölçümün bulduğu Quartz kilidi kalktı: süre aşımı tekrarlayan bir taramayla
  (#65). Compose'da aynı akışla (saniyede 15, 120 s) kilit sorgusu 8119 çağrıdan 72'ye indi, tetik yazma ve silme yok.
  kind'daki bellek sınırı `infra/k8s/README.md`'de (Bellek): yük ölçümünde LGTM 3 GiB'a kadar büyüyor.
