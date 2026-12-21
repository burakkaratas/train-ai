# step-08.1: Jackson 3: JSON politikası platformda, çok biçimli gövde, eşleme kuralı

**Konu:** Beş servisin JSON ayarları tek yerde ve bilinçli; ayırma türüne göre değişen gövde sealed arayüzle; HTTP
gövdesi ile domain arasındaki eşleme elle ve mimari kuralla korunur. **ADR:**
[ADR-0071](../adr/0071-jackson-3-json-politikasi-cok-bicimli-govde.md). **Issue:** #20. **Önceki:**
[step-07.1](step-07.1.md) (Redis devre kesicisi). **Sonraki:** step-08.2 (Kafka ve notification-service).

## Bu adımda ne yaptık?

Önce tarama: hiçbir serviste Jackson ayarı yoktu (`spring.jackson.*` ya da özelleştirici); hata yanıtı, servisler arası
istemciler ve idempotency kayıtları zaten Boot'un `JsonMapper` bean'ini kullanıyordu. Çok biçim yalnızca booking'in
rezervasyon gövdesindeydi (inventory'de her türün kendi uç noktası var). Eşleme her yerde elle `from()` ile yapılıyordu;
kuralı koruyan test yoktu.

Sonra ölçüm (kind, gerçek uç noktalar): bilinmeyen alan yok sayılıyor, `"slots": 2.5` sessizce `2` oluyor, `"2"` sayıya,
`5` dizeye çevriliyor, yinelenen anahtarda son değer kazanıyor. Sondaki fazla karakter, `null` ilkel ve küçük harfli
enum zaten 400 (Jackson 3 varsayılanları). Tablo ADR-0071'de.

Kararlar (dört soru, önerilenler):

* **Tür katı, alan esnek.** Yanlış türdeki değer 400 `PLT-VAL-0002`, bilinmeyen alan yok sayılır (canary'de sürümler
  birbirini kırmaz), `null` alanlar yazılır, `BigDecimal` düz.
* **sealed arayüz + `@JsonTypeInfo`** booking'in isteği ve yanıtında; OpenAPI `oneOf` + `discriminator`.
* **Eşleme elle** (`from()`, `hold()`); MapStruct ve ModelMapper ADR'de karşılaştırıldı.
* **Domain enum'larına gövdede izin**; yeni kural domain sınıflarını ve kayıtlarını yasaklar.

Kod:

```
platform-starter/.../json/ReservationJson.java                    politika: configure(JsonMapper.Builder), Spring dışında da (Kafka, step-08.2)
platform-starter/.../json/ReservationJsonAutoConfiguration.java   JsonMapperBuilderCustomizer, Boot'un spring.jackson.*'ından sonra
booking-service/.../adapter/in/web/PlaceBookingRequest.java       sealed: PlaceSlot/Quantity/RangeBookingRequest, kind ayırıcı
booking-service/.../adapter/in/web/BookingResponse.java           sealed: Slot/Quantity/RangeBookingResponse, from() switch ile
infra/architecture-rules/.../ReservationArchitectureRules.java    WEB_MODELS_DO_NOT_CARRY_DOMAIN_TYPES
booking-service/src/main/openapi/openapi.yaml                     oneOf + discriminator (bilinçli kırıcı değişiklik)
```

Testler: `ReservationJsonTest` (15: her kural bir test; Boot bağlamında `spring.jackson.*` verilse de politika geçerli),
`ProblemDetailIT` (`"capacity": 2.5` → 400 `PLT-VAL-0002`), `BookingApiIT` (türün alanı eksik → `PLT-VAL-0001`, `kind`
yok ya da bilinmiyor → `PLT-VAL-0002`, başka türün alanı yok sayılır ve yanıtta türe ait olmayan alan yok), beş
serviste `ArchitectureTest` (yeni kural), booking `OpenApiContractIT` (belge koddan üretilir).

## Öğrenilecekler

### Jackson 3'te ne değişti, ne bizi etkiledi

Paket `tools.jackson` (anotasyonlar `com.fasterxml.jackson.annotation`'da kaldı), `JsonMapper` değişmez ve builder'la
kurulur, hatalar unchecked `JacksonException`. Varsayılanların bir kısmı değişti (göç rehberi, JSTEP-2):
`FAIL_ON_TRAILING_TOKENS` ve `FAIL_ON_NULL_FOR_PRIMITIVES` açık, `WRITE_DATES_AS_TIMESTAMPS` kapalı (artık
`DateTimeFeature`'da), `FAIL_ON_UNKNOWN_PROPERTIES` kapalı, `SORT_PROPERTIES_ALPHABETICALLY` açık. Sonuncusu record'ları
etkilemez: bileşenler kurucu sırasında kalır. Bizi etkileyen, Jackson 3'ün değiştirmedikleriydi: ondalığı tamsayıya
kesme ve skaler zorlama hâlâ açık.

### Zorlama yapılandırması (coercion config)

Jackson 2.12'den beri "hangi JSON şekli hangi Java tipine girer" tip mantığına göre ayarlanır: `withCoercionConfig(
LogicalType.Integer, rule -> rule.setCoercion(CoercionInputShape.String, CoercionAction.Fail))`. `LogicalType` hedefin
mantıksal türü (`Integer`, `Float` (BigDecimal dahil), `Textual`, `Boolean`, `Enum`), `CoercionInputShape` JSON'daki
şekil. `ACCEPT_FLOAT_AS_INT` ise kendi özelliği.

### `EXISTING_PROPERTY`: ayırıcı alan değil, metot

`@JsonTypeInfo(include = EXISTING_PROPERTY, property = "kind")`: okurken `kind` kaydı seçer ve tüketilir; yazarken
Jackson ayırıcıyı kendisi yazmaz, kaydın `kind` özelliğini bekler. Kayıtta `kind` bileşen değil, sabit döndüren
`@JsonProperty("kind")` metodu: istemci `kind` ile çelişen bir değer gönderemez, kayıt da yalnızca kendi türünün
alanlarını taşır. `@JsonPropertyOrder` yanıtın alan sırasını eskisiyle aynı tutar.

### Tanım hatası 500'dür

`@JsonTypeInfo` kaldırılınca Jackson soyut tipi kuramaz (`InvalidDefinitionException`): istemcinin değil, kodun hatası.
Platform onu 400'e değil 500'e çevirir; doğrusu bu (aşağıda "Kır ve gör").

### Java özellikleri

* sealed arayüz + record + `switch` pattern matching (JEP 409, 395, 441): yanıtın `from()`'u üç türü tek ifadede
  eşler, yeni bir tür eklenince derleme düşer.
* Tip ek açıklaması tam adla: `com.reservation.booking.domain.@Nullable HoldRef` (JSR 308); `@Nullable com.x.Y`
  derlenmez.

## Kendin dene

```bash
# 1. Politika ve kural testleri
cd platform-starter && ./gradlew test --tests '*ReservationJsonTest'
cd booking-service && ./gradlew integrationTest --tests '*BookingApiIT' architectureTest

# 2. kind'da: yanlış türler 400, bilinmeyen alan yok sayılır
TOKEN=$(curl -s -d grant_type=password -d client_id=reservation-dev-cli -d username=orhan -d password=test \
  http://localhost:8180/realms/reservation/protocol/openid-connect/token | jq -r .access_token | tr -d '\r')
for body in '"slots":2.5' '"slots":"2"' '"slots":2,"bilinmeyen":1'; do
  curl -s -o /dev/null -w "$body %{http_code}\n" -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
    -d "{\"name\":\"Sahne\",\"sections\":[{\"code\":\"A\",\"rows\":[{\"label\":\"1\",$body}]}]}" \
    http://localhost:8080/api/v1/resources
done

# 3. Sözleşme farkı (oasdiff, CI'daki imaj)
.github/scripts/openapi-breaking.sh <eski-sürümün-kökü>
```

## Ölçüm

Tablolar [ADR-0071 Ölçüm](../adr/0071-jackson-3-json-politikasi-cok-bicimli-govde.md#ölçüm)'de. Özet:

* **kind, `POST /api/v1/resources`:** önce `2.5`, `2.0`, `"2"`, `5` ve yinelenen anahtar 201 alıyordu, `2.5` sessizce `2`
  oluyordu. Sonra dokuz yanlış gövdenin dokuzu 400 `PLT-VAL-0002`. Bilinmeyen alan iki durumda da 201.
* **kind, `POST /api/v1/bookings`:** türün alanı eksik → `PLT-VAL-0001` (alan: `section`), `kind` yok ya da bilinmiyor →
  `PLT-VAL-0002`, başka türün alanı yok sayılır → 201. Yanıtın alan sırası eskisiyle aynı, türe ait olmayan alan yok,
  tutar `250.00`.
* **oasdiff:** 40 hata, 4 uyarı; hepsi şemanın `oneOf`'a geçişinden (ortak zorunlu alanlar alt şemalara taşındı).
* **Testler:** beş servis ve platform tam koşuda yeşil; her serviste mimari test 27 (yeni kural).

CI (7df7bd4) ilk koşuda yeşil: kind işi smoke'u geçti.

## Kır ve gör

1. **Politikadan iki ayar kaldırıldı.** `disable(ACCEPT_FLOAT_AS_INT)` ve `enable(STRICT_DUPLICATE_DETECTION)` silinince
   `ReservationJsonTest`'in 15 testinden 4'ü düştü: `"slots":2.5`, `"slots":2.0`, yinelenen anahtar ve Boot bağlamındaki
   test. Ayar ile test birebir: hangi kuralın gittiği testin adından okunur.
2. **Web modeline domain tipi kondu.** booking'in `PayBookingRequest`'ine `HoldRef hold` ve `List<Booking> history`
   eklenince `WEB_MODELS_DO_NOT_CARRY_DOMAIN_TYPES` iki ihlalle düştü: `PayBookingRequest.hold carries the domain type
   ...HoldRef`, `PayBookingRequest.history carries the domain type ...Booking`. Liste içindeki tip de görülür
   (`getAllInvolvedRawTypes`).
3. **`@JsonTypeInfo` kaldırıldı.** `BookingApiIT`'in 11 testinin 11'i düştü; rezervasyon istekleri 201 ya da 400 yerine
   **500** aldı: `Cannot construct instance of PlaceBookingRequest (no Creators...): abstract types either need to be
   mapped to concrete types`. Bu `InvalidDefinitionException`: istemcinin değil kodun hatası, platform onu doğru olarak
   500'e çevirir (ADR-0053). Sealed arayüzün tür bilgisi olmadan Jackson hangi kaydı kuracağını bilemez.
4. **Tip ek açıklaması tam adla derlenmez.** Deney 2'de `@Nullable com.reservation.booking.domain.HoldRef` yazınca derleyici
   "type annotation is not expected here" dedi. JSR 308'de tip ek açıklaması basit adın önüne gelir:
   `com.reservation.booking.domain.@Nullable HoldRef`.
5. **Zamanlamaya duyarlı test.** Beş servisin tüm testleri aynı makinede arka arkaya koşarken inventory'nin
   `QuantityHoldFallbackIT.noDatabaseConnectionIsHeldWhileTheStoreIsCalled` testi bir kez düştü (beklenen 0 bağlantı, 1),
   tek başına koşunca geçti. Bu adımın değişikliğiyle ilgisi yok; yük altında havuz ölçümü kayabiliyor.
