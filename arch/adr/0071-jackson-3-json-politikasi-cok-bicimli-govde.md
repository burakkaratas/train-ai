---
status: "accepted"
date: 2026-12-21
decision-makers: [proje ekibi]
---

# Jackson 3 JSON politikası platformda: tür katı, alan esnek; ayırma türüne göre çok biçimli gövde sealed arayüz ve `@JsonTypeInfo` ile; HTTP gövdesi ile domain arasında eşleme elle, domain tipi gövdeye sızmaz

## Bağlam ve Problem

Spring Boot 4 Jackson 3 ile gelir (`tools.jackson`; anotasyonlar `com.fasterxml.jackson.annotation`'da kalır;
`JsonMapper` değişmez, builder'la kurulur; hatalar unchecked `JacksonException`, ADR-0053 buna dayanır). Beş servis
bugüne kadar Boot'un varsayılan `JsonMapper`'ını kullandı; hiçbir ayar bilinçli seçilmedi, hiçbiri test edilmedi.
Issue #20 üç şey istiyor: ayarlar platformda tek yerde, çok biçimli gövde için bir karar, HTTP gövdesi ile domain
arasındaki eşleme için tek kural. step-08.2'nin Kafka olayları aynı ayarlarla serileşecek.

Önce ölçüm: kind'da (step-07.1 imajları) beş servisin gerçek uç noktalarına sondalar gönderildi.

| Gövde | Bugün | Kaynak |
|---|---|---|
| Bilinmeyen alan (`"bilinmeyen":1`) | yok sayılır, 201 | Jackson 3 varsayılanı (`FAIL_ON_UNKNOWN_PROPERTIES` kapalı) |
| `"slots": 2.5` (tamsayı alan) | **sessizce 2**, 201 | `ACCEPT_FLOAT_AS_INT` açık |
| `"slots": "2"`, `"name": 5` | **çevrilir**, 201 | skaler zorlama açık |
| `{"name":"A","name":"B"}` | **son değer kazanır**, 201 | yinelenen anahtar denetimi kapalı |
| Sonda fazladan karakter, `null` ilkel | 400 `PLT-VAL-0002` | Jackson 3 varsayılanı (`FAIL_ON_TRAILING_TOKENS`, `FAIL_ON_NULL_FOR_PRIMITIVES`) |
| Küçük harfli enum (`"slot"`) | 400 `PLT-VAL-0002` | enum adı birebir |
| `"amount": 250.00` / `1e2` | `250.00` / `100.00` | ölçek korunur, domain para birimine göre ölçekler |
| `"startsAt": "2027-03-01T22:00:00+03:00"` | `2027-03-01T19:00:00Z` | `Instant` UTC, ISO-8601 (`WRITE_DATES_AS_TIMESTAMPS` Jackson 3'te kapalı) |
| Yanıtta boş alan | `"rental": null` yazılır | varsayılan dahil etme `ALWAYS` |

Üç satır sorun: `2.5` adet `2` olarak satılabilir, `"2"` ve `5` istemcinin hatasını gizler, yinelenen anahtarda hangi
değerin geçerli olduğu istemciden istemciye değişir (bir proxy ilkini, Jackson sonuncuyu okur). step-05.8'de görülen
`250.00` → `250.0` ise Jackson'ın değil, sözleşme stub'ının (YAML) kaybıydı (ADR-0048); Jackson ölçeği korur.

Çok biçimli gövde: booking'in rezervasyon isteği ve yanıtı tek düz kayıttı; `kind`'e göre `eventId`/`section`/
`resourceId` nullable, ayrım elle (`HoldRef.of`, `BKG-VAL-0001`). OpenAPI hangi türün hangi alanı istediğini
söylemiyordu, yalnızca açıklama metni söylüyordu. inventory'de çok biçim yok: her türün kendi uç noktası var.

Eşleme: her web modeli `from(domain)` ile, istekler `toDomain()`/`hold()` ile elle eşleniyordu; kuralı koruyan bir test
yoktu. `HEXAGONAL_LAYERS` domain'in web'i tanımasını yasaklıyordu, öbür yönü (web modelinin domain tipini taşıması)
değil. booking'in yanıtı domain enum'larını (`HoldKind`, `BookingStatus`) doğrudan taşıyordu.

## Karar Etkenleri

* Para ve adet: sessiz kesme ya da tür çevirisi yanlış satış demek; hatalı gövde 400 almalı.
* Sürüm geçişi: canary'de (ADR-0068) iki sürüm aynı anda çalışır; yeni istemcinin yeni alanı eski sunucuyu kırmamalı.
* Tek yer: beş servis, servisler arası istemciler, hata yanıtı, idempotency kayıtları ve gelecekteki Kafka olayları aynı
  ayarla.
* Sözleşme: OpenAPI her türün zorunlu alanını söylemeli; değişiklik bilinçli ve oasdiff'te görünür olmalı.
* Eğitim: her ayar bir testle sınanmalı, ayar kaldırılınca test düşmeli.

## Değerlendirilen Seçenekler

Katılık:

* **Tür katı, alan esnek** (seçilen)
* Tam katı (bilinmeyen alan da 400)
* Bugünkü varsayılanlar kalır, yalnızca testle sabitlenir

Çok biçimli gövde:

* **sealed arayüz + `@JsonTypeInfo`** (seçilen)
* Bugünkü düz kayıt ve elle ayrım

Eşleme:

* **Elle `from()`/`hold()`** (seçilen)
* MapStruct (derleme zamanı kod üretimi)
* ModelMapper (çalışma zamanında yansıma)

Domain enum'ları gövdede:

* **Enum'lara izin** (seçilen)
* Web katmanında ayna enum

## Karar

**Platformun JSON politikası `ReservationJson`'da, `ReservationJsonAutoConfiguration` onu Boot'un `JsonMapper`'ına
uygular.** `JsonMapperBuilderCustomizer`, Boot'un kendi özelleştiricisinden (`spring.jackson.*`, sıra 0) sonra çalışır:
politika servisin ayarından üstündür (test: `spring.jackson.deserialization.accept-float-as-int=true` verilse de `2.5`
düşer). Bilerek ayrılmak isteyen servis daha geç sıralı kendi özelleştiricisini verir. Spring dışındaki bir yer (Kafka,
step-08.2) `ReservationJson.configure(JsonMapper.builder())` ile aynı mapper'ı kurar. HTTP gövdesi, servisler arası
istemciler (RestClient, ADR-0047), hata yanıtı (`ProblemResponseWriter`), uzaktaki hatanın okunması
(`RemoteProblemHandler`) ve idempotency kayıtları zaten Boot'un `JsonMapper` bean'ini kullanıyordu; hepsi politikayı
kendiliğinden alır.

| Kural | Ayar | Sonuç |
|---|---|---|
| Ondalık tamsayıya girmez | `ACCEPT_FLOAT_AS_INT` kapalı | `2.5` ve `2.0` → 400 `PLT-VAL-0002` |
| Dize sayıya girmez | `Integer`, `Float` için `String` → `Fail` | `"2"`, `"250.00"` → 400 |
| Sayı ve mantıksal değer dizeye girmez | `Textual` için `Integer`, `Float`, `Boolean` → `Fail` | `5`, `true` → 400 |
| Mantıksal değer yalnızca `true`/`false` | `Boolean` için `Integer`, `String` → `Fail` | `1`, `"true"` → 400 |
| Enum sıra numarasıyla okunmaz | `Enum` için `Integer` → `Fail` | `0` → 400 (yoksa ilk sabit) |
| Yinelenen anahtar yok | `STRICT_DUPLICATE_DETECTION` | `{"name":"A","name":"B"}` → 400 |
| Belge tek değer | `FAIL_ON_TRAILING_TOKENS` (Jackson 3 varsayılanı, açıkça) | 400 |
| `null` ilkel yok | `FAIL_ON_NULL_FOR_PRIMITIVES` (Jackson 3 varsayılanı, açıkça) | 400 |
| Bilinmeyen alan yok sayılır | `FAIL_ON_UNKNOWN_PROPERTIES` kapalı (açıkça) | canary'de sürümler birbirini kırmaz |
| `null` alanlar yazılır | dahil etme `ALWAYS` | `"next": null` anlam taşır (ADR-0011) |
| Zaman ISO-8601 | `WRITE_DATES_AS_TIMESTAMPS` kapalı (Jackson 3 varsayılanı, açıkça) | `2027-03-01T19:00:00Z` |
| `BigDecimal` düz | `WRITE_BIGDECIMAL_AS_PLAIN` | `100`, asla `1E+2` |

Jackson 3'ün varsayılanı olanlar da açıkça yazılır: politika tek yerde okunsun, bir sürüm yükseltmesi sessizce
değiştirmesin. Göç rehberinin öbür değişiklikleri bizi etkilemiyor: `SORT_PROPERTIES_ALPHABETICALLY` açık ama record
bileşenleri kurucu sırasında kalır (`SORT_CREATOR_PROPERTIES_FIRST`); `READ_ENUMS_USING_TO_STRING` açık ama enum'larımız
`toString`'i ezmiyor. Hata yanıtı değişmedi: Jackson'ın okuma hatası zaten `HttpMessageNotReadableException` →
`PLT-VAL-0002` (ADR-0053), istemciye Jackson'ın mesajı gösterilmez.

**booking'in rezervasyon isteği ve yanıtı sealed arayüz.** `PlaceBookingRequest` üç kayıttan biri
(`PlaceSlotBookingRequest`, `PlaceQuantityBookingRequest`, `PlaceRangeBookingRequest`), `BookingResponse` de
(`SlotBookingResponse`, `QuantityBookingResponse`, `RangeBookingResponse`). `@JsonTypeInfo(use = NAME, include =
EXISTING_PROPERTY, property = "kind")` ve `@JsonSubTypes` `kind`'e göre kaydı seçer; `kind` kayıtta alan değil,
kaydın sabit döndüren metodu (`@JsonProperty("kind")`). OpenAPI'de `@Schema(oneOf, discriminatorProperty,
discriminatorMapping)`: şema `oneOf` + `discriminator` olur, her türün zorunlu alanı kendi şemasında. Şema adları
benzersiz (ADR-0037 `WEB_MODELS_HAVE_UNIQUE_NAMES`): iki ayrı `Slot` kaydı aynı şemaya düşerdi. Yanıtın alan sırası
`@JsonPropertyOrder` ile eskisiyle aynı.

Geçerli JSON aynı kalır; değişenler:

| Durum | Önce | Sonra |
|---|---|---|
| Türün alanı eksik (`QUANTITY`, `section` yok) | 400 `BKG-VAL-0001` | 400 `PLT-VAL-0001` (doğrulama, alan adıyla) |
| `kind` yok | 400 `PLT-VAL-0001` | 400 `PLT-VAL-0002` (hangi kaydın okunacağı bilinmiyor) |
| Başka türün alanı (`SLOT` + `resourceId`) | 400 `BKG-VAL-0001` | yok sayılır (alan esnek) |
| Yanıtta türe ait olmayan alan | `"resourceId": null` | alan yok |

`BKG-VAL-0001` API'den artık dönmez; `HoldRef.of` veritabanı satırını okurken bozuk satıra karşı kalır, kod da
katalogda. oasdiff bunu kırıcı sayar (aşağıda Ölçüm): şemanın `oneOf`'a geçmesi bilinçli bir sözleşme değişikliği.

**Eşleme elle.** Web modeli domain'den `from()` ile, istek domain'e `hold()`/`toDomain()` ile; sealed türlerde
`switch` pattern matching (derleyici eksik türü yakalar). MapStruct ve ModelMapper seçilmedi (aşağıda). Kuralı yeni
ArchUnit kuralı korur: **`WEB_MODELS_DO_NOT_CARRY_DOMAIN_TYPES`** — `..adapter.in.web..` içindeki record'ların
alanları (liste ya da harita içinde de, `getAllInvolvedRawTypes`) domain'in sınıflarını ve kayıtlarını taşımaz. Öbür yön
(domain web'i tanımaz) `HEXAGONAL_LAYERS`'ta.

**Domain enum'larına gövdede izin.** Kural enum'ları dışarıda bırakır: `HoldKind`, `BookingStatus`, `EventStatus` adları
sözleşmenin parçası. Bir sabitin adı değişirse `OpenApiContractIT` (belge koddan üretilir) ve oasdiff yakalar.

### Ölçüm

kind'da (step-07.1 düzeni, inventory ve booking yeni imajla), `probe-081.sh`, gateway üzerinden:

| Gövde (`POST /api/v1/resources`) | Önce | Sonra |
|---|---|---|
| Geçerli | 201 | 201 |
| Bilinmeyen alan | 201 | 201 |
| `"slots": 2.5` | 201, `slots=2` | 400 `PLT-VAL-0002` |
| `"slots": 2.0` | 201 | 400 |
| `"slots": "2"` | 201 | 400 |
| `"name": 5` | 201, `name="5"` | 400 |
| `{"name":"A","name":"B"}` | 201, `name="B"` | 400 |
| Sondaki fazla karakter, `"slots": null` | 400 | 400 |

| Gövde (`POST /api/v1/bookings`) | Önce | Sonra |
|---|---|---|
| `kind` yok | 400 `PLT-VAL-0001` | 400 `PLT-VAL-0002` |
| `QUANTITY`, `section` yok | 400 `BKG-VAL-0001` | 400 `PLT-VAL-0001` (alan: `section`) |
| `kind: "TABLE"` | 400 `PLT-VAL-0002` | 400 `PLT-VAL-0002` |
| `SLOT` + `resourceId` | 400 `BKG-VAL-0001` | 201; yanıtın alanları `id, providerId, kind, holdId, eventId, price, status, expiresAt, createdAt, paymentId` (sıra eskisiyle aynı, `section` ve `resourceId` yok) |

Yanıtta tutar `250.00`, zaman `2026-12-21T11:00:47.389Z`: ölçek ve biçim değişmedi.

oasdiff (CI'daki imaj, `breaking`), booking'in eski ve yeni belgesi: 40 hata, 4 uyarı, hepsi `oneOf`'a geçişin sonucu.

| Kural | Sayı | Neden |
|---|---|---|
| `response-required-property-removed` | 30 | ortak zorunlu alanlar taban şemadan alt şemalara taşındı (5 uç nokta × 6 alan) |
| `response-property-became-optional` | 5 | taban şemanın `kind`'i artık `required` listesinde değil (alt şemalarda zorunlu) |
| `response-body-one-of-added`, `response-property-one-of-added` | 4 + 1 | yanıta `oneOf` eklendi |
| `request-property-removed` (uyarı) | 4 | istek taban şemasının alanları alt şemalara taşındı |

Geçerli bir istemcinin gördüğü JSON değişmedi; değişen, şemanın biçimi ve türe ait olmayan `null` alanların kalkması.
Kırıcı sayılması bilinçli: PR'da `breaking-change` etiketi bunun içindir (ADR-0015).

### Sonuçlar

* Hatalı türdeki gövde (2.5 adet, dize tutar, yinelenen anahtar) 400 alır; canary'de yeni alan eski sunucuyu kırmaz.
* Beş servis, istemciler, hata yanıtı ve idempotency aynı politikayla; step-08.2 aynı mapper'ı `ReservationJson`'dan
  kurar.
* booking'in sözleşmesi her türün alanlarını söyler; istemci üreticileri (`oneOf` + `discriminator`) türlü model üretir.
* Bedeli: sözleşmede kırıcı sayılan değişiklik (oasdiff), üç yanıt kaydında ortak alanların tekrarı.
* Kötü, çünkü katı tür bazı gevşek istemcileri (sayıyı dize gönderen) kırar; bugün böyle bir istemci yok, servisler
  arası istemciler aynı politikayla yazar.

### Doğrulama

* `ReservationJsonTest` (15, platform `test`): her kural bir test (dokuz yanlış tür parametreli, yinelenen anahtar, sondaki
  karakter ve `null` ilkel, bilinmeyen alan, yazım: `null`, `Instant`, `1E+2` → `100`); Boot bağlamında
  `spring.jackson.deserialization.accept-float-as-int=true` verilse de `2.5` düşer.
* `ProblemDetailIT` (27): `"capacity": 2.5` → 400 `PLT-VAL-0002`, doğrulamaya ulaşmaz.
* booking `BookingApiIT` (12): türün alanı eksik `PLT-VAL-0001`, `kind` yok ya da bilinmiyor `PLT-VAL-0002`, başka türün
  alanı yok sayılır ve yanıtta türe ait olmayan alan yok; `OpenApiContractIT` belgeyi koddan üretir (yeni belge commit'te).
* Beş serviste `ArchitectureTest` 27 (yeni kural), platform 13.
* Tam koşu (yerel, yeni politika beş serviste):

  | Modül | test | integrationTest | contractTest | architectureTest |
  |---|---|---|---|---|
  | platform-starter | 433 | 123 | | 13 |
  | inventory-service | 230 | 273 | 16 | 27 |
  | booking-service | 81 | 173 | 13 | 27 |
  | payment-service | 53 | 156 | 7 | 27 |
  | notification-service | 11 | 133 | | 27 |
  | api-gateway | 11 | 72 | | 27 |

  inventory'nin `QuantityHoldFallbackIT.noDatabaseConnectionIsHeldWhileTheStoreIsCalled` testi, beş servisin testleri
  aynı makinede arka arkaya koşarken bir kez düştü, tek başına koşunca geçti (zamanlamaya duyarlı, bu adımla ilgisiz).
* kind ve oasdiff ölçümleri yukarıda.
* CI (7df7bd4) yeşil: build (platform, beş servis, mimari kurallar, load-tests), imajlar, config, terraform, kind
  (smoke), sonar; ilk koşuda.

## Seçeneklerin Artı ve Eksileri

### Tür katı, alan esnek (seçilen)

* İyi, çünkü sessiz veri kaybı (2.5 → 2) ve tür çevirisi biter; hata istemcinin hatasıdır, 400.
* İyi, çünkü sürüm geçişinde yeni alan eski sürümü kırmaz (Postel'in "toleranslı okuyucu"su, yalnızca alan için).
* Kötü, çünkü yazım hatalı bir alan adı (`sectoin`) sessizce yok sayılır; doğrulama (`@NotNull`) zorunlu alanlarda bunu
  yakalar, isteğe bağlı alanlarda yakalamaz.

### Tam katı

* İyi, çünkü yazım hatalı alan anında görünür.
* Kötü, çünkü canary'de yeni istemci eski sunucuya yeni alan gönderince 400 alır; sürümler sıkı bağlanır.

### Bugünkü varsayılanlar

* İyi, çünkü kod yok.
* Kötü, çünkü `2.5` adet `2` olarak satılır; davranış Jackson sürümüne bağlı ve görünmez.

### sealed arayüz + `@JsonTypeInfo` (seçilen)

* İyi, çünkü her türün zorunlu alanı şemada ve kayıtta; derleyici `switch`'te eksik türü yakalar.
* İyi, çünkü Jackson'ın çok biçim mekanizması öğretilir; Kafka olaylarında (step-08.2) aynı desen.
* Kötü, çünkü oasdiff kırıcı sayar; üç yanıt kaydı ortak alanları tekrarlar.

### Düz kayıt, elle ayrım

* İyi, çünkü sözleşme değişmez.
* Kötü, çünkü hangi alanın hangi türde zorunlu olduğu yalnızca açıklama metninde.

### Elle eşleme (seçilen)

* İyi, çünkü record ve `switch` pattern matching ile kısa, okunur, derleyici denetler; ek araç ve üretilmiş kod yok.
* İyi, çünkü value object'lerin (`HoldId.value()`) ve sealed türlerin eşlemesi açık.
* Kötü, çünkü alan sayısı büyüdükçe yazılacak satır artar.

### MapStruct

* İyi, çünkü derleme zamanında üretir, yansıma yok, eksik alanı uyarır.
* Kötü, çünkü value object ve sealed tür için yine elle `@Mapping`/yardımcı metot gerekir; build-logic'e annotation
  processor ekler (Error Prone ve NullAway ile birlikte üretilmiş kod).

### ModelMapper

* İyi, çünkü yapılandırmasız başlar.
* Kötü, çünkü çalışma zamanında yansımayla ad eşler: yanlış eşleme derlemede değil üretimde görünür; record ve
  değişmez tiplerle zayıf; AOT cache ve Leyden'le (ADR-0066) yansıma ipucu ister.

### Enum'lara izin (seçilen)

* İyi, çünkü kod tekrarı yok; adlar zaten sözleşme.
* Kötü, çünkü domain'de bir enum sabitinin adını değiştirmek sözleşmeyi değiştirir; bunu sözleşme testi ve oasdiff
  yakalar.

### Ayna enum

* İyi, çünkü domain tamamen serbest.
* Kötü, çünkü her enum iki kez yazılır ve eşlenir; bugün hiçbir enum'un web adı domain adından farklı değil.

## Ek Bilgiler

* Jackson 3 göç rehberi (değişen varsayılanlar):
  <https://github.com/FasterXML/jackson/blob/main/jackson3/MIGRATING_TO_JACKSON_3.md>; tam liste JSTEP-2:
  <https://github.com/FasterXML/jackson-future-ideas/wiki/JSTEP-2>
* Spring Boot JSON (Jackson 3, `JsonMapperBuilderCustomizer`): <https://docs.spring.io/spring-boot/reference/features/json.html>
* OpenAPI 3.1 ayırıcı (Discriminator Object): <https://spec.openapis.org/oas/v3.1.0#discriminator-object>
* oasdiff kırıcı değişiklikler: <https://github.com/oasdiff/oasdiff/blob/main/docs/BREAKING-CHANGES.md>
* MapStruct: <https://mapstruct.org/documentation/stable/reference/html/>; ModelMapper: <https://modelmapper.org/user-manual/>
* Issue #20; ilgili ADR'ler: 0010 (hexagonal, ArchUnit), 0011 (REST kuralları, `null`), 0015 (OpenAPI), 0037 (şema
  adları), 0046 (rezervasyon), 0048 (sözleşme testi), 0053 (hata modeli), 0068 (canary).
