---
status: "accepted"
date: 2026-12-18
decision-makers: [proje ekibi]
---

# Rezervasyon: müşteri tutar, booking teklifi inventory'den alır; tutma başına tek rezervasyon

## Bağlam ve Problem

inventory-service tutar (slot, adet, aralık; ADR-0034) ve satar (ADR-0042). booking-service'te henüz bir şey yoktu:
yalnızca açılan bir uygulama. step-05.4 rezervasyonu kuruyor. Rezervasyon, ödeme bekleyen bir kayıttır: müşteri,
inventory'deki bir tutma, fiyat, ödemenin son anı. Ödeme step-05.5'te gelir, ödeme gelince booking tutmayı satar
(ADR-0042).

Sorular:

1. Tutmayı kim yapar: müşteri inventory'de mi tutar, yoksa booking müşteri adına mı?
2. booking tutmanın gerçekten var olduğunu, müşterinin olduğunu ve fiyatını nereden bilir?
3. Aynı istek iki kez gelirse (çift tıklama, ağ tekrarı) iki rezervasyon mu olur?
4. Tutmanın süresi dolunca rezervasyona ne olur?
5. booking'in inventory çağrısı nasıl test edilir? Sözleşme testleri step-05.8'de geliyor, imaj step-05.9'da.

## Karar Etkenleri

