# Servis Haritası

Karar: [ADR-0005](adr/0005-mikroservisler-monorepo-bagimsiz-build.md)

## Bounded context'ler ve servisler

Her servis bir DDD *bounded context*'tir: kendi dili (ubiquitous language), kendi verisi ve kendi sorumluluğu vardır.
Aynı kelime farklı context'lerde farklı anlama gelebilir. Örneğin "slot" inventory-service'te fiziksel bir yerdir
(salon, sıra, numara), booking-service'te ise sadece bir kimlik ve fiyattır.

| Servis | Bounded context | Alt alan türü | Sorumluluk | Sahip olduğu veri | Port |
|---|---|---|---|---|---|
| **api-gateway** | Edge | - | Tek giriş noktası, routing, rate limit, servis başına devre kesici, traceId üretimi | Redis: hız sınırının sayaçları | 8080 |
| **inventory-service** | Etkinlik kataloğu | Destekleyici | Etkinlik, salon ve slot bilgisi, slot durumu ve geçici tutma (hold) | `event_db`: etkinlik, salon, slot. Redis: hold kayıtları | 8081 |
| **booking-service** | Rezervasyon | **Çekirdek** | Rezervasyon yaşam döngüsü | `booking_db`: rezervasyon, outbox | 8082 |
| **payment-service** | Ödeme | Genel | Dış ödeme sağlayıcısını taklit eder; hata ve gecikme üretebilir | `payment_db`: rezervasyonun ya da üyelik döneminin ödemesi, iade | 8083 |
| **notification-service** | Bildirim | Destekleyici | Olaylara tepki olarak kullanıcıya TR/EN bildirim | `notification_db`: gönderim kaydı | 8084 |
| **saga-service** | Ödeme orkestrasyonu | Destekleyici | Ödeme saga'sını yürütür: katılımcıların olaylarını okur, sıradaki komutu verir, cevapsız komutu yeniden gönderir, ret ve hatada telafi (iade, yeniden açma) | `saga_db`: saga ve adımları, outbox | 8085 |
| **membership-service** | Üyelik | Destekleyici | Sağlayıcının sürümlü üyelik planları (step-15.3, [ADR-0103](adr/0103-uyelik-plani-surumleri.md)); üye olma, ilk ücret, dönem sonunda iptal (step-15.4, [ADR-0104](adr/0104-uyelik-ve-ucreti.md)); yenileme, `PAST_DUE`, bitiş ve üyenin bildirimleri (step-15.6, [ADR-0106](adr/0106-uyelik-yenileme-ve-bildirimleri.md)) | Şema `membership`: `plan`, `plan_version` (yalnızca eklenir), `membership`, outbox | 8089 |
| **reporting-service** | Raporlama (okuma modeli) | Genel | Liste, KPI ve raporlar: adı belli, salt okur `GET`'ler; sağlayıcı yalnızca kendi satırlarını görür (`ReportScope`, step-14.4) | ClickHouse `reporting`: okuma modeli (`booking.events`, `payment.events`, `inventory.events`, `inventory.catalog`, `membership.events` ve `membership-payment.events`'ten, toplu dinleyici, step-14.5, step-14.6, step-15.7), önceden hesaplanmış raporlar (MV, step-14.6), sağlayıcının satır politikası (step-14.7), göç geçmişi; Redis: raporların önbelleği (`reporting:report:*`, 30 s, step-14.8) | 8086 |
| **web-bff** | Ön yüz kapısı (BFF) | Destekleyici | Tarayıcı uygulamalarının (müşteri, sağlayıcı; React) girişi, oturumu ve API kapısı: Keycloak girişi (Authorization Code + PKCE, gizli istemci), token'lar Redis'teki oturumda, `/api/v1/**` kullanıcının token'ıyla api-gateway'e (token relay), CSRF, `/api/me`, statik dosyalar jar'dan (step-17.2) | Redis `web_bff:*`: yalnızca oturumlar (Spring Session). Veritabanı yok, Kafka yok | [ADR-0095](adr/0095-web-on-yuzu-react-ve-bff.md), [ADR-0096](adr/0096-web-bff-ve-on-yuz-calisma-alani.md) |
| **platform-starter** | - (kütüphane) | - | Güvenlik (JWT doğrulama, step-01.14; roller, hiyerarşi, `@PreAuthorize`, `AuthenticatedUser`, step-01.15; OpenAPI belgesi ve Swagger UI, step-01.16); hata modeli (ProblemDetail, hata kataloğu) ve traceId, step-01.17; dil seçimi (TR, EN) ve kısıt mesajları, step-01.18; ECS JSON log biçimi ve log bağlamı (`trace.id`, `user.id`, `errorCode`), step-01.19. İş mantığı **içermez** | - | - |

**Hedef: genel rezervasyon (ADR-0034, step-04.6).** Proje bilet sisteminden genel bir rezervasyon sistemine dönüşüyor:

| Servis | Hedefte |
|---|---|
| **inventory-service** (eski event-service, step-04.7) | Envanter: kaynak (salon, oda, stüdyo; `Venue`'nun genellemesi, step-04.8), etkinlik (kaynakta bir aralık), üç ayırma türünün tutması: birim (slot), adet (ayakta bölüm, ders; step-04.12), zaman aralığı (etkinliklerin aralığı step-04.8, oda tutması ve kiralama koşulları step-04.9). Çakışma kuralları burada. |
| booking-service | Rezervasyon tek bir tutmadan oluşur, türü etiket olarak taşır; kuralı bilmez. |
| notification-service | Şablon türe göre (step-08.2). |
| api-gateway, payment-service | Değişmez. |

Roller `CUSTOMER`, `PROVIDER` (eski `ORGANIZER`), `ADMIN`; hata kodu öneki `INV` (eski `EVT`). Adlar step-04.7'de
değişti (ADR-0035).

*Alt alan türü (DDD):* **Çekirdek** işi farklılaştıran alandır, en çok emek buraya harcanır.
**Destekleyici** alan gereklidir ama farklılaştırıcı değildir. **Genel** alan hazır çözümle karşılanabilir
(gerçek hayatta Stripe, iyzico gibi bir ödeme sağlayıcısı).

## Context map

```mermaid
flowchart LR
    client([İstemci]) --> gw[api-gateway]
    gw --> ev[inventory-service<br/>Etkinlik kataloğu]
    gw --> bk[booking-service<br/>Rezervasyon]

    bk -- "HTTP: teklif<br/>(customer-supplier)" --> ev

    bk -. "booking.events: CREATED, PAYMENT_REQUESTED,<br/>CONFIRMED, FAILED, EXPIRED" .-> sg[saga-service<br/>Ödeme orkestrasyonu]
    bk -. "booking.events<br/>(published language)" .-> nt[notification-service<br/>Bildirim]
    pay[payment-service<br/>Ödeme] -. "payment.events: CAPTURED, DECLINED,<br/>FAILED, REFUNDED" .-> sg
    ev -. "inventory.events: SOLD, REJECTED" .-> sg
    sg == "payment.commands: CHARGE, REFUND" ==> pay
    sg == "inventory.commands: CONFIRM_SALE" ==> ev
    sg == "booking.commands: CONFIRM, REOPEN, FAIL" ==> bk
    gw --> mb[membership-service<br/>Üyelik]
    mb == "membership-payment.commands: CHARGE" ==> pay
    pay -. "membership-payment.events: CAPTURED,<br/>DECLINED, FAILED" .-> mb
    mb -. "membership-notice.events" .-> nt
    gw --> rp[reporting-service<br/>Okuma modeli]
    bk -. "booking.events" .-> rp
    pay -. "payment.events" .-> rp
    ev -. "inventory.events: SOLD<br/>inventory.catalog" .-> rp
    mb -. "membership.events" .-> rp
    pay -. "membership-payment.events" .-> rp
```

- Düz çizgi: senkron HTTP (HTTP Interface, step-05). Kesikli çizgi: asenkron Kafka olayı (step-08.2). Kalın çizgi: Kafka
  komutu (step-11).
- **Orkestrasyon (step-11, [ADR-0076](adr/0076-saga-orkestrasyon.md)):** ödemeyi saga-service yürütür. Katılımcılar
  (booking, payment, inventory) kendi olayını yayınlar ve yalnızca saga-service'in komutunu dinler; birbirlerinin
  olaylarını okumaz. Saga'nın durumu (adım, sürüm, son tarih) saga-service'in veritabanında, cevap gelmeyen komut
  süre dolunca aynı anahtarla yeniden gönderilir. step-09'un koreografisi ([ADR-0074](adr/0074-saga-koreografi.md))
  bunun yerini verdi; booking'in ödeme ve satış HTTP çağrıları kalktı.
- **Üyelik ücreti (step-15.4, [ADR-0104](adr/0104-uyelik-ve-ucreti.md)):** saga'dan geçmez; iki katılımcı var, telafi yok. Ücretin
  topic'leri rezervasyonunkinden ayrıdır, saga onu görmez; raporlama plan gelirini ayrı bir tabloda ve uçta tutar (step-15.7,
  [ADR-0107](adr/0107-uyelik-ekranlari-ve-raporlari.md)). `membership.events`'in (üyeliğin tam hali, sıkıştırılmış topic)
  tüketicisi inventory: yerel kopya, indirim, erken erişim ve kota (step-15.5, [ADR-0105](adr/0105-uyeligin-rezervasyona-etkisi.md)). Üyenin
  e-postaları ayrı ve süreli `membership-notice.events`'ten, notification-service gönderir (step-15.6).
- **Gateway (step-12, [ADR-0077](adr/0077-gateway-hiz-siniri-devre-kesici-sureler.md)):** her API isteği çağıran
  başına sayılır (dakikada 600; aşan 429 + `Retry-After`, Redis yoksa geçer) ve servisin devresinden geçer (açıkken
  503 `PLT-API-0004`). Süre önündeki Envoy'da (12 s, belge 5 s), gateway'in okuma süresi 10 s. `X-Forwarded-*` servise
  yalnızca iç ağdan güvenilerek taşınır: `Location` istemcinin adresini gösterir.
