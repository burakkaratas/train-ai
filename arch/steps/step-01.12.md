# step-01.12: REST API kuralları

Karar: [ADR-0011](../adr/0011-rest-api-kurallari.md)

## Bu adımda ne yaptık?

event-service ilk iş API'sini açtı. Hexagonal yapının (step-01.11) bütün katmanları ilk kez gerçek kodla doldu:

```
com.ticketing.event
├── domain/
│   ├── Event                  aggregate (immutable record): draft, publish, reschedule, cancel
│   ├── EventId, UuidV7        UUID v7 kimlik
│   └── EventStatus            DRAFT, PUBLISHED, CANCELLED
├── application/
│   ├── port/in/EventCommands  durumu değiştirenler (create, publish, reschedule, cancel)
│   ├── port/in/EventQueries   sadece okuyanlar (find, list)
│   ├── port/out/EventRepository
│   └── service/EventService   iki port'u da gerçekleştirir (package-private)
├── adapter/
│   ├── in/web/                EventController ve DTO'lar (her biri ayrı dosyada)
│   └── out/memory/            InMemoryEventRepository (step-02'de JPA gelecek)
└── config/ClockConfiguration  Clock.systemUTC()
```

Uç noktalar:

```
POST /api/v1/events                     201 Created + Location
GET  /api/v1/events/{id}                200 | 404
GET  /api/v1/events?limit=20&after={id} 200 { items, next }
POST /api/v1/events/{id}/publish        200 | 404 | 409
POST /api/v1/events/{id}/reschedule     200 | 400 | 404 | 409
POST /api/v1/events/{id}/cancel         200 | 404 | 409
```

Sürüm, Spring Framework 7'nin yerleşik API versiyonlamasıyla yoldan okunur:

```yaml
spring:
  mvc:
    apiversion:
      use:
        path-segment: 1     # /api/{version}/events → 0: "api", 1: "{version}"
      supported: 1
```

```java
@RequestMapping("/api/{version}/events")
class EventController {
    @PostMapping(version = "1")
    ResponseEntity<EventResponse> create(@Valid @RequestBody CreateEventRequest request) { ... }
}
```

Yeni bağımlılık: `spring-boot-starter-validation` (Bean Validation, `@NotBlank`, `@Positive`, `@Max`).

> **Uyarı:** API şimdilik **korumasız**: herkes etkinlik oluşturabilir ve iptal edebilir. Kimlik doğrulama ve yetki
> step-01.13 ile step-01.15 arasında gelir. Hata yanıtları da geçicidir (`TemporaryErrorMapping`); kalıcı hata modeli step-01.17'de.

## Eski ve yeni

| | Eski (step-01.11) | Yeni (step-01.12) |
|---|---|---|
| İş API'si | Yok (sadece `/internal/thread-info`) | `/api/v1/events`: oluştur, oku, listele, 3 komut |
| Sürüm | — | Yolda, Spring 7 `version` özniteliği; `/api/v9` → 400 |
| Kimlik | — | UUID v7 (`EventId`), servis içinde üretilir |
| Durum değişikliği | — | Komut uç noktaları (`/publish`, `/reschedule`, `/cancel`), `PUT`/`PATCH` yok |
| Sayfalama | — | Cursor: `?limit=&after=`, yanıtta `next` |
| `thread-info` yolu | `/internal/thread-info` | `/api/v1/internal/thread-info` (aşağıda neden) |
| Test | `@WebMvcTest` + context | + domain testleri (Spring yok), servis testi (fake repo, Mockito yok), `@MockitoBean`'li web testi, yaşam döngüsü IT |
| Zaman | `Instant.now()` | `Clock` bean'i; testlerde `Clock.fixed` |

## Öğrenilecekler

1. **Spring Framework 7 API versiyonlaması:** Sürüm artık elle yazılan bir `/v1` öneki değil, çerçevenin bildiği bir kavram.
   `supported` listesinde olmayan bir sürüm kendiliğinden 400 döner. Yeni sürüm aynı controller'da yeni bir metottur:
   `version = "2"`. Değişmeyen uç noktalar `version = "1+"` (1 ve sonrası) ile tek metotta kalır.

