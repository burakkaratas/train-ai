---
status: "accepted"
date: 2026-12-17
decision-makers: [proje ekibi]
---

# Yeniden adlandırma: tek mekanik değişiklik, davranış aynı; sütun yeni göçle, taşınan göçü CI tanır

## Bağlam ve Problem

ADR-0034 projeyi genel bir rezervasyon sistemine çevirdi ve yeni adları seçti: `reservation`, `inventory-service`,
`PROVIDER`, `INV-`. Adlar kodda, yapılandırmada, altyapıda ve belgelerde geçiyor:

* Java paketleri (`com.ticketing.*`), `Ticketing*` sınıfları, build-logic eklentileri (`ticketing.*`), ayarlar
  (`ticketing.persistence.schema`, ...);
* Keycloak realm'i, istemcileri ve rolü; PostgreSQL veritabanı, şeması ve rolleri; Redis ACL kullanıcısı ve öneki;
* hata kodları; API yanıtındaki `organizerId`; veritabanındaki `organizer_id` sütunu;
* CI iş akışları, Dependabot, yük testi; ADR'ler ve `arch/` belgeleri.

Bunlar nasıl değişir: bir kerede mi, eski adları bir süre kabul ederek mi? Uygulanmış göçler (ADR-0023) ve onları
denetleyen CI ne olur?

## Karar Etkenleri

* Davranış değişmemeli: aynı testler, aynı yük testi, yeni adlarla geçmeli.
* Uygulanmış göçler bayt bayt aynı kalmalı (ADR-0023, `migrations.yml`).
* İnceleme mümkün olmalı: git dosya taşımalarını taşıma olarak görmeli, içerik farkı küçük kalmalı.
* Eski ad geride kalmamalı (yarım kalan yeniden adlandırma, iki adın aynı anda yaşaması).
* Henüz üretim ve istemci yok; ama üretimde nasıl yapılacağı yazılı olmalı.

## Değerlendirilen Seçenekler

* **Tek mekanik değişiklik**
* **Kademeli: eski adlar bir süre kabul edilir** (eski ayar adları, iki rol, iki hata öneki)
* **Yalnızca yeni kod yeni adlarla; eskisi kalır**

## Karar

Seçilen: **tek mekanik değişiklik.** Davranış değişmez; değişiklik bir betikle yapıldı, sonra elle düzeltildi.

| Eski | Yeni |
|---|---|
| `com.ticketing`, `ticketing.*` eklentileri ve ayarları, `Ticketing*` sınıfları | `com.reservation`, `reservation.*`, `Reservation*` |
| `event-service`, `com.ticketing.event` | `inventory-service`, `com.reservation.inventory` |
| `event.seat-hold.ttl` | `inventory.seat-hold.ttl` |
| Keycloak realm `ticketing`, istemciler `ticketing-web`, `ticketing-dev-cli`, kitle `ticketing-api` | `reservation`, `reservation-web`, `reservation-dev-cli`, `reservation-api` |
| PostgreSQL veritabanı `ticketing`, şema ve roller `event`, `event_owner` | `reservation`, `inventory`, `inventory_owner` |
| Redis kullanıcısı ve öneki `event`, `event:` | `inventory`, `inventory:` |
| Parola değişkenleri `EVENT_DB_PASSWORD`, `EVENT_OWNER_DB_PASSWORD`, `EVENT_REDIS_PASSWORD` | `INVENTORY_...` |
| Hata kodları `EVT-...` | `INV-...` (numaralar aynı) |
| Rol `ORGANIZER`, `OrganizerId`, `organizerId` | `PROVIDER`, `ProviderId`, `providerId` |
| Sütun `event.organizer_id`, indeks `event_organizer_id_idx` | `provider_id`, `event_provider_id_idx` (`V5`) |
| Compose projesi `ticketing` | `reservation` |

