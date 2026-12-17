# step-04.7: Yeniden adlandırma (reservation, inventory-service, PROVIDER)

Karar: [ADR-0035](../adr/0035-yeniden-adlandirma.md) · Adların seçimi: [ADR-0034](../adr/0034-genel-rezervasyon-modeli.md)

## Bu adımda ne yaptık?

Proje artık bilet değil, genel bir rezervasyon sistemi. Adları buna göre değiştirdik. Davranış değişmedi: aynı
testler ve aynı yük testi yeni adlarla geçiyor.

| Eski | Yeni |
|---|---|
| `com.ticketing`, `ticketing.*` eklentileri ve ayarları, `Ticketing*` sınıfları | `com.reservation`, `reservation.*`, `Reservation*` |
| `event-service/`, `com.ticketing.event` | `inventory-service/`, `com.reservation.inventory` |
| Keycloak realm `ticketing`, `ticketing-web`, `ticketing-dev-cli` | `reservation`, `reservation-web`, `reservation-dev-cli` |
| PostgreSQL `ticketing` veritabanı, `event` şeması, `event_owner` | `reservation`, `inventory`, `inventory_owner` |
| Redis kullanıcısı `event`, anahtarlar `event:...` | `inventory`, `inventory:...` |
| `EVT-BUS-0011` | `INV-BUS-0011` |
| Rol `ORGANIZER`, yanıtta `organizerId` | `PROVIDER`, `providerId` |

```text
inventory-service/src/main/resources/db/migration/V5__rename_organizer_to_provider.sql   sütun ve indeks
.github/scripts/migrations-immutable.sh                                                 taşınan göçü tanır
.github/scripts/openapi-breaking.sh                                                     taşınan sözleşmeyi karşılaştırır
arch/adr/*.md, arch/*.md, README.md                                                     yeni adlarla
```

1. **Taşıma, sonra metin.** `git mv` ile klasörler ve dosyalar, sonra sıralı değiştirme. git taşımaları görür:
   `git show --stat -M` dosyaların çoğunu `R` (rename) olarak listeler.
2. **Dokunulmayanlar:** uygulanmış göçler (`V1` ... `V4`), adım rehberleri (`arch/steps/`), ADR-0034'ün eşleme
   tablosu.
3. **Elle:** `event` hem servisin ad alanı hem tablo adı. Ad alanı değişti (`schema: inventory`), tablo değişmedi
   (`@Table(name = "event")`).
4. **Sütun yeni göçle:** `V1`'deki `organizer_id` değiştirilemez; `V5` yeniden adlandırır.
5. **CI taşınan göçü tanır:** `migrations.yml` göçü eski yolda bulamazsa, başka servis klasöründe aynı adla ve bayt
   bayt aynı arar.
6. **Sözleşme denetimi taşınan servisi atlıyordu.** `openapi-breaking.sh` eski sözleşmeyi aynı yolda bulamayınca
   "yeni servis" deyip geçiyordu; `organizerId` → `providerId` (6 kırıcı değişiklik) görünmezdi. Artık eşi olmayan
   tek eski ve tek yeni sözleşme karşılaştırılır.
7. **Platformun göçü denetimin dışındaydı.** platform-starter'ın göçü `db/migration`'da değil paketin altında; hem
   değiştirme betiğinin hariç tutma kalıbından hem CI denetiminden kaçtı, bir yorum satırı değişti. Geri alındı;
   denetim artık her `src/main/resources/**/migration/V*.sql`'e bakar.
8. **ADR'ler de düzeltildi.** Yazıldıkları günkü metin kendi tag'lerinde (`arch/adr/README.md`, "Adlar").

## Öğrenilecekler

* **Ad değiştirmek bir taşıma işidir.** İçerik farkı küçük kalırsa git dosyayı "taşındı" diye gösterir ve inceleme
  kolaylaşır. Taşıma ve içerik aynı commit'te olsa da git benzerlikten (`-M`, varsayılan %50) bulur.
* **Sıra önemli.** `com.ticketing.event` → `com.reservation.inventory`, genel `ticketing` → `reservation`'dan önce
  yapılmalı; yoksa `com.reservation.event` olur.
* **Aynı sözcük iki anlam.** `event` servisin ad alanıydı ve tablonun adı. Körü körüne değiştirmek
  `@Table(name = "inventory")` yazardı; Hibernate doğrulaması açılışta yakalardı (ADR-0024).
* **Uygulanmış göç değişmez, taşınabilir.** Flyway yolu değil, sürümü ve checksum'ı saklar
  (`flyway_schema_history`). Klasörü taşımak güvenli; içeriği değiştirmek değil.
* **Değiştirme metni bozar.** "`ORGANIZER` → `PROVIDER`" yazan satır değiştirmeden sonra "`PROVIDER` → `PROVIDER`"
  oldu. Eşlemeyi anlatan satırlar elle yazılır.
* **Üretilen dosya elle değiştirilmez.** OpenAPI sözleşmesi koddan üretilir; değiştirme betiği alan adını doğru
  değiştirdi ama alfabetik sırayı ve YAML satır kırmasını bozdu. `./gradlew updateOpenApi` ile yeniden üretildi.
