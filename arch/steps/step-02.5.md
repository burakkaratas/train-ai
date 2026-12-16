# step-02.5: Hata kataloğu, veritabanı katmanı

Karar: [ADR-0026](../adr/0026-hata-katalogu-veritabani-katmani.md)

## Bu adımda ne yaptık?

Bir hata mesajını düzeltmek artık deploy gerektirmiyor. Yönetici mesajı API ile değiştiriyor; değişiklik servisin
`error_message` tablosuna yazılıyor ve bir sonraki hatada geçerli oluyor. Dosyalar asıl kaynak olarak kalıyor: tablo
yalnızca değişiklikleri tutuyor.

```text
platform-starter/src/main/
├── java/.../persistence/
│   ├── PlatformMigrations                       platformun migration'ları, kendi geçmişiyle
│   └── TicketingPersistenceAutoConfiguration    veritabanı olan serviste (ve @DataJpaTest'te)
├── java/.../error/catalog/
│   ├── AbstractErrorCatalog                     dil düşüşü, iki katalog için ortak
│   ├── ClasspathErrorCatalog                    dosyalar (değişmedi, yalnızca tabana taşındı)
│   ├── DatabaseErrorCatalog                     önce tablo, sonra dosya; her dil için
│   └── JdbcErrorMessageStore                    error_message tablosu, JdbcClient
├── java/.../error/admin/                        /api/v1/admin/error-messages, yalnızca ADMIN
└── resources/com/ticketing/platform/persistence/migration/V1__create_error_message.sql
platform-starter/src/testFixtures/.../AbstractErrorMessageOverrideIT   uçtan uca, dört serviste
booking/event/payment/notification-service/
├── src/integrationTest/.../ErrorMessageOverrideIT   tek satır
└── src/main/openapi/openapi.yaml                    sözleşmede yeni uç noktalar
```

1. **Tablo platformdan gelir, servisin şemasına.** platform-starter'ın kendi migration klasörü ve kendi geçmiş tablosu
   (`platform_schema_history`) var. Servisin `V1`, `V2`'siyle çakışmaz. Dört servis tabloyu bir sonraki açılışta alır,
   servislere bir şey yazılmadı.
2. **Zincir, her dil için.** Önce istenen dilin değişikliği, sonra dosyası; sonra varsayılan dilin değişikliği ve dosyası;
   en sonda kodun kendisi.
3. **Hata yanıtı bozulmaz.** Veritabanı kapalıysa ya da satırdaki mesaj bozuksa dosyadaki mesaj kullanılır, uyarı
   loglanır.
4. **API, kaydetmeden önce denetler.** Dosyadaki mesajların build sırasında geçtiği denetimlerin en önemlileri: anahtar
   katalogda var mı, dil desteklenen bir dil mi, `MessageFormat` geçerli mi, parametre sayısı aynı mı.
5. **Gateway'de değişen bir şey yok.** Veritabanı yok; katalog yalnızca dosya, yönetici API'si de yok.

## Öğrenilecekler

* **Bir şemada iki Flyway geçmişi olabilir.** Geçmiş tablosunun adı bir ayardır (`table`). Platformun Flyway'i servisinkinin
  ayarlarını kopyalar, yalnızca geçmiş tablosunu ve klasörü değiştirir. Spring Boot'un `FlywayMigrationStrategy` kancası,
  Boot'un çağırdığı `migrate()`'in yerine geçer: önce servis, sonra platform.
* **Dolu şemada yeni geçmiş: baseline.** Geçmiş tablosu olmayan ama içinde tablo olan bir şemaya Flyway migration
  uygulamaz; şemanın elle mi kurulduğunu bilemez. `baselineOnMigrate` geçmişi bir başlangıç satırıyla açar. Tuzak:
  başlangıç sürümü varsayılanda `1`. Öyle kalsaydı Flyway platformun `V1`'ini "başlangıçtan önce" sayar ve sessizce
  atlardı. Tablo hiç açılmazdı (bozma denemesinde: `relation "error_message" does not exist`).