2. **Yol versiyonlamasının tuzağı:** `path-segment: 1` **bütün** controller yollarına uygulanır. İlk denemede
   `/internal/thread-info` testi 409 döndü: Spring `thread-info` segmentini sürüm diye ayrıştırmaya çalıştı ve
   `IllegalStateException: Invalid API version format` fırlattı. Bu exception da geçici hata eşlemesine takılıp 409'a
   dönüştü. Uç nokta `/api/v1/internal/thread-info` yoluna taşındı. Actuator etkilenmez; kendi handler mapping'i vardır.

3. **Genel exception yakalamak sorunları gizler:** Yukarıdaki 409, Spring'in kendi hatasıydı ama bizim iş kuralı
   hatamız gibi görünüyordu. `TemporaryErrorMapping` her `IllegalStateException`'ı 409, her `IllegalArgumentException`'ı
   400 yapıyor. step-01.17'deki kalıcı hata modelinde yalnızca kendi exception tiplerimizi yakalamamızın sebebi bu
   (bkz. Alıştırma 4).

4. **İki tür doğrulama:** Biçim kuralları DTO'da, Bean Validation ile (`@NotBlank`, `@Size(max = 200)`, `@Positive`).
   İş kuralları domain'de, düz Java ile ("başlangıç gelecekte olmalı", "sadece taslak yayınlanır"). Domain HTTP'yi
   bilmez ve kendi değişmezlerini kendisi korur; DTO doğrulaması atlansa bile geçersiz bir `Event` oluşamaz.

5. **Değişmez (immutable) aggregate:** `Event` bir record'dur; `publish()` mevcut nesneyi değiştirmez, yeni bir `Event`
   döner. Servis yeni nesneyi kaydeder. Paylaşılan değişken durum yoktur; eşzamanlılık sorunları (step-03) depoda,
   tek yerde çözülür.

6. **Saat bir bağımlılıktır:** `Instant.now()` yerine `Clock` bean'i. Servis `clock.instant()` ile `now` değerini alıp
   domain'e parametre olarak verir. `EventServiceTest`, `Clock.fixed(...)` ile "geçmiş tarih" kuralını kesin olarak test eder.

