# step-05.3: Uygulama olayları

Karar: [ADR-0043](../adr/0043-uygulama-olaylari.md) · İşlem sınırı: [ADR-0024](../adr/0024-kalicilik-jpa-hibernate.md) ·
Redis beklenirken bağlantı tutulmaz: [ADR-0033](../adr/0033-yuk-testi-gatling.md)

## Bu adımda ne yaptık?

Bir use case kendi kuralını uygular; kuralın parçası olmayan yan etkiler artık bir **uygulama olayının**
dinleyicisine ayrılır. Önce kodda olaya uygun yerler tek tek arandı (ADR-0043, "Nerede" tablosu); iki yerde
kullanıldı, dört yerde bilerek kullanılmadı.

```text
infra/architecture-rules/.../ReservationArchitectureRules.java      EVENT_LISTENERS_ARE_INBOUND_ADAPTERS
platform-starter/.../security/SecurityEventLogger.java              reddedilen istekler, her serviste aynı satır
platform-starter/.../security/ReservationSecurityAutoConfiguration  AuthorizationEventPublisher (method security)
inventory-service/.../domain/EventCancelled.java                    olay: etkinlik iptal edildi
inventory-service/.../application/service/EventService.java         cancel olayı yayınlar
inventory-service/.../adapter/in/event/EventCancelledListener.java  AFTER_COMMIT → CancelledEventHolds
inventory-service/.../application/service/CancelledEventHoldService iptal edildiyse iki depodan siler
inventory-service/.../adapter/out/redis/RedisKeyScan.java           SCAN + UNLINK
```

1. **İptal → Redis temizliği.** `EventService.cancel` işlemin içinde `EventCancelled` yayınlar. Dinleyici
   `@TransactionalEventListener(phase = AFTER_COMMIT)`: iptal commit edildikten sonra, aynı thread'de, Redis'teki o
   etkinliğin slot ve adet tutmalarını siler. Önceden bu tutmalar süreleri dolana kadar (10 dakikaya kadar) listede ve
   boş yer sayısında kalıyordu.
2. **Reddedilen istekler loglanır.** Spring Security reddi bir olay olarak yayınlar; platformun dinleyicisi bütün
   servislerde aynı WARN satırını yazar (`event.action`, `url.path` ya da çağrılan metot, `user.id`).
3. **Dinleyici bir giriş adapter'ı.** `adapter.in.event` paketinde; ArchUnit kuralı başka yerdeki dinleyiciyi
   reddeder. Dinleyici bir giriş portunu çağırır (`CancelledEventHolds`); kural use case'te.
4. **Yayıncı doğrudan.** Use case `ApplicationEventPublisher`'ı alır; arayüz tek metotlu, birim testi
   `applicationEvents::add` verir. Ayrı bir port yalnızca aktarma katmanı olurdu.

| Yer | Karar |
|---|---|
| Etkinlik iptali → Redis'teki tutmalar | Olay, `AFTER_COMMIT` |
| Reddedilen istek (401, 403) | Spring Security olayı, platformda dinleyici |
| Satıştan sonra Redis'teki tutmanın bırakılması | Olay değil: use case işlem dışında, `AFTER_COMMIT` dinleyicisi çağrılmazdı |
| Yayınlamada slotlar ve havuz | Olay değil: aynı işlemde, kuralın parçası |
| Booking süre aşımının planlanması (step-05.6) | Olay değil: Quartz Spring'in işlemine katılır |
| Hata kataloğu değişikliği | Değişmez: yazma işlem dışında, duyuru zaten sonra |

## Öğrenilecekler

* **Önce "nerede kullanılmaz"ı bul.** Olay her yan etkiye uymaz. Kuralın parçası olan iş (yayınlamada slotlar) aynı
  işlemde kalmalı; olaya taşınırsa biri yazılır, öbürü yazılmaz. Kaybolması zarar veren iş (servisler arası duyuru)
  bellekteki bir olaya emanet edilmez: o step-10'un (outbox) işi.
* **`AFTER_COMMIT` dinleyicisi işlem yoksa çağrılmaz.** Satış onayı bilerek işlem dışında (ADR-0033); orada yayınlanan
  olay `@TransactionalEventListener`'a sessizce hiç ulaşmazdı. `fallbackExecution = true` bunu açar, ama o zaman
  "commit'ten sonra" garantisi de yoktur.