* **Asıl kaynak tek olmalı.** Tablo yalnızca değişiklikleri tutar. Dosya build sırasında denetlenmeye devam eder; tabloyu
  boşaltmak her şeyi dosyaya döndürür. Tüm mesajlar tabloya kopyalansaydı "dosyadaki düzeltme mi, tablodaki mi doğru?"
  sorusu doğardı.
* **Veritabanına yazılan, build'in denetiminden geçmez.** Aynı denetimlerin bir kısmı API'ye taşındı. Elle SQL ile yazılmış
  bozuk bir satır yine de olabilir; katalog onu okurken bir kez daha dener ve dosyaya düşer.
* **Kullanıcının dili `Accept-Language`'dan önce gelir.** Token'daki `locale` (Keycloak profili) önceliklidir (ADR-0017).
  Profili Türkçe olan orhan `Accept-Language: en` gönderse de Türkçe yanıt alır. İngilizce mesajı görmek için profili
  İngilizce olan john ile deneyin.
* **Test bağlamları bağlantı tutar.** Spring test bağlamlarını önbellekte açık tutar; her birinin Hikari havuzu
  varsayılanda 10 bağlantıyı boşta bekletir. Yeni bir IT sınıfı PostgreSQL'in 100 bağlantı sınırını aştırdı. Testlerde
  havuz artık en çok 4 bağlantı.
* **Bir platform uç noktası her serviste çalışmalı.** API sürümlemesini yalnızca event-service açmış. `version = "1"`
  yazılan bir eşleme öbür üç serviste uygulamayı açtırmadı. Platformun uç noktası sabit yol ve sürüm özniteliği olmadan
  yazıldı.

## Kendin dene

PostgreSQL ve Keycloak'ı açın, event-service'i çalıştırın:

```powershell
docker compose up -d --wait postgres keycloak
cd event-service; ./gradlew bootRun
```

İlk açılışta logda platformun migration'ı (mesajlar kısaltıldı):

```text
Schema "event" is up to date. No migration necessary.
Creating Schema History table "event"."platform_schema_history" ...
Successfully baselined schema with version: 0
Migrating schema "event" to version "1 - create error message"
Successfully applied 1 migration to schema "event"
```

Başka bir terminalde token'ları alın:

```powershell
function Get-Token($user) { (Invoke-RestMethod -Method Post -Uri http://localhost:8180/realms/ticketing/protocol/openid-connect/token `
  -Body @{ grant_type = 'password'; client_id = 'ticketing-dev-cli'; username = $user; password = 'test' }).access_token }
function Show($r) { [Text.Encoding]::UTF8.GetString($r.RawContentStream.ToArray()) }
$admin = @{ Authorization = "Bearer $(Get-Token 'ada')" }
$orhan = @{ Authorization = "Bearer $(Get-Token 'orhan')" }
$john = @{ Authorization = "Bearer $(Get-Token 'john')" }
$missing = "http://localhost:8081/api/v1/events/0193f000-0000-7000-8000-000000000000"
```

`Show`, `application/problem+json` gövdesini metne çevirir; `Invoke-WebRequest` onu bayt dizisi olarak verir. Olmayan bir
etkinliği isteyin, sonra mesajı değiştirin:

```powershell
Show (Invoke-WebRequest -Uri $missing -Headers $orhan -SkipHttpErrorCheck)
Invoke-RestMethod -Method Put -Uri http://localhost:8081/api/v1/admin/error-messages/EVT-BUS-0001/tr -Headers $admin `
  -ContentType application/json -Body '{"message":"{0} kimlikli etkinlik yok. Bağlantıyı denetleyin."}'