* **Hariç tutma kalıbı da bir varsayımdır.** "Göçler `db/migration`'da" varsayımı platformun göçünü dışarıda bıraktı;
  hem değiştirme betiğinde hem CI'da. Kalıbı yazmadan önce `git ls-files | grep 'V[0-9]*__'` ile gerçek listeye bakılır.
* **Türkçe ekler.** "organizatörün" → "sağlayıcının": ünlü uyumu değişir, ek de değişir.
* **Üretimde tek adım olmazdı:** realm adı token'ın `iss`'i, rol adı token'da, Redis öneki tutmaları gizler, API
  alanı istemciyi kırar. ADR-0035'te bir tablo var.

## Kendin dene

Eski compose projesi `ticketing` adındaydı; yenisi `reservation`. Volume'ler de yeni: realm, şemalar ve Redis
kullanıcıları ilk açılışta yeni adlarla kurulur.

```bash
docker compose -p ticketing down          # eski proje (volume'leri kalır)
docker compose up -d --wait keycloak postgres redis
```

Token, `PROVIDER` rolüyle:

```bash
TOKEN=$(curl -s -d grant_type=password -d client_id=reservation-dev-cli -d username=orhan -d password=test \
  http://localhost:8180/realms/reservation/protocol/openid-connect/token | jq -r .access_token)
echo "$TOKEN" | cut -d. -f2 | base64 -d 2>/dev/null | jq '{iss, aud, roles}'
```

Beklenen: `iss` `.../realms/reservation`, `aud` `reservation-api`, `roles` `["PROVIDER"]`.

Şema ve Redis kullanıcısı:

```bash
docker compose exec postgres psql -U postgres -d reservation \
  -c "select nspname, pg_get_userbyid(nspowner) from pg_namespace where nspname = 'inventory'"
docker compose exec redis redis-cli --user admin --pass admin ACL GETUSER inventory
```

Servis ve göç:

```bash
cd inventory-service && ./gradlew bootRun
docker compose exec postgres psql -U postgres -d reservation \
  -c "select version, description from inventory.flyway_schema_history order by installed_rank"
```

`5 | rename organizer to provider` son satır olmalı.

Göç denetimi, taşıma ve değiştirme:

```bash
mkdir .base && git archive step-04.6 event-service/src/main/resources/db/migration \
  platform-starter/src/main/resources/com/ticketing/platform/persistence/migration | tar -xf - -C .base
.github/scripts/migrations-immutable.sh .base        # "Taşınmış, içeriği aynı: ..." beş satır, çıkış 0
echo "-- x" >> inventory-service/src/main/resources/db/migration/V2__add_event_version.sql
.github/scripts/migrations-immutable.sh .base        # V2 için hata, çıkış 1
git checkout inventory-service/src/main/resources/db/migration/V2__add_event_version.sql && rm -rf .base
```

### Eski adlar kaldı mı?

```bash
git grep -nIiE "ticketing|organiz(er|atör)|\bEVT\b" -- . ':!arch/steps/' ':!*/db/migration/V*.sql' \
  ':!arch/adr/0034-*' ':!arch/adr/0035-*'
```

Sonuç yalnızca eski adları bilerek anlatan satırlar olmalı: ADR dizinindeki "Adlar", güncelleme notları, yol
haritası ve servis haritasındaki eşlemeler, CI betiklerinin yorumu, V2 şemasını yazan `VenueMigrationIT`.

### Ölçümler

| Ne | Sonuç |
|---|---|
| Sekiz build | Yeşil; inventory-service 244 test (+1: V5), platform-starter 222, gateway 46, booking 71, payment 71, notification 72 |
| Yük testi, yerelde | 500 tutma, 1 kazanan, 0 hata; p95 923 ms, en çok 956 ms; seyirci p95 480 ms |
| oasdiff, step-04.6'ya göre | 6 kırıcı (yanıtlardan `organizerId` kalktı), 3 uyarı (Keycloak adresleri) |

### Bozma denemeleri

| Bozulan | Yakalayan |
|---|---|
| V5'i sil | `JpaEventRepositoryIT` 9/9: `missing column [provider_id] in table [event]` |
| Taşınan göçe bir satır ekle | `migrations-immutable.sh`, çıkış 1 |
| Platformun V1'ine bir satır ekle | Aynı (eskiden bu klasöre bakılmıyordu) |
| Sözleşmeyi elle değiştir | `OpenApiContractIT`: alan sırası ve satır kırma üretilenle aynı değil |
| Eski şemaya yeni sütun adıyla yaz | `VenueMigrationIT`: V2 şemasında sütun `organizer_id` |

## Alıştırmalar

1. `V5`'i silip servisi aç. Hata ne der? Hangi katman yakaladı?
2. `inventory-service` klasörünü `stock-service` olarak taşı, `migrations-immutable.sh`'i çalıştır. Neden geçti?
   Sonra `V1`'e bir boşluk ekle.
3. Keycloak'ta orhan'a hem `PROVIDER` hem eski `ORGANIZER` rolü olsaydı uygulama ne yapardı? Kademeli bir geçişte iki
   rolü kabul eden kod nereye yazılırdı (ADR-0014)?
4. Redis önekini değiştirmeden hemen önce tutulmuş bir koltuk yeni sürümde ne olur? Kullanıcı ne görür?
5. `git log --follow inventory-service/src/main/java/com/reservation/inventory/domain/Event.java` ile dosyanın
   geçmişine bak. `--follow` olmadan ne değişiyor?