7. **Mockito'suz servis testi:** `EventServiceTest` gerçek `InMemoryEventRepository`'yi sahte (fake) depo olarak kullanır.
   Mock'lar "hangi metot çağrıldı?" sorusunu, fake'ler "sonuç doğru mu?" sorusunu test eder. Web testinde ise port'lar
   `@MockitoBean` ile değiştirilir (Spring Boot 4'te `@MockBean` kaldırıldı).

8. **Derleyici kuralları yeni kodda da çalıştı:**
   * Error Prone `[auxiliaryclass]` (`-Werror` ile): DTO'ları tek dosyada yazınca build kırıldı; her record kendi dosyasına taşındı.
   * NullAway, `RestTestClient`'ın `getResponseBody()` dönüşünün `@Nullable` olduğunu test kodunda yakaladı.
     `assertThat(body).isNotNull()` sonrası değer güvenli kabul edildi.
   * `returnResult(Map.class)` ham tip uyarısı (`[unchecked]`) verdi; yerine küçük bir `record CreatedEvent(String id)` kullanıldı.

9. **UUID'lerin sıralanması:** `UUID.compareTo` işaretli (signed) karşılaştırır, PostgreSQL işaretsiz. Bugünkü tarihlerde
   UUID v7'nin zaman kısmı işaret bitine ulaşmadığı için sonuç aynıdır; step-02'de veritabanı sırasıyla yeniden doğrulanacak.

## Kendin dene

```powershell
cd event-service
.\gradlew.bat bootRun
```

Başka bir terminalde (PowerShell 7.3 ve sonrası; `curl` yerine `curl.exe` yazın, çünkü eski PowerShell'de `curl`
`Invoke-WebRequest`'in takma adıdır):

```powershell
curl.exe -i -X POST localhost:8081/api/v1/events -H "Content-Type: application/json" `
  -d '{"name":"Konser","venue":"Harbiye","startsAt":"2027-06-01T19:00:00Z","capacity":500}'
```

Beklenen:

```
HTTP/1.1 201
Location: http://localhost:8081/api/v1/events/01a2743e-d586-7ac9-87be-5c2b202b7611
{"id":"01a2743e-d586-7ac9-87be-5c2b202b7611","name":"Konser","venue":"Harbiye",
 "startsAt":"2027-06-01T19:00:00Z","capacity":500,"status":"DRAFT"}
```

Kimliğin başı (`01a2743e-d5..`) zaman damgasıdır; arka arkaya oluşturduğunuz etkinliklerin kimlikleri aynı önekle başlar.

## Alıştırmalar

Kod değiştiren alıştırmalardan sonra değişikliği geri alın (`git checkout -- .`).

1. **Yaşam döngüsü.** Bir etkinlik oluşturun, `Location`'daki kimlikle sırayla `publish`, `reschedule` (gövde:
   `{"startsAt":"2027-09-01T19:00:00Z"}`) ve `cancel` çağırın. Sonra `publish`'i tekrar çağırın: neden 409, neden 400 değil?
   Aynı etkinliği iki kez yayınlamayı da deneyin.
2. **Kurallar nerede?** Ertelemeyi geçmişe yapın (`"2020-01-01T00:00:00Z"`): 400. Bu kuralı hangi sınıf denetliyor?
   Şimdi `name` boş ve `capacity` 0 olan bir oluşturma isteği gönderin: yine 400. Bu kuralı kim denetliyor?
   İkisinin yanıt gövdesini karşılaştırın.
3. **Cursor sayfalama.** İki etkinlik oluşturun. `?limit=1` ile ilk sayfayı alın, yanıttaki `next` değerini
   `?limit=1&after=<next>` olarak gönderin. Son sayfada `next` ne oluyor? `limit=0` ve `limit=1000` deneyin.
4. **Sızan hata mesajı.** `GET /api/v1/events/abc` çağırın. Yanıtta `"detail":"Invalid UUID string: abc"` görürsünüz.
   Bu mesaj nereden geliyor ve neden `TemporaryErrorMapping` onu istemciye taşıyor? (İpucu: `UUID.fromString` hangi
   exception'ı fırlatır?) Kullanıcıya iç ayrıntı göstermek neden sorun?
5. **İki farklı hata biçimi.** `/api/v9/events` ve `?limit=0` yanıtlarında `timestamp`, `error`, `path` alanları var;
   alıştırma 2'deki domain hatasında ise `title`, `detail` (RFC 9457 ProblemDetail). Aynı API iki farklı hata biçimi dönüyor.
   Uygulamayı şöyle başlatın ve tekrar deneyin:

   ```powershell
   .\gradlew.bat bootRun --args="--spring.mvc.problemdetails.enabled=true"
   ```

   Şimdi `/api/v9` yanıtı `Content-Type: application/problem+json` ve `"detail":"Invalid API version: '9.0.0'."` döner.
   Doğrulama hatasında hangi alanın hatalı olduğu yazıyor mu? (Bu eksiği step-01.17 ve step-01.18 kapatacak.)
6. **Sürüm 2.** `EventController`'a şu metodu ekleyin ve uygulamayı `--args="--spring.mvc.apiversion.supported=1,2"` ile başlatın:

   ```java
   @GetMapping(path = "/{id}", version = "2")
   String getV2(@PathVariable UUID id) {
       return "v2: " + id;
   }
   ```

   `GET /api/v2/events/<id>` çalışır. Peki `GET /api/v2/events` (liste)? 400 `Invalid API version: '2.0.0'` döner, çünkü
   listenin sadece 1. sürümü var. Liste metodunda `version = "1"` yerine `version = "1+"` yazın ve tekrar deneyin.
7. **Sürümsüz yol tuzağı.** `ThreadInfoController`'a `@GetMapping("/internal/ping")` ile bir metot ekleyip
   `.\gradlew.bat test` çalıştırın (veya `bootRun` ile çağırın). Ne oluyor ve neden 409? (Öğrenilecekler 2 ve 3.)
8. **Zamanı sabitlemek.** `EventServiceTest`'te `Clock.fixed` kullanılan yeri bulun. `Clock` yerine `Instant.now()`
   kullansaydık "tam şu an başlayan etkinlik" kuralını nasıl test ederdiniz?

## Sonraki adım

[`step-01.13`](step-01.13.md): Kimlik sağlayıcı: Keycloak ([ADR-0012](../adr/0012-kimlik-saglayici-keycloak-oidc.md)). Docker Compose ile Keycloak, realm, roller ve test kullanıcıları.
