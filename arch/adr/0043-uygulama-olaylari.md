---
status: "proposed"
date: 2026-12-18
decision-makers: [proje ekibi]
---

# Uygulama olayları: Spring `ApplicationEventPublisher`, işlemden sonra dinleyici; servis içinde, kalıcı değil

Önerildi; step-05.3'te uygulanıp ölçülünce kabul edilir.

## Bağlam ve Problem

Bir use case bir iş yapar, sonra başka işleri de tetikler. Bugün bunları kendisi çağırır:

* `EventService.cancel` (bir `@Transactional` işlem) etkinliği iptal eder ve kaynağı bırakır. Redis'teki slot ve adet
  tutmaları ise süreleri dolana kadar (en çok 10 dakika) kalır: satılamazlar (ADR-0042, `INV-BUS-0019`) ama boşuna
  yer tutarlar. Use case'in bunları bırakması gerekir. Redis'e işlemin içinden gidilirse veritabanı bağlantısı Redis
  beklenirken tutulur (ADR-0033) ve işlem geri alınırsa Redis'te yapılan geri alınmaz.
* Satış (ADR-0042), rezervasyonun durumu (step-05.4) ve ödeme (step-05.5) sonradan başka servislere duyurulacak
  (Kafka, step-08). Use case her yeni ilgiliyi bilmek zorunda kalmamalı.

Soru: servis içinde "bu oldu" demenin yolu ne, ve olay ne zaman dinleyiciye ulaşmalı?

## Karar Etkenleri

* Use case yalnızca kendi kuralını bilir; yan etkiler (Redis temizliği, metrik, sonra Kafka köprüsü) ondan ayrılır.
* Yan etki işlem **commit edildikten sonra** çalışmalı: geri alınan işlemin olayı dışarı sızmamalı.
* Hexagonal yapı (ADR-0010, `infra/architecture-rules`): domain Spring'i bilmez; dinleyici bir giriş adapter'ıdır.
* Platform kuralı: yetenek bütün servislere platform ve mimari kurallarla gelir.
* Olayın kaybolması kabul edilebilir mi? Kaybolmaması gereken olay (servisler arası) step-10'un (Transactional
  Outbox) konusu; bu adım onu çözmüş gibi davranmamalı.

## Değerlendirilen Seçenekler

* **Doğrudan çağrı** (bugünkü gibi; use case her ilgiliyi çağırır)
* **Spring `ApplicationEventPublisher` + `@TransactionalEventListener(phase = AFTER_COMMIT)`**, olay bir giden port
  arkasında
* **Spring Data `AbstractAggregateRoot` / `@DomainEvents`** (olay `save` ile yayınlanır)
* **Spring Modulith Event Publication Registry** (olay bir tabloya yazılır, tamamlanmayan yeniden gönderilir)
* **Doğrudan Kafka'ya yazmak** (servis içinde olay yok)

## Önerilen Karar

**Spring'in uygulama olayları**, işlemden sonra dinleyici:

1. Olaylar domain'de değişmez `record`'lar (`EventCancelled`, `SlotsSold` ...): geçmiş zaman, yalnızca kimlikler ve
   gereken değerler.
2. Use case olayı bir giden port üzerinden yayınlar (`DomainEvents.publish(...)`); platform onu
   `ApplicationEventPublisher` ile karşılar. Application katmanı Spring'in olay API'sini doğrudan bilmez.
3. Dinleyiciler `adapter.in.event` paketinde, `@TransactionalEventListener(phase = AFTER_COMMIT)`; işlem dışında
   yayınlanan olay için `fallbackExecution = true` bilinçli seçilir. ArchUnit: dinleyici yalnızca bu pakette, olay
   tipleri domain'de.
4. Dinleyici aynı thread'de çalışır (varsayılan). Uzun işi olan dinleyici `@Async` ile platformun sanal thread
   yürütücüsüne geçer; hata loglanır, use case'in yanıtını değiştirmez.
5. İlk kullanım: `EventCancelled` → Redis'teki o etkinliğin slot ve adet tutmaları bırakılır.
6. Kaybolma: süreç commit ile dinleyici arasında ölürse olay gider. Bu yüzden yalnızca **kaybolması zarar vermeyen**
   işler olaya bağlanır (Redis temizliği: tutmanın süresi zaten dolar). Servisler arası olaylar step-08'de Kafka'ya,
   step-10'da outbox ile güvenceye alınır.

### Neden

