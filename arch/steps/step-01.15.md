# step-01.15: Yetkilendirme: rol ve sahiplik

Karar: [ADR-0014](../adr/0014-yetkilendirme-rol-ve-sahiplik.md)

## Bu adımda ne yaptık?

step-01.14'te "kimsin?" sorusunu cevapladık. Bu adımda iki soru daha var: **"buraya girebilir misin?"** (rol) ve
**"bu kayıt senin mi?"** (sahiplik). Artık müşteri etkinlik oluşturamıyor ve bir organizatör başkasının etkinliğine
dokunamıyor.

1. **platform-starter, beş servise rol desteği getirdi:**

   | Parça | Görevi |
   |---|---|
   | `KeycloakRealmRoleConverter` | Token'daki `realm_access.roles` → `ROLE_CUSTOMER`, `ROLE_ORGANIZER`, `ROLE_ADMIN` |
   | `RoleHierarchy` | `ADMIN > ORGANIZER > CUSTOMER`: organizatör bilet de alabilir, yönetici her yere girer |
   | `@EnableMethodSecurity` | `@PreAuthorize("hasRole('ORGANIZER')")` her serviste çalışır |
   | `AuthenticatedUser` | Controller parametresi: `id` (token'daki `sub`), `username`, `roles`, `isAdmin()` |

2. **architecture-rules'a yeni kural: `ENDPOINTS_DECLARE_AUTHORIZATION`.** `@RestController` içindeki her uç nokta
   metodu `@PreAuthorize` taşımak zorunda. Yetkisi unutulmuş bir uç nokta, hangi serviste olursa olsun build'i kırar.
   Kural ilk çalıştığında event-service'teki 7 uç noktayı listeledi.

3. **event-service domain'i sahibini biliyor:**
   * `Event.organizerId`: etkinliği oluşturan kullanıcının `sub`'ı.
   * `Requester`: domain'in kullanıcı kavramı (kim, yönetici mi). Domain Spring Security'yi bilmez; controller
     `AuthenticatedUser`'ı `Requester`'a çevirir.
   * `Event.isManagedBy(requester)`: sahibi veya yönetici. `publish`, `reschedule`, `cancel` bunu ilk iş denetler.
   * `Event.isVisibleTo(requester)`: taslak sadece yönetenlere görünür. Liste filtresi depoda, sayfalamadan önce.

4. **Uç noktalar:**

   | Uç nokta | Rol | Sahiplik |
   |---|---|---|
   | `GET /events`, `GET /events/{id}` | `CUSTOMER` (hiyerarşiyle herkes) | Taslağı sadece sahibi ve ADMIN görür |
   | `POST /events` | `ORGANIZER` | Sahibi, oluşturan kullanıcı |
   | `POST /events/{id}/publish`, `/reschedule`, `/cancel` | `ORGANIZER` | Sadece sahibi; ADMIN muaf |
   | `GET /internal/thread-info` | `ADMIN` | — |

## Eski ve yeni

| | Eski (step-01.14) | Yeni (step-01.15) |
|---|---|---|
| Token'ı olan herkes | Her şeyi yapar | Rolüne ve sahipliğe göre |
| Etkinlik | Sahibi yok | `organizerId` = oluşturanın `sub`'ı |
| Taslak | Herkese görünür | Sadece sahibi ve ADMIN |
| Yetkisiz uç nokta | Fark edilmez | ArchUnit build'i kırar |
| Slice testi kimliği | `jwt()` | `jwt()` + `realm_access` claim'i + `ROLE_...` yetkisi |

## Öğrenilecekler

1. **Rol ile sahiplik farklı sorulardır.** `zeynep` de `orhan` da organizatördür; rol ikisini de `cancel` uç noktasına
   sokar. Hangisinin iptal edebileceğini rol değil **veri** (etkinliğin sahibi) belirler. OWASP API Security Top 10'un
   birinci maddesi (BOLA) tam olarak bu ikinci denetimin unutulmasıdır.

2. **Sahiplik neden domain'de?** Bir iş kuralıdır ("organizatör kendi etkinliğini yönetir"). Controller'da olsaydı,
   ileride aynı komutu çağıran bir Kafka tüketicisi kuralı atlardı. Domain'de olduğu için Spring'siz, milisaniyede test
   edilir (`EventTest.Ownership`).

3. **Önce sahiplik, sonra durum.** `cancel`, "zaten iptal edilmiş mi?" sorusundan önce "senin mi?" diye sorar. Ters
   sırada, sahibi olmayan biri hata mesajından etkinliğin durumunu öğrenirdi.

4. **404 mü 403 mü?** Başkasının taslağı, var olduğu bile bilinmemesi gereken bir kaynaktır: 404 (RFC 9110 bunu açıkça
   tanır). Yayınlanmış etkinlik zaten herkese görünür; ona "yok" demek yalan olur: 403. Bu yüzden servis önce
   "görebilir mi?" diye bakar (`find`), sonra domain "yönetebilir mi?" diye.

5. **Görünürlük filtresi sayfalamadan önce.** Depo 20 kayıt getirip sonra taslakları atsaydı, müşteri 20 yerine 3 kayıtlık
   sayfalar görürdü. Filtre depoda: step-02'de SQL'in `WHERE` koşulu olacak.

6. **Keycloak rolleri standart değil.** Spring varsayılan olarak yetkiyi `scope` claim'inden okur (`SCOPE_profile`).
   Keycloak rolleri `realm_access.roles`'tadır; çevirici olmadan `hasRole('ORGANIZER')` kimse için doğru olmazdı.
   Çevirici, Keycloak'ın kendi iç rollerini (`offline_access`, `default-roles-ticketing`) almaz.

7. **`jwt()` bizim çeviricimizi çalıştırmaz.** Slice testinde token'a `realm_access.roles: [ADMIN]` koymak yetmez; istek
   403 alır. Yetki `.authorities(new SimpleGrantedAuthority("ROLE_ADMIN"))` ile ayrıca verilir
   (`EventControllerWebTest.user(...)`).

8. **Kural varsa unutulmaz.** `@PreAuthorize` eksik bir metot derlenir ve çalışır, ama `ArchitectureTest` kırılır.
   Herkese açık olması gereken bir uç nokta bile niyetini yazar: `@PreAuthorize("isAuthenticated()")`. Kural sınıf
   düzeyindeki anotasyonu kabul etmez: sonradan eklenen metot, sınıfın kuralını sessizce devralmasın.

9. **Üç ret, üç biçim.** Rol 403'ü gövdesizdir (`WWW-Authenticate: Bearer error="insufficient_scope"`), sahiplik 403'ü
   ProblemDetail, taslak 404'ü boş. step-01.17 hepsini tek biçime getirecek; bu dağınıklık o adımın gerekçesidir.

10. **Sabit saat ve UUID v7.** Bir test, `Clock.fixed` altında üretilen kimliklerin sırasına güvendiği için kırıldı: aynı
    milisaniyedeki UUID v7 kimliklerinin sırası rastgele bitlere bağlıdır. Test sıra yerine küme karşılaştırıyor.

## Kendin dene

Keycloak, event-service ve gateway ayakta olsun (step-01.14'teki gibi). PowerShell 7:

```powershell
function Get-Token($u) {
  (Invoke-RestMethod -Method Post -Uri http://localhost:8180/realms/ticketing/protocol/openid-connect/token `
    -Body @{ grant_type = 'password'; client_id = 'ticketing-dev-cli'; username = $u; password = 'test' }).access_token
}
function Send-Api($method, $path, $user, $body) {
  $p = @{ Method = $method; Uri = "http://localhost:8080/api/v1/events$path"; SkipHttpErrorCheck = $true
          Headers = @{ Authorization = "Bearer $(Get-Token $user)" } }
  if ($body) { $p.ContentType = 'application/json'; $p.Body = $body }
  $r = Invoke-WebRequest @p
  "$method $path $user -> $($r.StatusCode)"
  $r
}
$json = '{"name":"Konser","venue":"Ankara Arena","startsAt":"2027-03-01T19:00:00Z","capacity":500}'

