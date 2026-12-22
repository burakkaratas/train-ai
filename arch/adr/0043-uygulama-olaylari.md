---
status: "accepted"
date: 2026-12-18
decision-makers: [proje ekibi]
---

# Uygulama olayları: Spring'in olayları, yan etki işlemden sonra; yalnızca kaybolması zarar vermeyen işler

## Bağlam ve Problem

Bir use case kendi kuralını uygular, sonra başka işler de tetikler. Bugün bunları kendisi çağırır, ya da hiç
çağırmaz:

* `EventService.cancel` (bir `@Transactional` işlem) etkinliği iptal eder, kaynağı bırakır. Redis'teki slot ve adet
  tutmaları ise süreleri dolana kadar (en çok 10 dakika) kalır: satılamazlar (ADR-0042, `INV-BUS-0019`), ama listede
  ve boş yer sayısında boşuna yer tutarlar. Redis'e işlemin içinden gidilirse veritabanı bağlantısı Redis beklenirken
  tutulur (ADR-0033) ve iptal geri alınırsa (sürüm çakışması) Redis'te silinen geri gelmez.
* Reddedilen istekler (401, 403) hiçbir serviste loglanmıyor; "kim, hangi role, hangi adrese" sorusunun yanıtı yok.
* Satış (ADR-0042), rezervasyonun durumu (step-05.4) ve ödeme (step-05.5) ileride başka servislere duyurulacak
  (Kafka, step-08; outbox ile güvence, step-10).

Soru: servis içinde "bu oldu" demenin yolu ne, olay dinleyiciye ne zaman ulaşır ve **nerede kullanılmaz**?

## Karar Etkenleri

* Use case yalnızca kendi kuralını bilir; kuralın parçası olmayan yan etkiler ondan ayrılır.
* Yan etki işlem commit edildikten sonra çalışmalı: geri alınan işlemin izi dışarı sızmamalı.
* Hexagonal yapı (ADR-0010): domain Spring'i bilmez; dinleyici bir giriş adapter'ıdır (bir HTTP isteği ya da
  zamanlayıcı gibi dışarıdan gelen bir tetik).
* Platform kuralı: yetenek bütün servislere platform ve mimari kurallarla gelir.
* Olay bellekte; süreç ölürse gider. Kaybolmaması gereken iş bu mekanizmaya emanet edilmez.

## Değerlendirilen Seçenekler

* **Doğrudan çağrı** (bugünkü gibi; use case her ilgiliyi çağırır)
* **Spring `ApplicationEventPublisher`, use case'te doğrudan; dinleyici `@TransactionalEventListener`**
* **Aynısı, yayıncı bir giden port arkasında** (`DomainEvents.publish`)
* **Spring Data `AbstractAggregateRoot` / `@DomainEvents`** (olay `save` ile yayınlanır)
* **Spring Modulith Event Publication Registry** (olay bir tabloya yazılır, tamamlanmayan yeniden gönderilir)
* **Doğrudan Kafka'ya yazmak** (servis içinde olay yok)

## Karar

**Spring'in uygulama olayları**:

1. Olaylar domain'de değişmez `record`'lar, geçmiş zamanda (`EventCancelled`): yalnızca kimlikler ve gereken
   değerler.
2. Use case `ApplicationEventPublisher`'ı doğrudan alır. Arayüz tek metotlu: birim testi `events::add` verir, sahte
   bir sınıf gerekmez. Application katmanı zaten Spring'in işlem ve bileşen anotasyonlarını kullanıyor; bir port
   yalnızca bir aktarma katmanı ekler.
3. Dinleyiciler `adapter.in.event` paketinde (ArchUnit `EVENT_LISTENERS_ARE_INBOUND_ADAPTERS`; platformun kendi
   dinleyicileri hariç). Evre açıkça yazılır: `@TransactionalEventListener(phase = AFTER_COMMIT)`. İşlem dışında
   yayınlanan olay bu dinleyiciye **hiç ulaşmaz**; `fallbackExecution = true` yalnızca bilinçli seçilir.
4. Dinleyici aynı thread'de çalışır; hatası loglanır, use case'in yanıtını değiştirmez (commit olmuştur).
5. Kaybolma: süreç commit ile dinleyici arasında ölürse olay gider. Bu yüzden yalnızca kaybolması zarar vermeyen
   işler olaya bağlanır.

### Nerede (araştırma, 2026-12-18)

