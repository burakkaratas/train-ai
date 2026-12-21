t---
status: "accepted"
date: 2026-12-14
decision-makers: [proje ekibi]
---

# REST API'yi yolda sürümle (`/api/v1`), kimlikleri UUID v7 yap, durumu komut uç noktalarıyla değiştir ve listeleri cursor ile sayfala

## Bağlam ve Problem

inventory-service ilk iş API'sini açıyor: etkinlik oluşturma, okuma, listeleme ve etkinliğin yaşam döngüsü (yayınla, ertele,
iptal et). Gateway (step-12), booking-service (step-05) ve ileride bir web arayüzü bu API'yi kullanacak. Beş servis aynı
kuralları izlemeli; ilk API'de verilen kararlar diğerlerine kopyalanır.

Baştan cevaplanması gereken sorular:

1. API nasıl **sürümlenir**? Uyumsuz bir değişiklik geldiğinde eski istemciler ne olur?
2. Kaynak **kimliği** ne olur? Sıralı sayı mı, rastgele UUID mi, zaman sıralı UUID mi?
3. Durum değişikliği nasıl ifade edilir? `PUT`/`PATCH` ile alan güncellemesi mi, iş anlamı taşıyan **komutlar** mı?
4. Liste nasıl **sayfalanır**? `offset` mi, cursor mu?
5. Domain nesnesi doğrudan JSON'a mı çevrilir, ayrı **DTO** mu kullanılır? Doğrulama nerede yapılır?

## Karar Etkenleri

* **Geriye uyumluluk:** Yeni sürüm eskisini bozmadan yanında yaşayabilmeli.
* **Görünürlük ve basitlik:** Sürüm, log'da, tarayıcıda ve `curl` ile kolayca görülmeli; gateway'de yol bazlı yönlendirme kolay olmalı.
* **İş anlamı:** API, domain'deki kuralları (sadece taslak yayınlanır, iptal edilen değişmez) açıkça yansıtmalı (ADR-0010).
* **Ölçeklenme:** Kimlik ve sayfalama, step-02'deki Postgres indeksinde ve büyük tablolarda iyi davranmalı.
* **Dağıtık üretim:** Kimlik veritabanına gitmeden, servis içinde üretilebilmeli (outbox, step-10; saga, step-09).
* **Hazır araç:** Spring Framework 7'nin yerleşik desteği varsa elle çözüm yazılmamalı.

## Değerlendirilen Seçenekler

Sürümleme:

* **Yol segmenti (`/api/v1/events`), Spring 7'nin yerleşik API versiyonlamasıyla**
* İstek başlığı (`API-Version: 1`)
* Media type parametresi (`Accept: application/json;version=1`)
* Sorgu parametresi (`?version=1`)
* Sürümleme yok (sadece geriye uyumlu değişiklik)

Kimlik:

* `Long`, veritabanı sırası (`IDENTITY` / `SEQUENCE`)
* UUID v4 (rastgele)
* **UUID v7 (zaman sıralı, RFC 9562)**
* ULID / TSID gibi kütüphane formatları

Durum değişikliği:

* `PUT` ile tüm kaynağın değiştirilmesi
* `PATCH` (JSON Merge Patch, RFC 7396)
* **Komut uç noktaları: `POST /events/{id}/publish`, `/reschedule`, `/cancel`**

Sayfalama:

* `offset` / `page` + `size`
* **Cursor (keyset): `?limit=20&after=<id>`**

Temsil:

* Domain nesnesini doğrudan döndürmek
* **Ayrı istek ve yanıt DTO'ları (record)**

## Karar

Seçilen seçenekler: **yolda sürüm, Spring 7 yerleşik versiyonlamasıyla**; **UUID v7**; **komut uç noktaları**;
**cursor sayfalama**; **ayrı DTO'lar**.

```
POST /api/v1/events                     201 Created + Location: /api/v1/events/{id}
GET  /api/v1/events/{id}                200 | 404
GET  /api/v1/events?limit=20&after={id} 200 { items: [...], next: "<id>" | null }
POST /api/v1/events/{id}/publish        200 | 404 | 409
POST /api/v1/events/{id}/reschedule     200 | 400 | 404 | 409   gövde: { startsAt }
POST /api/v1/events/{id}/cancel         200 | 404 | 409
```