Show (Invoke-WebRequest -Uri $missing -Headers $orhan -SkipHttpErrorCheck)
Show (Invoke-WebRequest -Uri $missing -Headers $john -SkipHttpErrorCheck)
```

```text
{"detail":"Etkinlik bulunamadı: 0193f000-0000-7000-8000-000000000000","status":404,"title":"Bulunamadı","errorCode":"EVT-BUS-0001",...}
{"code":"EVT-BUS-0001","locale":"tr","message":"{0} kimlikli etkinlik yok. Bağlantıyı denetleyin.","updatedAt":"...","updatedBy":"..."}
{"detail":"0193f000-0000-7000-8000-000000000000 kimlikli etkinlik yok. Bağlantıyı denetleyin.","status":404,"title":"Bulunamadı",...}
{"detail":"Event not found: 0193f000-0000-7000-8000-000000000000","status":404,"title":"Not Found",...}
```

Değişiklik yalnızca Türkçede; john'un profili İngilizce, o dosyadaki İngilizce mesajı görür. Parametreyi unutun, orhan ile
deneyin:

```powershell
Show (Invoke-WebRequest -Method Put -Uri http://localhost:8081/api/v1/admin/error-messages/EVT-BUS-0001/tr -Headers $admin `
  -ContentType application/json -Body '{"message":"Etkinlik yok."}' -SkipHttpErrorCheck)
(Invoke-WebRequest -Method Put -Uri http://localhost:8081/api/v1/admin/error-messages/EVT-BUS-0001/tr -Headers $orhan `
  -ContentType application/json -Body '{"message":"{0} yok"}' -SkipHttpErrorCheck).StatusCode
```

```text
{"detail":"Mesaj 1 parametre almalı, 0 parametre kullanıyor.","status":400,"title":"Geçersiz istek","errorCode":"PLT-VAL-0010",...}
403
```

API'yi atlayıp tabloya bozuk bir satır yazın ve etkinliği yeniden isteyin:

```powershell
docker compose exec postgres psql -U event -d ticketing -c "insert into error_message (code, locale, message, updated_by) values ('EVT-BUS-0001', 'tr', 'Kapanmayan {0', gen_random_uuid())"
Show (Invoke-WebRequest -Uri $missing -Headers $orhan -SkipHttpErrorCheck)
```

Yanıt dosyadaki mesajdır ("Etkinlik bulunamadı: ..."). Uygulamanın logunda, yanıttaki `traceId` ile:

```text
WARN ... c.t.p.e.catalog.DatabaseErrorCatalog : Error catalog database has an invalid tr message for EVT-BUS-0001, using the files
```

Temizleyin: değişikliği silin, dosyadaki mesaj geri gelir.

```powershell
docker compose exec postgres psql -U event -d ticketing -c "delete from error_message"
```

## Alıştırmalar

1. **Baseline sürümü.** `PlatformMigrations`'tan `.baselineVersion("0")` satırını silin. `ErrorMessageOverrideIT`
   hangi testlerle, hangi hatalarla kırılıyor? `platform_schema_history`'de hangi satır var?
2. **Aynı geçmişte.** Platformun migration'ını `V0_1__create_error_message.sql` adıyla servisin klasörüne koysaydınız ilk
   seferde çalışırdı. Sonra platform `V0_2` eklese, `V1`'i uygulanmış bir serviste Flyway ne yapar? (`outOfOrder`)
3. **Veritabanı kapalıyken hata.** event-service çalışırken `docker compose stop postgres` deyin ve olmayan bir etkinliği
   isteyin. Yanıt ne kadar sürede geliyor, hangi mesajla? Neden? (İpucu: Hikari `connectionTimeout`.) step-02.6'nın
   önbelleği bunu nasıl değiştirir?
4. **Başlık da bir anahtar.** `problem.title.404`'ün Türkçesini "Kayıt yok" yapın. Hangi yanıtlar değişir? Parametre sayısı
   kaç olmalı?
5. **Gateway'de neden yok?** api-gateway'in bağlamında `DatabaseErrorCatalog` neden yok? Hangi koşul onu dışarıda
   bırakıyor? Gateway'in kendi `GTW-...` mesajlarını deploy etmeden değiştirmek isteseydiniz ne gerekirdi?
6. **Dört serviste ayrı ayrı.** `PLT-SEC-0001`'i event-service'te değiştirin; booking-service aynı mesajı mı döner? Bu
   neden böyle? Tek bir yerden değiştirmek için hangi seçenek gerekirdi?

## Sonraki adım

`step-02.6`: hata kataloğunun önbelleği (L1, Caffeine). Her hata yanıtı artık tabloyu okumayacak. Ama yönetici bir mesajı
değiştirince önbellekteki eski mesaj ne zaman düşecek?