Kodda kuralın dışında kalan her yan etki ve yakın adımların ihtiyaçları tek tek incelendi:

| Yer | Olay | Dinleyici ne yapar | Karar |
|---|---|---|---|
| inventory, etkinlik iptali | `EventCancelled` | Redis'teki o etkinliğin slot ve adet tutmalarını siler (`SCAN` + `UNLINK`, anahtar öneki etkinliğin) | **step-05.3**, `AFTER_COMMIT`. Kaybolursa tutmalar süreleri dolunca gider |
| platform, reddedilen istek | Spring Security `AuthorizationDeniedEvent`, kimlik doğrulama hatası olayları | WARN log (kullanıcı, istenen yetki, adres) ve sayaç | **step-05.3**, bütün servislerde. Yetki olaylarının yayıncısı platformda tanımlanır (Spring Security'de varsayılan yayıncı yok) |
| inventory, satış | `SlotsSold`, `PlacesSold`, `RangeSold` | Redis tutmasını bırakmak | **Olay değil.** Satış kendi kısa işleminde yazılır, use case işlem dışında (ADR-0033); `AFTER_COMMIT` dinleyicisi hiç çağrılmazdı. Bırakma satışın parçası, yerinde kalır. Olay step-08'de Kafka köprüsü için gelir |
| inventory, yayınlama | — | Slotlar ve havuz | **Olay değil.** Aynı işlemde, kuralın parçası: biri olmazsa yayın da olmaz |
| inventory, erteleme | `EventRescheduled` | Tutanlara ve alıcılara bildirim | step-08 (notification); bugün dinleyicisi yok, olay yazılmaz |
| booking, rezervasyon açıldı | — | Süre aşımı işinin planlanması | **Olay değil** (step-05.6): Quartz'ın JDBC deposu Spring'in işlemine katılır (`LocalDataSourceJobStore`), plan rezervasyonla aynı işlemde yazılır |
| booking, payment, durum değişikliği | `BookingConfirmed`, `PaymentCaptured` ... | Kafka'ya duyuru | step-08'de dinleyici; step-10'da outbox: işlem içindeki dinleyici (`BEFORE_COMMIT`) outbox satırını aynı işlemde yazar. Bugünkü yayın noktası o güne kadar değişmez |
| platform, hata kataloğu değişikliği | — | Redis duyurusu ve önbelleğin atılması | **Değişmez.** Yazma işlem dışında (otomatik commit), duyuru zaten yazmadan sonra |

### Neden

* *Doğrudan çağrı* iptalde Redis'i işlemin içine sokar ve her yeni yan etki use case'i değiştirir.
* *Giden port* domain'i değil yalnızca application'ı Spring'den ayırırdı; application zaten Spring'li. Tek metotlu
  arayüz testte portun yaptığını yapar.
* *`@DomainEvents`* yalnızca Spring Data `save` ile çalışır; inventory'nin yarısı JDBC (ADR-0040), olaylar orada
  yayınlanmazdı.
* *Modulith kaydı* olayı kalıcı yapar ve yeniden dener; değeri servisler arası güvence. O soru step-10'da outbox
  seçenekleriyle birlikte yanıtlanır; burada eklemek iki adımın kararını öne çeker.
* *Doğrudan Kafka* step-08'den önce yok; servis içi yan etki için ağ ve broker gerekir.

## Sonuçlar

* İyi: iptal Redis'e dokunmadan commit edilir; geri alınan iptal Redis'e hiç dokunmaz.
* İyi: reddedilen istekler her serviste aynı biçimde loglanır ve sayılır; servis bir şey yazmaz.
* İyi: step-08'in Kafka köprüsü ve step-10'un outbox'ı bir dinleyici olarak eklenir; use case değişmez.
* Kötü: akış kodda tek yerde okunmaz; olay → dinleyici bağlantısı tiplerle bulunur.
* Kötü: işlem dışında yayınlanan olay `@TransactionalEventListener`'a sessizce ulaşmaz; testsiz fark edilmez.
* Kötü: commit ile dinleyici arasında süreç ölürse olay kaybolur; buna dayanan iş yalnızca step-10'dan sonra.

## Doğrulama

Ölçüldü (2026-12-18, Spring Boot 4.2.0, Spring Security 7.2.0, PostgreSQL ve Redis Testcontainers, Keycloak 26.8.2):

| Ne | Sonuç |
|---|---|
| `EventCancellationIT` (2 test) | iptal commit edilince etkinliğin Redis anahtarlarının hepsi silindi, öbür etkinliğinkiler kaldı; testin `BEFORE_COMMIT` dinleyicisiyle düşürülen iptalde (500, etkinlik `PUBLISHED`) anahtarlar aynen kaldı |
| `SecurityEventsIT` (4 test) | token'sız istek `AuthorizationDeniedEvent` (filtre zinciri), geçersiz token `AuthenticationFailureBadCredentialsEvent`, yetmeyen rol `AuthorizationDeniedEvent` (method security); her biri tek WARN satırı; izin verilen istek olay yayınlamadı |
| Ölçülen, belgede yazmayan | platform yayıncı tanımlamadan önce `@PreAuthorize` reddi hiç olay yayınlamadı; filtre zinciri yayınladı |
| inventory-service testleri | 233 birim (`CancelledEventHoldServiceTest` 4, `EventServiceTest`'te olay denetimi) + 181 IT (step-05.2: 228 + 179), hepsi geçti |
| platform-starter testleri | 154 birim + 77 IT (step-05.2: 73), hepsi geçti |
| booking, payment, notification | her biri 26 birim (yeni mimari kuralı dahil) + 56 IT, hepsi geçti |
| api-gateway | 26 birim + 31 IT, hepsi geçti |
| PIT (inventory) | 257 mutasyondan 256'sı öldürüldü, satır kapsamı %99 (668/674); platform 53'ten 51 |
| OpenAPI sözleşmeleri, uygulanmış göçler | değişmedi |

Geliştirme sırasında bulunanlar:

| Sorun | Düzeltme |
|---|---|
| `@RecordApplicationEvents` hiçbir güvenlik olayı görmedi: `RANDOM_PORT`'ta istekler sunucunun thread'lerinde, kayıt yalnızca test thread'inde | testte olayları toplayan bir dinleyici bean'i |
| Testin `KEYS` çağrısı `NOPERM` aldı: servisin Redis kullanıcısına `@dangerous` yasak (ADR-0029) | test de üretim kodu gibi `SCAN` kullanır |

Kır ve gör:

| Bozma | Sonuç |
|---|---|
| Dinleyici `@EventListener` (işlemin içinde) | `aRolledBackCancellationLeavesTheHolds` düştü: iptal geri alındı, tutmalar silinmişti |
| Dinleyici `application.service` altında | `EVENT_LISTENERS_ARE_INBOUND_ADAPTERS` düştü |
| Slot tutmalarının kalıbı (`hold:{etkinlik}:[0-9a-f]*`) kaldırıldı | `theHoldsLeaveRedisAfterTheCancellation` düştü: tutmanın kendisi Redis'te kaldı |
| `AuthorizationEventPublisher` bean'i kaldırıldı | `aMissingRoleIsDeniedByMethodSecurity` düştü: olay ve satır yok; öbür iki ret testi geçti |

## Seçeneklerin Artı ve Eksileri

### Doğrudan çağrı

* İyi: akış tek yerde, ek kavram yok.
* Kötü: use case her yan etkiyi bilir; Redis işlem içinde ya da use case işlemi kendisi bölmek zorunda.

### `ApplicationEventPublisher` + `@TransactionalEventListener`

* İyi: Spring Framework'te hazır; işlemin evresine bağlanır (`BEFORE_COMMIT`, `AFTER_COMMIT`, `AFTER_ROLLBACK`,
  `AFTER_COMPLETION`); `@Order` ile sıralanır.
* İyi: testte olaylar kaydedilir (`@RecordApplicationEvents`); birim testinde tek satırlık lambda.
* Kötü: bellekte; süreç ölürse olay gider. `AFTER_COMMIT` dinleyicisi veritabanına yazacaksa kendi işlemini
  (`REQUIRES_NEW`) açmalı.

### Yayıncı bir giden port arkasında

* İyi: application Spring'in olay API'sini bilmez; başka bir yayıncıya geçmek tek sınıf.
* Kötü: bir arayüz ve bir adapter daha; application yine Spring'li, kazanç yok.

### `AbstractAggregateRoot` / `@DomainEvents`

* İyi: olay aggregate'te birikir, yayın kendiliğinden.
* Kötü: yalnızca Spring Data repository `save`'inde; JDBC yollarında yok, domain Spring Data'ya bağlanır.

### Spring Modulith Event Publication Registry

* İyi: olay işlemle aynı anda tabloya yazılır; tamamlanmayan yeniden gönderilir, Kafka'ya dışa aktarılabilir;
  `@ApplicationModuleListener` (`@Async`, `REQUIRES_NEW`, `@TransactionalEventListener`) hazır kalıp.
* Kötü: her serviste bir tablo ve yeni bağımlılık; servis içi temizlik için fazla, outbox kararını öne çeker.

### Doğrudan Kafka

* İyi: olay başka servislere de gider.
* Kötü: step-08'den önce yok; işlemle tutarlılık yine outbox ister.

## Daha Fazla Bilgi

* Spring Framework, uygulama olayları:
  <https://docs.spring.io/spring-framework/reference/core/beans/context-introduction.html#context-functionality-events>
* Spring Framework, işleme bağlı olaylar (`@TransactionalEventListener`, `fallbackExecution`):
  <https://docs.spring.io/spring-framework/reference/data-access/transaction/event.html>
* Spring Framework, testte olaylar (`@RecordApplicationEvents`):
  <https://docs.spring.io/spring-framework/reference/testing/testcontext-framework/application-events.html>
* Spring Security, yetkilendirme olayları (`AuthorizationDeniedEvent`, `SpringAuthorizationEventPublisher`):
  <https://docs.spring.io/spring-security/reference/servlet/authorization/events.html>
* Spring Security, kimlik doğrulama olayları:
  <https://docs.spring.io/spring-security/reference/servlet/authentication/events.html>
* Spring Framework, `LocalDataSourceJobStore` (Quartz Spring işlemine katılır):
  <https://docs.spring.io/spring-framework/docs/current/javadoc-api/org/springframework/scheduling/quartz/LocalDataSourceJobStore.html>
* Spring Data, aggregate root'tan olay yayını:
  <https://docs.spring.io/spring-data/commons/reference/repositories/core-domain-events.html>
* Spring Modulith, olaylar ve Event Publication Registry: <https://docs.spring.io/spring-modulith/reference/events.html>
* İlgili: ADR-0010 (hexagonal paket yapısı), ADR-0033 (Redis beklenirken bağlantı tutulmaz), ADR-0042 (satış onayı),
  ADR-0044 (Quartz); step-08 (Kafka), step-10 (Transactional Outbox).
* **Güncelleme (2026-12-20, [ADR-0060](0060-loglama-standardi.md)):** güvenlik satırlarının adı artık OWASP Logging
  Vocabulary'den: `authorization-denied` → `authz_fail`, `authentication-failed` → `authn_login_fail`
  (`SecurityEvent` enum'u); satır `tags: ["security"]` taşır ve Collector türü bu işaretten türetir. Geçersiz token'ın
  satırında exception `setCause` ile (`error.type`), mesaj sabit ("Authentication failed"). Olay mekanizması
  (dinleyici, yayıncı, üç ret) değişmedi.
* **Güncelleme (2026-12-21, [ADR-0072](0072-kafka-avro-olaylar-bildirim.md)):** rezervasyon olayları Kafka'ya gider; yayın giden port (`BookingEvents`) ve
  adapter'ı (`KafkaBookingEvents`). booking'in yazmaları tek ifadelik ve işlemsiz olduğu için port yazma döndükten (commit)
  sonra doğrudan çağrılır, `@TransactionalEventListener` gerekmez; bir yazma işleme girerse yayın buradaki AFTER_COMMIT
  dinleyicisine taşınır. Kaybolmama hâlâ step-10'un (outbox) işi: broker kapalıyken olay uyarı loguyla kaybolur.
* **Güncelleme (2026-12-22, [ADR-0075](0075-transactional-outbox.md)):** servisler arası olaylar Transactional Outbox'tan
  gider: adapter'lar `Outbox.add` ile olayı durumu yazan işleme yazar (`OutboxBookingEvents`, `OutboxPaymentEvents`,
  `OutboxSaleEvents`), platformun yayınlayıcısı commit'ten sonra gönderir. Yazma ile olay `TransactionOperations` ile
  tek işlemde; AFTER_COMMIT dinleyicisine taşımak gerekmedi. Buradaki "Modulith kaydı" sorusu orada yanıtlandı: kendi
  yayınlayıcımız seçildi. Servis içi olaylar (iptal, Redis) bu ADR'deki gibi.