* **Evre testle görünür.** Testin kendi `BEFORE_COMMIT` dinleyicisi iptali commit'ten hemen önce düşürür: iptal geri
  alınır, tutmalar yerinde kalır. Aynı dinleyici `@EventListener` olsaydı Redis'teki tutmalar iptal geri alınsa da
  silinirdi (Kır ve gör).
* **Kütüphanenin olaylarını önce ölç.** Spring Security'nin hangi reddi hangi olayla yayınladığı belgeden değil
  testten okundu: token'sız istek filtre zincirinde `AuthorizationDeniedEvent` yayınlar; geçersiz token
  `AuthenticationFailureBadCredentialsEvent`; yetmeyen rol (`@PreAuthorize`) ise hiçbir şey yayınlamaz, ta ki
  platform bir `AuthorizationEventPublisher` tanımlayana kadar.
* **`@RecordApplicationEvents` yalnızca test thread'ini görür.** `RANDOM_PORT` ile istekler sunucunun thread'lerinde
  işlenir; olayları toplamak için testte bir dinleyici bean'i gerekir.
* **Redis'te toplu silme `SCAN` ile.** `KEYS` Redis'i bütün anahtarları dolaşana kadar durdurur; servisin ACL
  kullanıcısına zaten yasak (ADR-0029). Testin ilk sürümü `KEYS` kullandı ve `NOPERM` aldı.

## Kendin dene

inventory-service açıkken:

```bash
KC=http://localhost:8180/realms/reservation/protocol/openid-connect/token
token() { curl -s -d grant_type=password -d client_id=reservation-dev-cli -d username=$1 -d password=test $KC |
  jq -r .access_token; }
ORHAN=$(token orhan); AYSE=$(token ayse)

# EVENT: orhan'ın, ayakta bölümü (SAHA) olan yayınlanmış bir etkinliği
curl -s -X POST -H "Authorization: Bearer $AYSE" -H 'Content-Type: application/json' \
  http://localhost:8081/api/v1/events/$EVENT/sections/SAHA/holds -d '{"quantity":2}' | jq .id
docker compose -f infra/compose.yaml exec redis redis-cli --user admin --pass admin \
  --scan --pattern "inventory:hold:{$EVENT}:*"

curl -s -X POST -H "Authorization: Bearer $ORHAN" http://localhost:8081/api/v1/events/$EVENT/cancel | jq .status
docker compose -f infra/compose.yaml exec redis redis-cli --user admin --pass admin \
  --scan --pattern "inventory:hold:{$EVENT}:*"   # boş

# Reddedilen istek servis logunda: event.action authorization-denied
curl -s -o /dev/null -w '%{http_code}\n' -H "Authorization: Bearer $AYSE" -X POST \
  http://localhost:8081/api/v1/resources -H 'Content-Type: application/json' -d '{}'
```

## Kır ve gör

Kodu bozup testin düştüğünü gör, sonra geri al:

| Bozma | Beklenen |
|---|---|
| `EventCancelledListener`'da `@TransactionalEventListener(AFTER_COMMIT)` yerine `@EventListener` | `EventCancellationIT.aRolledBackCancellationLeavesTheHolds` düşer: dinleyici yayın anında, işlemin içinde çalışır; iptal geri alınır ama Redis'teki tutmalar silinmiştir |
| Dinleyici `application.service` altına taşındı | `ArchitectureTest` düşer: `EVENT_LISTENERS_ARE_INBOUND_ADAPTERS` (yeni pakette `package-info` olmadığı için `CODE_IS_NULL_MARKED` de) |
| `RedisSlotHoldStore.releaseAll`'dan tutmaların kalıbı (`hold:{etkinlik}:[0-9a-f]*`) çıkarıldı | `theHoldsLeaveRedisAfterTheCancellation` düşer: slot işaretleri gider, tutmanın kendisi (`hold:{etkinlik}:<tutma>`) Redis'te kalır |
| Platformdan `AuthorizationEventPublisher` bean'i kaldırıldı | `SecurityEventsIT.aMissingRoleIsDeniedByMethodSecurity` düşer: `@PreAuthorize` reddi olay yayınlamaz, log satırı çıkmaz; token'sız ve geçersiz token testleri geçmeye devam eder |

Ölçümler: [ADR-0043, Doğrulama](../adr/0043-uygulama-olaylari.md#doğrulama).
