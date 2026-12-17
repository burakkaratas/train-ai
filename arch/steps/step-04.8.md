# step-04.8: Kaynak, etkinliğin aralığı ve çakışma

Karar: [ADR-0036](../adr/0036-kaynak-zaman-araligi-ve-cakisma.md) · Genel model: [ADR-0034](../adr/0034-genel-rezervasyon-modeli.md)

## Bu adımda ne yaptık?

Salon artık **kaynak**: sinema salonu, toplantı odası, stüdyo. Etkinliğin bir **sonu** var. Aynı kaynakta iki
yayınlanmış etkinlik aynı saatte olamaz; seanslar arasında kaynağın **hazırlık süresi** kadar boşluk kalır.

```text
inventory-service/src/main/resources/db/migration/V6__resource_and_occupancy.sql   tablolar, ends_at, doluluk ve kısıt
postgres/init/10-service-schemas.sh                                               btree_gist, extensions şemasında
domain/TimeRange.java, Occupation.java                                            [başlangıç, bitiş) ve programın satırı
domain/Resource.java (turnover), Event.java (endsAt, schedule, occupancyOn)
application/port/out/ResourceOccupancy.java                                       doluluk portu
adapter/out/persistence/JdbcResourceOccupancy.java                                düz SQL, tstzrange
adapter/in/web/ResourceController.java                                            /api/v1/resources, .../schedule
```

1. **Ad:** `Venue` → `Resource`; `/api/v1/venues` → `/api/v1/resources`. v1 bilerek kırıldı, istemci yok.
2. **Etkinliğin sonu:** `endsAt` zorunlu ve başlangıçtan sonra (`INV-VAL-0024`). Erteleme süreyi korur.
3. **Hazırlık süresi:** kaynağın özelliği, `turnoverMinutes` 0-1440 (`INV-VAL-0025`), verilmezse 0. Etkinlik
   kaynağı `[başlangıç, bitiş + hazırlık)` için kaplar.
4. **Tek doluluk tablosu** `resource_occupancy` ve dışlama kısıtı:
   `exclude using gist (resource_id extensions.gist_uuid_ops with =, period with &&)`.
5. **Yayınlama** önce kaynağı kaplar (`insert ... on conflict do nothing`), sonra koltukları oluşturur. Kesişme varsa
   409 (`INV-BUS-0013`), etkinlik taslak kalır. **Erteleme** aralığı taşır, **iptal** bırakır.
6. **Program:** `GET /api/v1/resources/{id}/schedule?from=&to=` (en çok 31 gün, `INV-VAL-0026`).
7. **Eklenti** (`btree_gist`) yöneticinin işi: init betiği `extensions` şemasına kurar. Göç yalnızca var mı diye
   bakar.

## Öğrenilecekler

* **Birden çok satıra bakan kural.** "Bu aralıkla kesişen başka satır var mı?" sorusunu tek satırın `check`'i ya da
  bir aggregate cevaplayamaz. "Önce oku, sonra yaz" iki eşzamanlı istekte iki kez "boş" der. Dışlama kısıtı kuralı
  veritabanına taşır: ikinci `INSERT` birincinin onaylanmamış satırını görür ve **bekler**.
* **`on conflict do nothing` dışlama kısıtıyla da çalışır.** Kısıt ihlali PostgreSQL'de işlemi bozar; sonraki her
  komut reddedilir. `on conflict do nothing` ihlali "0 satır"a çevirir, işlem sağlam kalır, 409'u use case verir.
* **Yarım açık aralık `[)`.** 10:00-12:00 ile 12:00-14:00 kesişmez. `tstzrange` varsayılanı `[)`; Java'daki
  `TimeRange.overlaps` aynı kural (`start < other.end && other.start < end`).
* **Kısıt neden ayrı bir tabloda?** step-04.9'da doğrudan oda tutmaları da aynı kurala girecek. Dışlama kısıtı tek
  tabloda çalışır; etkinlik ile tutma ayrı tablolarda olsaydı birbirini göremezdi.
* **Eklentiyi kim kurar?** Şemanın sahibi kuramaz (veritabanında `CREATE` yok) ve kuramamalı. Yönetici bir kez,
  ayrı bir şemaya kurar; göç operatör sınıfını şemasıyla yazar (`extensions.gist_uuid_ops`). Uygulamanın rolüne o
  şemada yetki gerekmez: kısıt denetimi yetki istemez.