### Sürümleme

```yaml
spring:
  mvc:
    apiversion:
      use:
        path-segment: 1   # /api/{version}/... yolundaki 1 numaralı (0'dan sayılır) segment
      supported: 1
```

```java
@RequestMapping("/api/{version}/events")
class EventController {
    @PostMapping(version = "1")
    ResponseEntity<EventResponse> create(...) { ... }
}
```

* Spring Framework 7, API versiyonlamayı çekirdeğe ekledi: sürüm bir `ApiVersionResolver` ile istekten okunur
  (yol, başlık, sorgu parametresi veya media type), mapping'lerdeki `version` özniteliğiyle eşlenir.
  Desteklenmeyen sürüm `InvalidApiVersionException` ile **400** döner; eksik sürüm `MissingApiVersionException` ile 400.
  Elle `/v1` öneki ve sürüm başına controller kopyası yazmaya gerek kalmaz.
  ([Spring Framework Reference: API Versioning](https://docs.spring.io/spring-framework/reference/web/webmvc-versioning.html),
  [Spring Blog: API Versioning in Spring](https://spring.io/blog/2025/09/16/api-versioning-in-spring/))
* Yolu seçtik, çünkü gateway yönlendirmesi (step-12), log ve tarayıcıda en görünür ve önbelleklenebilir biçimdir.
  Zalando yönergeleri media type versiyonlamayı önerir ve URL'de sürümü yasaklar; bu bilinçli olarak kabul ettiğimiz bir
  farktır (bkz. aşağıda artı ve eksiler).
* Sürüm, tüm uygulama için `/api/{version}` önekinde **tek bir yerdedir**. Yeni bir sürüm, aynı controller'da
  `version = "2"` olan yeni bir metottur; değişmeyen uç noktalar `version = "1+"` (1 ve sonrası) ile tek kalır.
* **Güncelleme (step-01.16, ADR-0015):** mapping `/api/v{version}/...` oldu. `{version}` yalnızca sayıyı yakalar; sabit
  `v` öneki yolda kalır. İstemcinin gördüğü adres değişmedi (`/api/v1/events`). Ama belge artık adresi doğru gösteriyor
  (eskisi `/api/1/events` yazıyordu) ve `/api/1/events` 404 dönüyor. `path-segment: 1` aynı kaldı.
* **Güncelleme (2026-12-21, [ADR-0071](0071-jackson-3-json-politikasi-cok-bicimli-govde.md)):** `null` alanların yazılması
  (`next: null`), `Instant`'ın ISO-8601 UTC biçimi ve `BigDecimal`'in düz yazımı artık platformun JSON politikasında
  açıkça ayarlı ve testli; yanlış türdeki değer (`2.5` tamsayı alana, `"2"` sayıya) 400 `PLT-VAL-0002`.

### Kimlik: UUID v7

* 48 bitlik milisaniye zaman damgası + 74 bit rastgele. Ardışık üretilen kimlikler B-tree indekste yan yana düşer
  (v4'ün indeks dağınıklığı yoktur), yine de tahmin edilemez ve servisler arasında koordinasyon gerektirmez.
  ([RFC 9562, Bölüm 5.7 ve 6.2](https://www.rfc-editor.org/rfc/rfc9562.html))
* Kimlik servis içinde, veritabanına gitmeden üretilir: aggregate kaydedilmeden önce kimliği bellidir. Outbox (step-10)
  ve saga (step-09) olaylarında bu gereklidir.
* JDK 25'te v7 üreten bir API yoktur. JDK 26 `UUID.ofEpochMillis(long)` ekliyor (JDK-8334015). O zamana kadar
  `domain/UuidV7` sınıfında küçük bir üretici yazdık; ek kütüphane almadık.
  ([JDK-8334015 inceleme konuşması](https://mail.openjdk.org/pipermail/core-libs-dev/2025-November/155280.html))
* Kimlik, domain'de `EventId` value object'idir; çıplak `UUID` olarak dolaşmaz.

### Komut uç noktaları

* `PUT`/`PATCH` ile istemci "status alanını PUBLISHED yap" diyebilir. O zaman sunucu, gövdedeki alan farkından hangi iş
  işleminin kastedildiğini çıkarmak ve geçersiz geçişleri (CANCELLED → PUBLISHED) elle yakalamak zorundadır.
  Komut uç noktası ise niyeti açıkça taşır ve domain metoduna birebir eşlenir: `publish` → `Event.publish()`.
  ([Jimmy Bogard: CQRS and REST, the perfect match](https://lostechies.com/jimmybogard/2016/06/01/cqrs-and-rest-the-perfect-match),
  [CodeOpinion: Is a REST API with CQRS possible?](https://codeopinion.com/is-a-rest-api-with-cqrs-possible/))
* Port'lar da aynı ayrımı izler (CQS): `EventCommands` durumu değiştirir, `EventQueries` sadece okur. Güvenlik adımında
  (step-01.15) komutlar ve sorgular farklı rollere açılacak; ayrım bunu kolaylaştırır.
* Geçersiz durum geçişi **409 Conflict** döner; kaynak var ama mevcut durumu isteği kabul etmiyor.

### Cursor sayfalama

* `?limit=20&after=<son görülen id>`. Sorgu "bu kimlikten büyük ilk N kayıt"tır: `WHERE id > :after ORDER BY id LIMIT :n`.
  Sayfa ne kadar derinde olursa olsun indeksten sabit sayıda kayıt okunur; `OFFSET 100000` ise önceki 100 000 satırı
  okuyup atar. Ayrıca sayfalar arasında kayıt eklenince satırlar kayıp veya tekrar etmez.
  ([Markus Winand: No Offset](https://use-the-index-luke.com/no-offset),
  [GitLab: Pagination guidelines](https://docs.gitlab.com/development/database/pagination_guidelines/))
* UUID v7 zaman sıralı olduğu için kimliğe göre sıralama, oluşturulma sırasına göre sıralamadır. Ayrı bir `created_at`
  sütununa ve bileşik cursor'a şimdilik gerek yoktur.
* Yanıt `next` alanı taşır; `null` ise son sayfadır. Servis `limit + 1` kayıt okuyarak sonraki sayfanın varlığını
  ek bir `COUNT` sorgusu olmadan anlar.
* `limit` 1 ile 100 arasındadır (`@Min`, `@Max`); sınır dışı 400 döner.

### DTO'lar ve doğrulama

* Controller domain nesnesi döndürmez. `CreateEventRequest`, `RescheduleEventRequest`, `EventResponse` ve
  `EventPageResponse` ayrı record'lardır. Domain'e alan eklemek API sözleşmesini kendiliğinden değiştirmez.
* **Biçim** kuralları DTO'da Bean Validation ile denetlenir (`@NotBlank`, `@Size(max = 200)`, `@Positive`);
  **iş** kuralları domain'dedir (başlangıç gelecekte olmalı, sadece taslak yayınlanır). Domain, Bean Validation'a
  bağımlı değildir (ADR-0010) ve kendi değişmezlerini HTTP'den bağımsız olarak korur.
* Zamanlar `Instant` olarak, ISO-8601 UTC biçiminde taşınır (`2027-03-01T19:00:00Z`). Saat, domain'e `Clock`'tan alınmış
  `now` parametresiyle verilir; testler `Clock.fixed` ile zamanı sabitler.

### Sonuçlar

* İyi, çünkü sürüm, kimlik, güncelleme ve sayfalama için beş servisin izleyeceği tek bir kural seti var.
* İyi, çünkü Spring 7 yerleşik versiyonlaması sayesinde sürüm desteği yapılandırmadır; desteklenmeyen sürüm kendiliğinden 400 döner.
* İyi, çünkü API iş dilini konuşuyor; her uç nokta bir domain metoduna karşılık gelir.
* İyi, çünkü cursor sayfalama ve UUID v7, step-02'deki Postgres indeksiyle ölçeklenecek biçimde seçildi.
* Kötü, çünkü yol segmenti versiyonlaması **tüm** controller yollarına uygulanır. Sürümsüz bir yol (ör. `/internal/thread-info`)
  sürüm olarak ayrıştırılmaya çalışılır ve `IllegalStateException: Invalid API version format` hatası verir. Bu yüzden
  `ThreadInfoController` da `/api/v1/internal/thread-info` yoluna taşındı. Actuator etkilenmez; kendi handler mapping'i vardır.
* Kötü, çünkü cursor sayfalama sayfa numarasına ("5. sayfaya git") ve toplam sayıya izin vermez. Biletleme arayüzünde
  "daha fazla yükle" yeterli olduğu için kabul edildi.
* Kötü, çünkü cursor değeri çıplak bir UUID'dir; Google AIP-158 cursor'ların opak olmasını önerir. Sıralama seçenekleri
  geldiğinde (ör. tarihe göre) cursor, sıralama alanını da taşıyan opak bir token'a dönüşecek.
  ([Google AIP-158: Pagination](https://google.aip.dev/158))
* Nötr, çünkü veri şimdilik bellekte (`InMemoryEventRepository`, `ConcurrentSkipListMap`). step-02'de JPA adapter'ı
  aynı `EventRepository` port'unu gerçekleştirecek; controller ve servis değişmeyecek.

**Geçici kalanlar:**

* **API korumasız.** Kimlik doğrulama step-01.13 ile step-01.15 arasında gelir (Keycloak, JWT, rol ve sahiplik).
* **Hatalar geçici.** Domain şimdilik `IllegalArgumentException` (400) ve `IllegalStateException` (409) fırlatıyor;
  `TemporaryErrorMapping` bunları `ProblemDetail`'e çeviriyor. step-01.17'de kodlu, i18n destekli hata modeli gelir.
  Bu adımda yaşanan bir hata, genel JDK exception'larını yakalamanın tehlikesini gösterdi: Spring'in kendi
  `IllegalStateException`'ı (yukarıdaki sürüm hatası) da 409'a dönüştü ve asıl sorunu gizledi. Kalıcı hata modelinde
  yalnızca kendi exception tiplerimiz yakalanacak. (Not, step-01.17: `TemporaryErrorMapping` silindi; ADR-0016.)

### Doğrulama

* `EventTest`, `UuidV7Test`: domain kuralları ve UUID v7 biçimi (sürüm, varyant, zaman damgası, sıralama), Spring olmadan.
* `EventServiceTest`: gerçek servis, `InMemoryEventRepository` ve `Clock.fixed`; Mockito yok.
* `EventControllerWebTest` (`@WebMvcTest` + `@MockitoBean`): 201 ve `Location`, ISO tarih biçimi, doğrulama 400,
  bilinmeyen kimlik 404, `/api/v9` 400, geçersiz geçiş 409, `limit=1000` 400.
* `EventApiIT` (tam uygulama, gerçek port): oluştur → yayınla → ertele → iptal et → tekrar iptal 409; cursor ile iki sayfa.
* ArchUnit kuralları (ADR-0010): controller `adapter/in/web` içinde, domain Spring'e bağımlı değil.

## Seçeneklerin Artı ve Eksileri

### Yol segmenti (`/api/v1/...`)

* İyi, çünkü en yaygın ve en görünür biçimdir; tarayıcı, `curl`, log ve gateway yönlendirmesi için ek bilgi gerekmez.
* İyi, çünkü URL önbellek anahtarıdır; farklı sürümler farklı önbellek girdileridir.
* Kötü, çünkü REST açısından aynı kaynağın iki URI'si olur (`/v1/events/1` ve `/v2/events/1`).
* Kötü, çünkü Spring 7'de yol versiyonlaması bütün yolları kapsar; sürümsüz yollar ayrıca ele alınmalıdır.

### İstek başlığı (`API-Version: 1`)

* İyi, çünkü URI sürümden bağımsızdır.
* Kötü, çünkü tarayıcıda ve log'da görünmez; önbelleklerin `Vary: API-Version` ile ayrıca yapılandırılması gerekir.

### Media type parametresi

* İyi, çünkü HTTP içerik pazarlığıyla (content negotiation) uyumludur; Zalando yönergelerinin tercihidir.
  ([Zalando RESTful API Guidelines](https://opensource.zalando.com/restful-api-guidelines/))
* Kötü, çünkü istemciler ve araçlar için en zahmetli biçimdir; hata ayıklarken sürüm gözden kaçar.

### Sorgu parametresi

* İyi, çünkü eklemesi kolaydır.
* Kötü, çünkü sürüm, filtre ve sayfalama parametreleriyle karışır; isteğe bağlı görünür.

### Sürümleme yok

* İyi, çünkü sadece geriye uyumlu değişikliklere (alan ekleme) izin verip sürüm hiç açmamak en basit yoldur.
* Kötü, çünkü uyumsuz değişiklik gerektiğinde (alan silme, anlam değişikliği) hiçbir kaçış yolu bırakmaz.
  Spring 7 ile sürüm desteği ucuz olduğu için baştan açtık; yine de amaç yeni sürüm açmak değil, uyumlu kalmaktır.

### `Long` kimlik (veritabanı sırası)

* İyi, çünkü küçük, okunaklı ve indeks dostudur.
* Kötü, çünkü kimlik ancak veritabanına yazınca belli olur; outbox ve saga'da olayın kimliği önceden gerekir.
* Kötü, çünkü tahmin edilebilir (`/events/1`, `/events/2`) ve toplam kayıt sayısını dışarı sızdırır.

### UUID v4

* İyi, çünkü JDK'da hazırdır (`UUID.randomUUID()`) ve tahmin edilemez.
* Kötü, çünkü rastgele olduğu için B-tree indeksin her yerine yazar; büyük tablolarda sayfa bölünmesi ve önbellek kaybı yaratır.
  ([RFC 9562, Bölüm 2.1](https://www.rfc-editor.org/rfc/rfc9562.html#section-2.1))
* Kötü, çünkü sıralanamaz; cursor sayfalama için ayrı bir zaman sütunu gerekir.

### UUID v7

* İyi, çünkü v4'ün avantajlarını (dağıtık üretim, tahmin edilemezlik) zaman sıralamasıyla birleştirir.
* İyi, çünkü standarttır (RFC 9562) ve Postgres `uuid` tipinde doğrudan saklanır.
* Kötü, çünkü oluşturulma zamanını sızdırır (milisaniye). Etkinlikler için sorun değildir.
* Kötü, çünkü JDK 25'te üretici yok; kendimiz yazdık. Java'nın `UUID.compareTo` metodu işaretli (signed) karşılaştırır,
  Postgres işaretsiz. Zaman kısmı bugünkü tarihlerde işaret bitine ulaşmadığı için milisaniyeler arası sıra aynıdır; aynı
  milisaniyedeki kimliklerin sırası farklı olabilir. Bellek adapter'ı bunu yorumda belirtir; step-02'de veritabanı sırasıyla
  yeniden doğrulanacak.

### ULID / TSID

* İyi, çünkü v7 ile benzer zaman sıralı özellikler sunar; TSID 64 bittir.
* Kötü, çünkü standart değildir ve ek kütüphane gerektirir; RFC 9562 aynı ihtiyacı standart olarak karşılıyor.

### `PUT` (tüm kaynağın değiştirilmesi)

* İyi, çünkü idempotenttir ve HTTP anlamı açıktır.
* Kötü, çünkü istemci tüm kaynağı göndermek zorundadır ve sunucu "ne değişti?" sorusunu fark hesaplayarak cevaplar;
  iş kuralları (geçerli durum geçişleri) gövde karşılaştırmasına gömülür.

### `PATCH` (JSON Merge Patch, RFC 7396)

* İyi, çünkü sadece değişen alanlar gönderilir. ([RFC 7396](https://www.rfc-editor.org/rfc/rfc7396))
* Kötü, çünkü `{"status": "PUBLISHED"}` iş niyetini değil veri değişikliğini anlatır; `null` ile "alanı sil" ve "gönderilmedi"
  ayrımı ek karmaşıklık getirir.

### Komut uç noktaları

* İyi, çünkü niyet URI'dedir ve her komut tek bir domain metoduna eşlenir; yetki (step-01.15) ve olay üretimi (step-08)
  komut bazında tanımlanır.
* İyi, çünkü basit alan güncellemesi gerektiğinde `PATCH` yine eklenebilir; iki yaklaşım birbirini dışlamaz.
* Kötü, çünkü "saf" REST'ten (her şey kaynak + standart metot) uzaklaşır; `POST` idempotent değildir. Tekrar gönderimlere
  karşı korunma (idempotency key) ödeme adımında (step-05) ele alınacak.

### `offset` / `page` sayfalama

* İyi, çünkü her araç ve kütüphane destekler (Spring Data `Pageable`); sayfa numarası ve toplam sayı verir.
* Kötü, çünkü derin sayfalarda veritabanı atlanan satırları da okur; sayfalar arasında kayıt eklenince satırlar kayar.

### Cursor (keyset) sayfalama

* İyi, çünkü derinlikten bağımsız sabit maliyetlidir ve kayma yapmaz.
* Kötü, çünkü sayfa numarası ve geriye atlama yoktur; sıralama alanı benzersiz ve indeksli olmalıdır.

### Domain nesnesini doğrudan döndürmek

* İyi, çünkü daha az kod yazılır.
* Kötü, çünkü domain'e eklenen her alan API sözleşmesini değiştirir; domain Jackson anotasyonlarına bağımlı hale gelir (ADR-0010 ihlali).

### Ayrı DTO'lar

* İyi, çünkü API sözleşmesi ve domain bağımsız evrilir; dönüşüm (`EventResponse.from`) tek yerdedir.
* Kötü, çünkü her uç nokta için birkaç küçük record yazılır. Java record'ları bu maliyeti çok düşürür.

## Ek Bilgiler

* Spring 7'nin `version` özniteliği aralık da kabul eder: `version = "1.2+"` 1.2 ve sonraki tüm sürümleri eşler.
  Sürüm ayrıştırıcı varsayılan olarak semantik sürümdür (`SemanticApiVersionParser`); `"1"`, `"1.0"` olarak ele alınır.
* Error Prone'un `-Werror` ile çalışan `[auxiliaryclass]` uyarısı, bir dosyada birden fazla üst düzey sınıfa izin vermez.
  Bu yüzden her DTO kendi dosyasındadır.
* NullAway, Spring'in `@Nullable` işaretli dönüşlerini (ör. `RestTestClient`'ın `getResponseBody()`) testlerde de denetler;
  `assertThat(body).isNotNull()` sonrası değer güvenli kabul edilir (ADR-0009).
* İlgili kararlar: [ADR-0006](0006-test-stratejisi.md) (test stratejisi),
  [ADR-0009](0009-derleme-zamani-hata-analizi-error-prone-ve-nullaway.md) (NullAway),
  [ADR-0010](0010-hexagonal-paket-yapisi-ve-archunit.md) (hexagonal paketler).
* Kaynaklar:
  * [Spring Framework Reference: API Versioning](https://docs.spring.io/spring-framework/reference/web/webmvc-versioning.html)
  * [Spring Framework Reference: MVC Config, API Version](https://docs.spring.io/spring-framework/reference/web/webmvc/mvc-config/api-version.html)
  * [Spring Blog: API Versioning in Spring (2025-09-16)](https://spring.io/blog/2025/09/16/api-versioning-in-spring/)
  * [RFC 9562: Universally Unique IDentifiers (UUIDs)](https://www.rfc-editor.org/rfc/rfc9562.html)
  * [RFC 9110: HTTP Semantics, 201 Created](https://www.rfc-editor.org/rfc/rfc9110#section-15.3.2)
  * [RFC 7396: JSON Merge Patch](https://www.rfc-editor.org/rfc/rfc7396)
  * [Markus Winand: No Offset](https://use-the-index-luke.com/no-offset)
  * [GitLab: Pagination guidelines](https://docs.gitlab.com/development/database/pagination_guidelines/)
  * [Google AIP-158: Pagination](https://google.aip.dev/158)
  * [Zalando RESTful API Guidelines](https://opensource.zalando.com/restful-api-guidelines/)
  * [Jimmy Bogard: CQRS and REST, the perfect match](https://lostechies.com/jimmybogard/2016/06/01/cqrs-and-rest-the-perfect-match)
  * [CodeOpinion: Is a REST API with CQRS possible?](https://codeopinion.com/is-a-rest-api-with-cqrs-possible/)
  * [JDK-8334015: Add Support for UUID Version 7](https://bugs.openjdk.org/browse/JDK-8334015)