Adı değişmeyenler: domain kavramları (`Event`, `Venue`, `EventSeat`; `Venue` step-04.8'de değişecek), tablolar
(`event`, `event_seat`, ...), uç noktalar (`/api/v1/events`, `/api/v1/venues`), port 8081, diğer servislerin önekleri.

### Ayrıntılar

**Nasıl yapıldı?** Önce `git mv` ile klasörler ve dosyalar (`event-service/`, `com/ticketing/`,
`ticketing.*.gradle.kts`, `Ticketing*.java`, realm dosyası); sonra metinde sıralı değiştirme. Sıra önemli:
`com.ticketing.event` → `com.reservation.inventory` genel `ticketing` → `reservation`'dan önce. Kapsam dışında
kalanlar:

* **Uygulanmış göçler** (`V1` ... `V4`): yorumlarında `EVT-` ve `organizer_id` geçiyor, olduğu gibi kaldı.
* **Adım rehberleri** (`arch/steps/`): her biri kendi tag'indeki kodu anlatır.
* **ADR-0034:** eski ve yeni adların tablosu bilerek eski adları taşır.

Elle düzeltilenler: `event` sözcüğü hem servisin ad alanı (şema, rol, Redis kullanıcısı) hem tablo adı. Yalnızca ad
alanı olanlar değişti (`schema: event`, `RedisNamespace("event")`, `~event:*`, `CREATE SCHEMA event`), tablolar
değişmedi (`@Table(name = "event")`, `Index Scan ... on event`). Türkçe ekler: "organizatörün" → "sağlayıcının",
"organizatöre" → "sağlayıcıya". Eşlemeyi anlatan satırlar ("`ORGANIZER` → `PROVIDER`") değiştirmeden sonra
"`PROVIDER` → `PROVIDER`" olmuştu; elle yazıldı.

**Sütun: yeni göç.** `V1`'deki `organizer_id` değiştirilemez; `V5__rename_organizer_to_provider.sql` sütunu ve indeksi
yeniden adlandırır. PostgreSQL'de bu yalnızca katalog değişikliği, tablo yeniden yazılmaz.

**Taşınan göç.** `migrations.yml` hedef daldaki her `V*.sql`'i aynı yolda arıyordu; `event-service/` klasörü
taşınınca dört göç "silinmiş" sayılırdı. Flyway yola değil sürüme ve içeriğin checksum'ına bakar. Betik artık yolda
bulamadığı göçü başka bir servis klasöründe aynı adla arar; bayt bayt aynıysa "taşınmış" der ve geçer. Taşınıp
değiştirilmiş göç yine kırar.

**Platformun göçü denetimin dışındaydı.** platform-starter'ın kendi göçleri `db/migration`'da değil, paketin altında
(`com/.../persistence/migration`, ADR-0026). Betiğin hariç tuttuğu kalıp (`*/db/migration/V*.sql`) buna uymadı ve
uygulanmış `V1__create_error_message.sql`'in bir yorum satırı `EVT-` → `INV-` oldu. Yorum da checksum'a girer: onu
uygulamış her veritabanında uygulama açılmazdı. CI'daki denetim de yalnızca `db/migration`'a baktığı için görmezdi. İlk
build'de yakalanmadı: platform göçlerini platform-starter'ın kendi testleri değil, servislerdeki
`ErrorMessageOverrideIT` çalıştırır. Gözden geçirirken bulundu. Dosya geri alındı, paketle birlikte taşındı; denetim
artık her `src/main/resources/**/migration/V*.sql`'e bakar, taşınan dosyayı yoldan bağımsız, adı ve baytlarıyla tanır.

**Taşınan sözleşme.** Aynı sorun `openapi.yml`'de daha sinsiydi: `openapi-breaking.sh` eski sözleşmeyi aynı yolda
bulamayınca "yeni servis; atlandı" diyordu. `organizerId` → `providerId` kırıcı değişikliği sessizce geçerdi. Betik
artık eşi olmayan tek eski sözleşmeyi eşi olmayan tek yeni sözleşmeyle karşılaştırır (birden fazlaysa eşleme belirsiz,
eskisi gibi atlanır). oasdiff, step-04.6'ya göre: 6 hata (altı yanıttan zorunlu `organizerId` kalktı; `providerId`
eklendi) ve 3 uyarı (Swagger UI'ın Keycloak adresleri yeni realm'e). PR açılsaydı `breaking-change` etiketi gerekirdi
(ADR-0020).

**ADR'ler de düzeltildi.** Kullanıcının isteği: ADR'ler bugünkü kodu anlatsın. MADR geleneği kabul edilmiş kaydı
değiştirmemektir; burada eski metin her adımın tag'inde duruyor (`git show step-04.5:arch/adr/0014-...`) ve
`arch/adr/README.md` bunu söylüyor. Eşlemenin kendisi ADR-0034'te ve burada.

**Üretimde olsaydı.** Tek adım yetmezdi:

| Ne | Üretimde |
|---|---|
| Şema ve roller | `ALTER SCHEMA event RENAME TO inventory`, `ALTER ROLE ... RENAME TO ...`. SCRAM parolası korunur (MD5 parola silinirdi). Flyway'in geçmiş tablosu şemayla birlikte taşınır. |
| Redis | Önek değişince eski tutmalar görünmez; 10 dakikalık tutmalar bitene kadar beklenir ya da önek iki sürüm boyunca okunur. |
| Keycloak | Realm adı token'ın `iss`'i: yeni realm, kullanıcıların taşınması, eski token'ların süresinin dolması. Rol adı token'da: iki rol bir süre birlikte kabul edilir. |
| Hata kodları | `error_message` tablosundaki değişiklikler (ADR-0026) `EVT-` koduyla kalır; `update ... set code = replace(code, 'EVT-', 'INV-')`. |
| API | `organizerId` → `providerId` kırıcı; v2 ya da iki alan bir süre birlikte (ADR-0031'deki gibi). |
| Sütun | Genişlet, taşı, daralt (ADR-0031): eski sürüm açıkken `organizer_id` okunur. |

**Yerel ortam.** Compose projesinin adı değiştiği için volume'ler de yeni (`reservation_*`): Keycloak realm'i,
PostgreSQL şemaları ve Redis kullanıcıları ilk açılışta yeni adlarla kurulur. Eski `ticketing_*` volume'leri
kendiliğinden silinmez: `docker volume ls --filter name=ticketing_`.

### Sonuçlar

* İyi: tek ad; kodda ve belgelerde eski ad yok (aranınca yalnızca uygulanmış göçler, adım rehberleri ve ADR-0034).
* İyi: git taşımaları görüyor; içerik farkı çoğunlukla paket satırları.
* İyi: CI taşınan göçü ve taşınan sözleşmeyi tanıyor; bir servisin klasörü yeniden adlandırılabilir, kırıcı değişiklik
  gizlenmez.
* Kötü: yerel ortam yeniden kuruldu; eski volume'ler elle silinir.
* Kötü: API kırıldı (`providerId`); istemci olsaydı v2 gerekirdi.
* Kötü: adım rehberleri eski adlarla; bugünkü kodla birlikte okunurken bunu bilmek gerek.

### Doğrulama

* Sekiz build yeşil (biçim, statik analiz, testler, kapsam, PIT): inventory-service 244 test (131 birim, 113
  entegrasyon; step-04.5'e göre +1, V5 testi), platform-starter 222, api-gateway 46, booking-service 71,
  payment-service 71, notification-service 72; architecture-rules ve load-tests.
* `VenueMigrationIT.theOrganizerBecomesTheProviderWithItsData`: V4'te yazılmış satırın sahibi V5'ten sonra
  `provider_id`'de; `organizer_id` yok; indeks `event_provider_id_idx`.
* Yerel ortam sıfırdan (`reservation` compose projesi): token'da `iss` `.../realms/reservation`, `aud`
  `reservation-api`, rol `PROVIDER`; şema `inventory`, sahibi `inventory_owner`; göç geçmişinde V1 ... V5 ve platformun
  V1'i; Redis anahtarları `inventory:hold:...`, `inventory:errors:...`.
* Yük testi (`SameSeatHoldSimulation`, yerelde, Redis açık): 500 tutmada 1 kazanan, 0 hata, p95 923 ms, en çok
  956 ms, seyirci p95 480 ms.
* CI betikleri: `migrations-immutable.sh` step-04.6'ya göre beş göçü "taşınmış" der, çıkış 0; taşınan servis ya da
  platform göçüne bir satır eklenince çıkış 1. `openapi-breaking.sh` inventory-service'te 6 kırıcı değişiklik bulur,
  çıkış 1; `ALLOW_BREAKING=true` ile 0. actionlint ve shellcheck temiz.
* Bozma denemeleri:

  | Bozulan | Yakalayan |
  |---|---|
  | V5 yok | `JpaEventRepositoryIT` 9/9 kırılır: `Schema validation: missing column [provider_id] in table [event]` |
  | Taşınan göçe bir satır | `migrations-immutable.sh`, çıkış 1 |
  | Platformun V1'ine bir satır | Aynı; önceki kalıpla görülmüyordu |
  | Sözleşme elle değiştirildi, üretilmedi | `OpenApiContractIT` (alan sırası, satır kırma): sözleşme `updateOpenApi` ile üretilir |
  | `VenueMigrationIT` eski şemaya `provider_id` yazdı | `BadSqlGrammarException`: V2 şemasında sütun `organizer_id` |

* Eski adlar aranınca (`ticketing`, `organizer`, `organizatör`, `EVT`, `event-service`; adım rehberleri, uygulanmış
  göçler, ADR-0034 ve ADR-0035 hariç) yalnızca eski adı bilerek anlatan satırlar kalır: ADR dizinindeki "Adlar",
  ADR-0005 ve ADR-0014'teki güncelleme notları, yol haritası ve servis haritasındaki eşlemeler, iki CI betiğinin
  yorumu, V2 şemasını yazan `VenueMigrationIT`.

## Seçeneklerin Artı ve Eksileri

### Tek mekanik değişiklik

* İyi, çünkü eski ve yeni ad hiçbir an birlikte yaşamaz.
* İyi, çünkü betik tekrarlanabilir; gözden kaçan elle düzeltilir, arama doğrular.
* Kötü, çünkü büyük bir değişiklik (yüzlerce dosya); üretimde ayrı ayrı dağıtım gerekirdi.

### Kademeli

Eski ayar adları uyarıyla okunur, iki rol ve iki önek bir süre kabul edilir.

* İyi, çünkü üretimde kesintisiz geçiş böyle yapılır.
* Kötü, çünkü üretim ve istemci yok: karşılığı olmayan bir karmaşıklık; ve kaldırılması unutulan uyumluluk kodu kalır.

### Yalnızca yeni kod

* Kötü, çünkü iki ad birlikte yaşar; okuyan hangisinin doğru olduğunu bilmez.

## Ek Bilgiler

* ADR-0034 (karar ve adlar), ADR-0023 (göçlerin değişmezliği), ADR-0031 (genişlet, taşı, daralt), ADR-0026 (hata
  mesajı tablosu).
* PostgreSQL, `ALTER ROLE ... RENAME` ve MD5 parolası:
  [ALTER ROLE](https://www.postgresql.org/docs/current/sql-alterrole.html).
* Flyway, checksum ve sürüm: [Flyway: Migrations](https://documentation.red-gate.com/flyway/flyway-concepts/migrations).