* *Doğrudan çağrı* bugün çalışıyor ama her yeni yan etki use case'i değiştirir ve Redis'i işlemin içine sokar.
* *`@DomainEvents`* yalnızca Spring Data `save` ile çalışır; inventory'nin yarısı JDBC (`JdbcEventPoolRepository`,
  `JdbcResourceOccupancy`, ADR-0040), olaylar orada yayınlanmazdı.
* *Modulith kaydı* olayı kalıcı yapar ve yeniden dener; asıl değeri servisler arası güvence. O soru step-10'da
  outbox seçenekleriyle birlikte yanıtlanır. Burada eklemek iki adımın kararını öne çekerdi.
* *Doğrudan Kafka* step-08'den önce yok, servis içindeki yan etkiler için de fazla.

## Sonuçlar

* İyi: use case kısalır; yan etki ayrı test edilir (`@RecordApplicationEvents` ile "olay yayınlandı", dinleyici ayrı).
* İyi: Redis işlemi commit'ten sonra; geri alınan iptal Redis'e dokunmaz.
* İyi: step-08'in Kafka köprüsü bir dinleyici olarak eklenir; use case değişmez.
* Kötü: akış kodda tek yerde okunmaz; olay → dinleyici bağlantısı adlarla bulunur.
* Kötü: commit ile dinleyici arasında süreç ölürse olay kaybolur; buna dayanan iş yalnızca step-10'dan sonra.

## Doğrulama

step-05.3'te ölçülecek. Önerilen deneyler:

* İptal edilen etkinliğin Redis tutmaları bırakılır; iptal işlemi geri alınırsa (sürüm çakışması) tutmalar kalır.
* Dinleyici hata atarsa iptal yine 200 döner, hata loglanır.
* Kır ve gör: `AFTER_COMMIT` yerine `@EventListener` → geri alınan iptalde de tutmalar silinir, test düşer.

## Seçeneklerin Artı ve Eksileri

### Doğrudan çağrı

* İyi: akış tek yerde, ek kavram yok.
* Kötü: use case her yan etkiyi bilir; Redis işlem içinde ya da use case işlemi kendisi bölmek zorunda.

### `ApplicationEventPublisher` + `@TransactionalEventListener`

* İyi: Spring Framework'te hazır; işlemin evresine bağlanır (`BEFORE_COMMIT`, `AFTER_COMMIT`, `AFTER_ROLLBACK`).
* İyi: testte olaylar kaydedilir (`@RecordApplicationEvents`).
* Kötü: bellekte; süreç ölürse olay gider. `AFTER_COMMIT` dinleyicisi yeni bir işlem açacaksa `REQUIRES_NEW` ister.

### `AbstractAggregateRoot` / `@DomainEvents`

* İyi: olay aggregate'te birikir, yayın kendiliğinden.
* Kötü: yalnızca Spring Data repository `save`'inde; JDBC yollarında yok, domain Spring Data'ya bağlanır.

### Spring Modulith Event Publication Registry

* İyi: olay tabloya işlemle birlikte yazılır; tamamlanmayan yeniden gönderilir, Kafka'ya dışa aktarılabilir.
* Kötü: her serviste bir tablo ve yeni bir bağımlılık; servis içi temizlik için fazla, outbox kararını öne çeker.

### Doğrudan Kafka

* İyi: olay başka servislere de gider.
* Kötü: step-08'den önce yok; servis içi yan etki için ağ ve broker gerekir; işlemle tutarlılık yine outbox ister.

## Daha Fazla Bilgi

* Spring Framework, uygulama olayları:
  <https://docs.spring.io/spring-framework/reference/core/beans/context-introduction.html#context-functionality-events>
* Spring Framework, işleme bağlı olaylar (`@TransactionalEventListener`):
  <https://docs.spring.io/spring-framework/reference/data-access/transaction/event.html>
* Spring Framework, testte olaylar (`@RecordApplicationEvents`):
  <https://docs.spring.io/spring-framework/reference/testing/testcontext-framework/application-events.html>
* Spring Data, aggregate root'tan olay yayını:
  <https://docs.spring.io/spring-data/commons/reference/repositories/core-domain-events.html>
* Spring Modulith, olaylar ve Event Publication Registry: <https://docs.spring.io/spring-modulith/reference/events.html>
* İlgili: ADR-0010 (hexagonal paket yapısı), ADR-0033 (Redis beklenirken bağlantı tutulmaz), ADR-0042 (satış onayı);
  step-08 (Kafka), step-10 (Transactional Outbox).