* Fiyatın tek sahibi inventory: aynı hesap iki yerde olmamalı, istemcinin söylediği fiyata güvenilmemeli.
* Başkasının tutmasına rezervasyon açılmamalı; varlığı da sızmamalı (ADR-0014).
* inventory beklenirken veritabanı bağlantısı tutulmamalı (ADR-0033'ün dersi); inventory yavaşsa booking da
  beklememeli (ADR-0041: 2 saniye).
* Tekrarlanan istek güvenli olmalı, aynı anda gelenler de.
* Türün ayrıntısı booking'e sızmamalı: üç tür (ADR-0034), tek akış.
* Öğretici proje: az yeni kavram, az yeni bağımlılık.

## Değerlendirilen Seçenekler

Tutmayı kim yapar:

* Müşteri tutar, booking'e tutmanın adresiyle gelir
* booking müşteri adına tutar (tek istek: "şu slotları rezerve et")

booking doğrulamayı ve fiyatı nereden alır:

* inventory'de servise özel bir teklif uç noktası (`GET .../holds/{holdId}?holderId=`)
* İstemcinin gönderdiği fiyat
* booking fiyatı kendisi hesaplar (etkinliği okuyup)
* Rezervasyonda satmak (onayı şimdi çağırmak)

Tekrarlanan istek:

* Tutma başına tek rezervasyon: `hold_id` tekil, `insert ... on conflict do nothing`
* `Idempotency-Key` başlığı
* Her istek yeni rezervasyon

Süresi dolan rezervasyon:

* Okurken hesaplanır (`EXPIRED`), satır değişmez
* Zamanlanmış iş satırı günceller

Çağrının testi:

* Sahte inventory, booking'in kendi içinde (servis kendini çağırır)
* WireMock
* Gerçek inventory (Testcontainers ya da iki uygulama aynı testte)

## Karar

**Müşteri tutar.** Müşteri inventory'nin var olan uç noktalarıyla slot, adet ya da aralık tutar; tutma yanıtında
kimliği ve bitişi görür. Sonra `POST /api/v1/bookings` ile tutmanın adresini gönderir:

```json
{ "kind": "SLOT",     "holdId": "…", "eventId": "…" }
{ "kind": "QUANTITY", "holdId": "…", "eventId": "…", "section": "SAHA" }
{ "kind": "RANGE",    "holdId": "…", "resourceId": "…" }
```

Türün gerektirdiği alanlar dolu, diğerleri boş olmalı (`BKG-VAL-0001`). Bölüm kodu inventory'nin kuralıyla
denetlenir (`BKG-VAL-0002`). İkisi de inventory'ye gitmeden döner.

* **Güncelleme (2026-12-21, [ADR-0071](0071-jackson-3-json-politikasi-cok-bicimli-govde.md)):** istek ve yanıt sealed
  arayüz oldu (`@JsonTypeInfo`, `kind` ayırıcı; OpenAPI `oneOf`). Geçerli JSON aynı; türün alanı eksikse doğrulama
  (`PLT-VAL-0001`), `kind` yoksa okunamaz (`PLT-VAL-0002`), başka türün alanı yok sayılır. `BKG-VAL-0001` API'den
  dönmez, `HoldRef.of` veritabanı satırını okurken kalır. Yanıtta türe ait olmayan alan (`"resourceId": null`) yok.

**Teklif inventory'den.** inventory'ye her tür için bir okuma uç noktası eklendi, yalnızca `SERVICE` rolüne açık:

| Tür | Uç nokta |
|---|---|
| Slot | `GET /api/v1/events/{eventId}/holds/{holdId}?holderId=` |
| Adet | `GET /api/v1/events/{eventId}/sections/{section}/holds/{holdId}?holderId=` |
| Aralık | `GET /api/v1/resources/{resourceId}/holds/{holdId}?holderId=` |

Yanıt üç türde aynı: `holdId`, `holderId`, `price`, `expiresAt`. Denetimler onaydakiyle aynı (ADR-0042), yalnızca bir
şey yazılmaz. Tutma yoksa, süresi dolduysa, satıldıysa ya da `holderId` tutan değilse 404 (`INV-BUS-0012`). Etkinlik
iptal edildiyse 409 (`INV-BUS-0019`). Redis'e ulaşılamıyor ve tutma tabloda da yoksa 500 (`INV-SYS-0001`). Fiyatı
satışla aynı kod hesaplar (`SlotSale.priceOf`, `QuantitySale.priceOf`; aralıkta tutmanın fiyatı). Etkinliğin fiyatı
yayından sonra değişmez, yani teklifteki fiyat satıştakiyle aynıdır.

**booking inventory'nin kodunu kendi kararına çevirir.** Çeviri yalnızca bilinen kodlar için yapılır:

| inventory | booking |
|---|---|
| 404 `INV-BUS-0001`, `INV-BUS-0006`, `INV-BUS-0012` | 404 `BKG-BUS-0001` (tutma yok, süresi doldu ya da sizin değil) |
| 409 `INV-BUS-0019` | 409 `BKG-BUS-0002` (etkinlik satışta değil) |
| başka her hata | 502 `PLT-API-0002` (platform, ADR-0041) |
| ulaşılamıyor, 2 saniyede yanıt yok | 502 `PLT-API-0001` |

Bilinmeyen bir 404 "tutma yok" sayılmaz. Örneğin booking'deki yanlış bir yol da 404 döner; müşteri bunu "tutmanız yok"
diye görmemeli. Katalog testi (`AbstractErrorCatalogTest`) inventory kodlarına mesaj istemez
(`remotePrefixes() = {"INV"}`), ama onların fırlatılmasına izin vermez: başka servisin kodu yalnızca okunur.

**Tutma başına tek rezervasyon.** `booking.hold_id` tekildir. Sıra şöyle:

1. Bu tutmanın rezervasyonu var mı? Varsa ve aynı müşterinin aynı adresiyse onu döner (200). inventory'ye gidilmez.
   Başka bir müşterinin ya da başka bir adresin rezervasyonuysa 404 `BKG-BUS-0001` döner: varlığı sızmaz.
2. inventory'den teklif alınır. Bu sırada işlem yok, bağlantı tutulmaz.
3. `insert ... on conflict (hold_id) do nothing`. Bir satır yazıldıysa 201 ve `Location` döner. Yazılmadıysa aynı
   anda gelen öbür istek kazanmıştır: kazanan okunur ve 1. adımdaki kuralla döner.

Depo JPA değil, düz SQL (`JdbcClient`). Tek yazma, kısıt ihlali olmadan "yazıldı mı?" sorusunu cevaplıyor.
inventory'nin `event_pool` ve `sale` tabloları da aynı yolu izliyor (ADR-0040, ADR-0042). Rezervasyonu güncelleyen
ilk iş ödeme (step-05.5); JPA seçimi orada yeniden tartılır.

**Süre dolunca: `EXPIRED` okurken hesaplanır.** Tabloya yazılan tek durum `PENDING_PAYMENT`. `expiresAt` tutmanın
bitişidir; o an geçince yanıt `EXPIRED` der, satır değişmez. Ödeme (step-05.5) ödemeden önce süreye bakar. Süresi
dolanları kapatan, bildirim gönderen bir iş gerekirse Quartz'la gelir (step-05.6, ADR-0044).

**Olay yok.** Rezervasyonun açıldığını dinleyen bir şey henüz yok. ADR-0043'e göre dinleyicisi olmayan olay
yayınlanmaz; booking'in olayları Kafka ve outbox ile step-08'de gelir.

**Test: sahte inventory booking'in içinde.** `FakeInventory` (integrationTest), inventory'nin üç teklif yolunu aynı
uygulamada açar. `spring.http.serviceclient.inventory.base-url` booking'in kendi adresine bakar. ADR-0041'deki
`AbstractServiceCallIT` de böyle çalışıyor: istemci platformun token'ını Keycloak'tan alır, istek ağdan geçer,
güvenlik zinciri `SERVICE` rolünü ister, hata ProblemDetail ve `errorCode` ile döner. Sahte inventory çağıranın
`booking-service` olduğunu ve hangi yolu çağırdığını kaydeder. Gerçek inventory ile sözleşme step-05.8'de gelir
(Spring Cloud Contract, inventory'nin ürettiği stub'lar).

**Gateway.** `/api/v1/bookings/**` booking-service'e gider, belgesi Swagger UI'da listelenir. Eksik olan
`/api/v1/resources/**` (aralık tutmaları) da inventory'ye yönlendirildi.

### Neden

* Müşteri tutar: tutma zaten müşterinin uç noktası ve kendi akışı var. Müşteri seçer, sayacı görür, vazgeçer, bırakır.
  booking bunun bir kopyasını yapsaydı inventory'nin müşteri API'sini ikinci kez taşırdı. Ayrıca kendi hatalarını
  (409 `INV-BUS-0011`, 400 `INV-VAL-0023`) tek tek çevirmek zorunda kalırdı.
* Teklif: booking fiyatı bilmeli (ödeme tutarı), ama hesabı bilmemeli. İstemcinin fiyatına güvenmek, müşterinin kendi
  fiyatını yazmasıdır. Rezervasyonda satmak ise ödemeyi beklemeden yeri kalıcı yapardı; süre dolunca geri almak
  telafi demektir (step-09–11).
* `hold_id` tekil: tutma zaten tek kullanımlık ve müşterinin elinde bir kimlik. Ayrı bir `Idempotency-Key` aynı işi
  ikinci bir değerle yapardı; o anahtar ödeme isteğinde anlamlı (step-05.5), çünkü orada doğal bir anahtar yok.
* Okurken `EXPIRED`: doğru durum için bir işe gerek yok, işin gecikmesi yanlış durum göstermez.
* Sahte inventory: WireMock 4 henüz beta (4.0.0-beta.46). WireMock 3, Spring Boot 4'ün Jetty 12.1'iyle çakışıyor;
  ancak gölgelenmiş (`wiremock-standalone`) paketiyle çalışır. İçerideki sahte inventory yeni bağımlılık istemiyor ve
  WireMock'un taklit edemeyeceği iki şeyi gerçekten sınıyor: token alma ve platformun hata biçimi. Gerçek inventory'nin
  imajı step-05.9'a kadar yok.

## Sonuçlar

* İyi: booking fiyatı hesaplamaz, yanlış bir fiyat yazamaz; üç tür tek akış.
* İyi: tekrarlanan ve aynı anda gelen istek tek rezervasyon; inventory bekleme sırasında bağlantı tutulmaz.
* İyi: inventory'nin bilinmeyen hatası müşteriye yanlış bir karar olarak gitmez.
* Kötü: müşteri iki istek yapar (tut, rezerve et). İkisinin arasında tutma düşerse rezervasyon 404 alır.
* Kötü: teklif ile satış arasında etkinlik iptal edilebilir; o zaman satış 409 alır (ADR-0042), rezervasyon ödemede
  kapanır (step-05.5).
* Kötü: sahte inventory gerçek inventory'nin yanlış bir kopyası olabilir. Sözleşme testleri bu boşluğu step-05.8'de
  kapatır.

## Doğrulama

Ölçüldü (2026-12-18, Spring Boot 4.2.0, PostgreSQL ve Redis Testcontainers, Keycloak 26.8.2):

| Ne | Sonuç |
|---|---|
| booking-service testleri | 49 birim + 66 IT (step-05.3: 26 + 56), hepsi geçti; `BookingApiIT` 10 test |
| inventory-service testleri | 242 birim + 186 IT (step-05.3: 233 + 181), hepsi geçti; teklif: üç serviste `Quote` birim testleri, üç API testinde (slot Redis açık ve kapalı) `quote` |
| platform-starter testleri | 155 birim + 77 IT, hepsi geçti; payment ve notification 27 + 56, gateway 27 + 31 |
| PIT | booking 26/26 (satır 68/69); inventory 264/265 (693/699, hayatta kalan eskisi); platform 51/53 |
| OpenAPI sözleşmesi | inventory yalnızca ekleme (240 satır: üç teklif uç noktası, `HoldQuoteResponse`); booking yalnızca ekleme (295 satır: üç uç nokta) |
| Uygulanmış göçler | değişmedi; booking'e `V1__booking.sql` eklendi |
| Canlı deneme (yerel Keycloak, PostgreSQL, Redis) | adet tutması 2 × 300 TRY → rezervasyon 201, `600.00 TRY`, `PENDING_PAYMENT`; aynı istek 200 ve aynı kimlik; John 404 `BKG-BUS-0001`; inventory kapalıyken 502 `PLT-API-0001` |

Geliştirme sırasında bulunanlar:

| Sorun | Düzeltme |
|---|---|
| Katalog testi booking'deki `INV-BUS-0012`'yi mesajı olmayan kod saydı | platformun katalog testine `remotePrefixes()`: başka servisin kodu yalnızca okunur, fırlatılırsa ya da katalogda olursa test düşer |
| Bilinmeyen tür (`"kind": "TABLE"`) `PLT-VAL-0001` değil `PLT-VAL-0002` aldı: gövde okunamıyor | test ve API belgesi düzeltildi |
| Gateway'de `/api/v1/resources` yönlendirilmiyordu: aralık tutması gateway'den yapılamıyordu | rota eklendi |
| Swagger UI listesi ada göre sıralı; gateway testi sırayı varsayıyordu | test adla arar |
| booking PIT %62: `UuidV7` ve `BookingId.toString` test edilmemişti | inventory'nin `UuidV7Test`'i booking'e alındı |

Kır ve gör:

| Bozma | Sonuç |
|---|---|
| `insert`'ten `on conflict (hold_id) do nothing` kaldırıldı | `concurrentRequestsForOneHoldMakeOneBooking` düştü: eşzamanlı istekler `booking_hold_id_key` ihlaliyle 500 aldı |
| Var olan rezervasyonda müşteri denetimi kaldırıldı (yalnızca adres karşılaştırıldı) | `someoneElsesHoldIsNotFound` düştü: John, Ayşe'nin rezervasyonunu 200 ile aldı |
| inventory'nin her 404'ü "tutma yok" sayıldı | `HttpInventoryHoldsTest.anythingElseStaysABadGateway` düştü: `PLT-API-0404` 502 yerine `BKG-BUS-0001` oldu |
| inventory teklifinde tutanın denetimi kaldırıldı | `SlotHoldServiceTest.Quote.someoneElsesExpiredOrSoldHoldIsNotFound` düştü: Zeynep, Ayşe'nin tutmasının teklifini aldı |


## Seçeneklerin Artı ve Eksileri

### Müşteri tutar

* İyi, çünkü tutmanın akışı (seç, gör, bırak) zaten inventory'de ve müşterinin.
* İyi, çünkü booking türün ayrıntısını bilmez, yalnızca adresi taşır.
* Kötü, çünkü iki istek var; arada tutma düşebilir.

### booking müşteri adına tutar

* İyi, çünkü müşteri tek istek yapar.
* Kötü, çünkü booking inventory'nin tutma API'sini ve hatalarını üç tür için kopyalar.
* Kötü, çünkü tutmanın sahibi booking olurdu (servis token'ı); "bırak" ve "kimin tuttuğu" iki servise dağılırdı.

### Teklif uç noktası

* İyi, çünkü fiyatı ve denetimi tek kod yapar (satışla aynı).
* İyi, çünkü bir şey yazmaz: tekrarı da yarışı da yok.
* Kötü, çünkü inventory'de üç yeni uç nokta.

### İstemcinin gönderdiği fiyat

* Kötü, çünkü müşteri kendi fiyatını yazar; satış fiyatı ayrıca hesaplasa da rezervasyon yanlış tutarı gösterir.

### booking fiyatı hesaplar

* Kötü, çünkü hesap iki serviste olur (bölüm fiyatı × adet, slotların toplamı, aralığın fiyatı); biri değişince öbürü
  yanlış kalır.

### Rezervasyonda satmak

* İyi, çünkü yer hemen kalıcı olur.
* Kötü, çünkü ödenmeyen rezervasyonun yeri satılmış kalır; geri almak telafi gerektirir (step-09–11).

### `hold_id` tekil

* İyi, çünkü doğal anahtar: tutma tek kullanımlık, kimliği müşteride.
* İyi, çünkü aynı anda gelen istekleri tek bir cümle (`on conflict do nothing`) çözer.
* Kötü, çünkü aynı tutmayla başka bir adres gönderen istek, 409 yerine 404 alır.

### `Idempotency-Key` başlığı

* İyi, çünkü genel bir yol; doğal anahtarı olmayan istekte (ödeme) gerekir.
* Kötü, çünkü burada doğal anahtar var; ikinci bir anahtarın saklanması ve süresi gerekir.

### Her istek yeni rezervasyon

* Kötü, çünkü çift tıklama iki rezervasyon açar; ikincisinin ödemesi satışta başarısız olur.

### Okurken `EXPIRED`

* İyi, çünkü iş yok; durum hiçbir zaman gecikmez.
* Kötü, çünkü tablodaki durum sorguda tek başına yetmez (`status = 'PENDING_PAYMENT' and expires_at > now()`).

### Zamanlanmış iş

* İyi, çünkü tablodaki durum doğrudan okunur; süresi dolan için bildirim de gönderilebilir.
* Kötü, çünkü iş gecikince durum yanlıştır; tek kopyada çalışması için Quartz cluster gerekir (step-05.6).

### Sahte inventory, booking'in içinde

* İyi, çünkü yeni bağımlılık yok; token, güvenlik zinciri ve hata biçimi gerçek.
* İyi, çünkü platformun aynı yolu (`AbstractServiceCallIT`) zaten kullanıyor.
* Kötü, çünkü sahte inventory elle yazılır; gerçek inventory'den ayrışabilir (step-05.8 kapatır).

### WireMock

* İyi, çünkü yaygın; gecikme ve hata kolayca kurulur.
* Kötü, çünkü 4.x beta; 3.x Spring Boot 4'ün Jetty'siyle çakışır, gölgelenmiş paket gerekir.
* Kötü, çünkü token'ı da taklit etmek gerekir; servis token'ının yolu sınanmaz.

### Gerçek inventory

* İyi, çünkü gerçek sözleşme.
* Kötü, çünkü imaj yok (step-05.9); iki uygulamayı tek testte açmak, iki şemayı ve iki Redis önekini kurmak demek.

## Daha Fazla Bilgi

* İlgili: ADR-0014 (yok ile başkasının aynı yanıtı), ADR-0024 (JPA; burada düz SQL), ADR-0033 (işlem içinde dış çağrı
  yok), ADR-0034 (üç ayırma türü), ADR-0041 (servis token'ı, zaman aşımı, hata çevirisi), ADR-0042 (satış onayı),
  ADR-0043 (olay yok), ADR-0044 (zamanlanmış işler).
* Spring Framework, HTTP Interface:
  <https://docs.spring.io/spring-framework/reference/integration/rest-clients.html#rest-http-interface>
* PostgreSQL, `INSERT ... ON CONFLICT`: <https://www.postgresql.org/docs/current/sql-insert.html#SQL-ON-CONFLICT>
* Stripe, tekrarlanabilir istekler (`Idempotency-Key`): <https://docs.stripe.com/api/idempotent_requests>
* WireMock sürümleri (4.x beta): <https://github.com/wiremock/wiremock/releases>
* Spring Cloud Contract (step-05.8): <https://docs.spring.io/spring-cloud-contract/reference/>
* Sonraki: ödeme ve satış onayı (step-05.5), süresi dolanlar için iş (step-05.6), sözleşme testleri (step-05.8),
  rezervasyon olayları (step-08), telafi (step-09–11).