$id = ((Send-Api Post '' orhan $json)[1].Content | ConvertFrom-Json).id
Send-Api Get "/$id" zeynep $null | Select-Object -First 1
Send-Api Post "/$id/publish" orhan $null | Select-Object -First 1
Send-Api Post "/$id/cancel" zeynep $null | Select-Object -First 1
Send-Api Post "/$id/cancel" ada $null | Select-Object -First 1
```

Beklenen:

```
Get /<id> zeynep -> 404
Post /<id>/publish orhan -> 200
Post /<id>/cancel zeynep -> 403
Post /<id>/cancel ada -> 200
```

## Alıştırmalar

1. **Rol yetmiyor.** `ayse` ile etkinlik oluşturmayı deneyin. `WWW-Authenticate` başlığında ne yazıyor? Gövde neden boş?
2. **Sahibi kim?** `orhan`'ın oluşturduğu etkinliğin `organizerId` değerini, orhan'ın token'ındaki `sub` ile
   karşılaştırın (token'ı step-01.13'teki gibi çözün). Neden kullanıcı adı değil de `sub` saklanıyor?
3. **Görünmeyen taslak.** `zeynep` orhan'ın taslağını `GET` ile istesin, sonra `publish` etmeyi denesin. İkisi de 404:
   neden `publish` 403 değil? Bu sıra `EventService.update` metodunda nasıl sağlanıyor?
4. **İki farklı 403.** Etkinlik yayınlandıktan sonra `zeynep` ve `ayse` ayrı ayrı `cancel` denesin. İkisi de 403, ama
   biri gövdesiz (rol), biri ProblemDetail (sahiplik). Hangisi nerede reddediliyor (filtre, `@PreAuthorize`, domain)?
   `curl -i` ile başlıkları karşılaştırın.
5. **Yönetici.** `ada` orhan'ın etkinliğini iptal edebiliyor. Hangi iki ayrı mekanizma buna izin veriyor?
   (İpucu: biri `RoleHierarchy`, diğeri `Requester.admin`.)
6. **Liste.** `orhan` iki taslak oluştursun, birini yayınlasın; `zeynep` de bir taslak oluştursun. `GET /events`
   listesini `ayse`, `zeynep` ve `orhan` ile alın. Kim neyi görüyor?
7. **ArchUnit.** `EventController.list` metodundan `@PreAuthorize`'ı silin ve
   `./gradlew -p event-service test --tests '*ArchitectureTest'` çalıştırın. Hata mesajı neyi, hangi satırda söylüyor?
   Uygulama bu hâliyle derlenir ve çalışır mıydı?
8. **Rol değişikliği.** Yönetim konsolunda (<http://localhost:8180/admin>, `ticketing` realm'i, Users → ayse → Role
   mapping) `ayse`'ye `ORGANIZER` rolü verin. **Eski** token'la oluşturma hâlâ 403, yeni token'la 201. Neden? En geç ne
   zaman eski token geçersiz olur? Sonra rolü geri alın.
9. **Teşhis uç noktası.** `http://localhost:8081/api/v1/internal/thread-info`'yu `orhan` ve `ada` ile çağırın. Neden
   teşhis bilgisi (JVM sürümü, thread adı) sadece yöneticiye açık?
10. **Slice testinde rol.** `EventControllerWebTest.user(...)` metodundan `.authorities(...)` satırını silip testleri
    çalıştırın. Hangi testler, hangi kodla kırılıyor? Token'daki `realm_access` claim'i neden yetmiyor?

## Sonraki adım

`step-01.16`: OpenAPI / springdoc (ADR-0015). API'nin belgesi koddan üretilecek; Swagger UI'dan Keycloak ile giriş
yapılıp korumalı uç noktalar denenebilecek.