* **PostgreSQL 18 `NOT NULL` kısıtlarına ad verir.** Tablo ya da sütun adı değişince kısıt adları eskide kalır
  (`event_organizer_id_not_null`, V5'ten). `V6` eski ad geçen kısıtları bir döngüyle yeniden adlandırır.
* **Javadoc da derlenir.** Mekanik değiştirme "`venue` metni kalktı" cümlesini "`{@code resource}` metni" yaptı;
  Error Prone (`InvalidParam`) bunu `resourceId` parametresine yazım hatası sandı ve `-Werror` derlemeyi durdurdu.

## Kendin dene

Yerel PostgreSQL bu adımdan önce kurulduysa init betiği yeniden çalışmaz. Ya volume'ü sil:

```bash
docker compose down -v && docker compose up -d --wait keycloak postgres redis
```

ya da eklentiyi elle kur:

```bash
docker compose exec postgres psql -U postgres -d reservation -c "
  create schema if not exists extensions; revoke all on schema extensions from public;
  create extension if not exists btree_gist schema extensions;
  grant usage on schema extensions to inventory_owner, booking_owner, payment_owner, notification_owner"
```

Servis (`V6` uygulanır):

```bash
cd inventory-service && ./gradlew bootRun
```

Token'lar ve hazırlık süresi 30 dakika olan bir salon:

```bash
token() { curl -s -d grant_type=password -d client_id=reservation-dev-cli -d username=$1 -d password=test \
  http://localhost:8180/realms/reservation/protocol/openid-connect/token | jq -r .access_token; }
ORHAN=$(token orhan); AYSE=$(token ayse)
API=http://localhost:8081/api/v1
HALL=$(curl -s -H "Authorization: Bearer $ORHAN" -H 'Content-Type: application/json' $API/resources -d '{
  "name":"Salon 1","turnoverMinutes":30,"sections":[{"code":"A","rows":[{"label":"1","seats":10}]}]}' | jq -r .id)
```

Üç seans: 14:00-16:00, 16:15-18:15 (hazırlık bitmeden), 16:30-18:30 (tam bittiğinde):

```bash
DAY=$(date -u -d '+10 days' +%F)
event() { curl -s -H "Authorization: Bearer $ORHAN" -H 'Content-Type: application/json' $API/events -d "{
  \"name\":\"$1\",\"resourceId\":\"$HALL\",\"startsAt\":\"${DAY}T$2:00Z\",\"endsAt\":\"${DAY}T$3:00Z\",
  \"prices\":[{\"section\":\"A\",\"amount\":200,\"currency\":\"TRY\"}]}" | jq -r .id; }
publish() { curl -s -o /dev/null -w '%{http_code}\n' -X POST -H "Authorization: Bearer $ORHAN" $API/events/$1/publish; }
MATINE=$(event Matine 14:00 16:00); EARLY=$(event Erken 16:15 18:15); SOIREE=$(event Suare 16:30 18:30)
publish $MATINE; publish $EARLY; publish $SOIREE
```

Beklenen: `200`, `409`, `200`. 409'un gövdesi:

```bash
curl -s -X POST -H "Authorization: Bearer $ORHAN" $API/events/$EARLY/publish | jq '{errorCode, detail}'
```

Program (herkes görür; taslak `Erken` yok):

```bash
curl -s -H "Authorization: Bearer $AYSE" \
  "$API/resources/$HALL/schedule?from=${DAY}T00:00:00Z&to=${DAY}T23:59:59Z" | jq '.entries[] | {name, startsAt, occupiedUntil}'
```

İptal kaynağı bırakır. Matineyi iptal et: `Erken` yine 409, çünkü 16:15-18:45'i kaplar ve `Suare` 16:30'da
başlıyor. `Suare`'yi de iptal et: `Erken` yayınlanır.

```bash
cancel() { curl -s -o /dev/null -X POST -H "Authorization: Bearer $ORHAN" $API/events/$1/cancel; }
cancel $MATINE; publish $EARLY      # 409
cancel $SOIREE; publish $EARLY      # 200
```

Tablodaki kısıt, uygulamayı atlayan bir yazmada da:

```bash
docker compose exec postgres psql -U postgres -d reservation -c "
  insert into inventory.resource_occupancy (resource_id, period)
  select resource_id, tstzrange(lower(period), upper(period)) from inventory.resource_occupancy limit 1"
```

Beklenen: `conflicting key value violates exclusion constraint "resource_occupancy_no_overlap"`.

### Kır ve gör

* **Kısıtı kaldır:** `V6`'daki `constraint resource_occupancy_no_overlap exclude ...` satırını sil ve testleri
  çalıştır. `ResourceOccupancyIT` kesişen ikinci yayınlamada 200 alır, iki eşzamanlılık testi bekleyen bağlantı
  bulamaz.
* **`on conflict do nothing`'i kaldır** (`JdbcResourceOccupancy.occupy`): kesişmede 409 yerine 500
  (`DataIntegrityViolationException`), çünkü kısıt ihlali bir hata olarak yükselir.
* **Eklentisiz göç:** `DataMigrationIT.withoutTheExtensionTheMigrationExplainsWhatIsMissing`.

Bu deneylerin sonuçları ve ölçümler: [ADR-0036, Doğrulama](../adr/0036-kaynak-zaman-araligi-ve-cakisma.md#doğrulama).