- **Transactional Outbox (step-10, [ADR-0075](adr/0075-transactional-outbox.md)):** kesikli ve kalın çizgilerin her biri
  yayıncının `outbox_event` tablosundan çıkar: olay ya da komut durumla aynı işlemde yazılır, platformun yayınlayıcısı
  commit'ten sonra gönderir. Broker kapalıyken servis çalışmaya devam eder, kayıtlar bekler.
- **Okuma modeli (step-14.5, [ADR-0082](adr/0082-okuma-modelinin-beslenmesi.md)):** reporting-service booking ve
  payment olaylarını toplu dinler, ClickHouse'a tablo başına tek INSERT'le yazar. Tekilleştirme aggregate sürümüyle
  (olaydaki `version`): aynı durum değişikliği kaç kez gelirse gelsin raporda bir kez. Bozuk kayıt DLT'ye, ClickHouse
  kapalıyken parti bekler.
- **Önceden hesaplama (step-14.6, [ADR-0083](adr/0083-onceden-hesaplama-materialized-view.md)):** inventory satılanı
  (`SaleEvent`, bölüm ya da aralık) ve kataloğu (`inventory.catalog`: kaynağın bölümleri ve kapasitesi, etkinliğin son
  sürümü) yayınlar. Huni artımlı MV'den, gelir ve etkinlik doluluğu dakikada bir yenilenen MV'den, kaynak doluluğu ham
  sorguyla.
- **Customer-supplier:** booking-service (müşteri) inventory-service'in (tedarikçi) API'sine bağımlıdır.
  Tedarikçi, müşteriyi kırmadan API'sini geliştirmekle yükümlüdür (contract test, step-05).
- **Anti-corruption layer:** booking-service, ödeme sağlayıcısının modelini kendi modeline çeviren bir katmanla konuşur.
  Sağlayıcı değişirse rezervasyon modeli etkilenmez.
- **Published language:** Olaylar, servislerin ortak sözleşmesidir. Kod olarak paylaşılmaz, şema olarak belgelenir
  (step-08.2, Avro; her topic'in şeması üreticisinde).

## Kurallar

1. **Veri sahipliği:** Bir servis başka bir servisin veritabanına **asla** doğrudan erişmez. Veri sadece API veya olay ile alınır.
   Her servisin ayrı veritabanı ve ayrı veritabanı kullanıcısı olur (step-02).
2. **Kod paylaşımı yok:** Servisler birbirinin kodunu (sınıf, DTO, entity) import etmez.
   İstisnalar iş mantığı içermeyen iki kütüphanedir: `platform-starter` (step-01.14, ADR-0013) ve sadece testlerde kullanılan
   `architecture-rules` (ADR-0010).
3. **Bağımsız build:** Her servis kendi klasöründe `./gradlew build` ile tek başına derlenir, test edilir ve paketlenir.
4. **Bağımsız dağıtım:** Bir servisin yeni sürümü, diğerlerini yeniden dağıtmayı gerektirmemelidir.
5. **İç yapı hexagonal:** Her servisin içi `domain`, `application` (`port/in`, `port/out`, `service`) ve `adapter` (`in`, `out`)
   paketlerine ayrılır. Kurallar her serviste `ArchitectureTest` ile denetlenir ([ADR-0010](adr/0010-hexagonal-paket-yapisi-ve-archunit.md)).

## Port haritası

| Bileşen | Port | Paket | İskelet | İş mantığı |
|---|---|---|---|---|
| api-gateway | 8080 | `com.reservation.gateway` | step-01.7 | step-12 |
| inventory-service | 8081 | `com.reservation.inventory` | step-01.3 | step-01.12, step-02 |
| booking-service | 8082 | `com.reservation.booking` | step-01.7 | step-05 |
| payment-service | 8083 | `com.reservation.payment` | step-01.7 | step-05 |
| notification-service | 8084 | `com.reservation.notification` | step-01.7 | step-08.2 |
| saga-service | 8085 | `com.reservation.saga` | step-11 | step-11 |
| reporting-service | 8086 | `com.reservation.reporting` | step-14.4 | step-14.4 |
| backoffice-service | 8087 | `com.reservation.backoffice` | step-14.11 | step-14.11 |
| web-bff | 8088 | `com.reservation.webbff` | step-17.2 | step-17.3 |
| membership-service | 8089 | `com.reservation.membership` | step-15.3 | step-15.3 |

| Altyapı | Port | Adım |
|---|---|---|
| Keycloak (OIDC) | 8180 (yönetim portu 9000 host'a açık değil) | step-01.13 |
| Keycloak'ın PostgreSQL'i | host'a açık değil | step-01.13 |
| PostgreSQL | 5432 | step-02 |
| Redis | 6379 | step-04.1 (servis başına ACL kullanıcısı ve önek, ADR-0029) |
| Kafka | 9092 | step-08.2 |
| Kafka UI | 8090 | step-08.2 |
| Grafana (otel-lgtm) | 3000 | step-06 |
| OTLP gRPC / HTTP | 4317 / 4318 | step-06 |
| SonarQube | 9000 | step-05 |
