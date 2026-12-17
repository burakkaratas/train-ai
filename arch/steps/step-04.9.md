# step-04.9: Doğrudan aralık tutması

Karar: [ADR-0037](../adr/0037-dogrudan-aralik-tutmasi.md) · Doluluk tablosu: [ADR-0036](../adr/0036-kaynak-zaman-araligi-ve-cakisma.md)

## Bu adımda ne yaptık?

Müşteri artık **kaynağın kendisini** bir aralık için tutabiliyor: toplantı odası 14:00-16:00. Etkinlik yok. Tutma
etkinliklerle aynı doluluk tablosunda ve aynı dışlama kısıtında; tutma ile etkinlik de, iki tutma da kesişmez. Koltuk
tutması gibi 10 dakikada kendiliğinden kalkar.

```text
inventory-service/src/main/resources/db/migration/V7__range_hold.sql   kiralama koşulları, tutma sütunları, kısıtlar
domain/RentalTerms.java                                              adım, en kısa / en uzun süre, hizalama, fiyat
domain/RangeHold.java                                                tutma: aralık, fiyat, bitiş
domain/Resource.java (rental, requireRentable, requireSeats)
application/service/RangeHoldService.java                            tut, bırak, temizle
adapter/out/persistence/JdbcResourceOccupancy.java                   önce süresi geçeni sil, sonra yaz
adapter/in/web/RangeHoldController.java                              /api/v1/resources/{id}/holds
adapter/in/scheduling/ExpiredHoldPurgeJob.java                       zamanlanmış temizlik
platform-starter/.../scheduling/ReservationSchedulingAutoConfiguration.java   @EnableScheduling, bütün servisler
architecture-rules/.../ReservationArchitectureRules.java             @Scheduled yalnızca adapter.in.scheduling
load-tests/.../SameRangeHoldSimulation.java                          aynı saate 500 istek
```

1. **Kiralama koşulları** kaynağın isteğe bağlı özelliği (`rental`): saatlik ücret, adım (5 dakika-24 saat, günü tam
   böler), en kısa ve en uzun süre (adımın katı, en çok 31 gün).
2. **Koltuksuz kaynak** izinli, kiralama koşulu varsa (toplantı odası). Koltuksuz kaynakta etkinlik açılmaz
   (`INV-BUS-0015`); kiralama koşulu olmayan kaynak tutulmaz (`INV-BUS-0014`).
3. **Tutma:** `POST /api/v1/resources/{id}/holds` (`from`, `to`). Aralık gelecekte, UTC'de adıma hizalı
   (`INV-VAL-0029`), süresi sınırlar içinde (`INV-VAL-0030`). Fiyat süre × saatlik ücret, tutmada sabitlenir.
4. **Aynı kısıt:** tutma satırı etkinlik satırıyla aynı tabloda; kesişirse 409 (`INV-BUS-0013`). Hazırlık süresi
   tutmaya da eklenir.
5. **Süresi geçen tutma:** kısıt `now()` kullanamaz, süresi geçmiş satırı da canlı sayar. Yazan işlem önce aynı
   kaynakta kesişen süresi geçmiş tutmaları siler, sonra yazar. Program ve bırakma süresi geçeni görmez. Zamanlanmış iş
   5 dakikada bir tabloyu temizler.
6. **Bırakma:** `DELETE .../holds/{holdId}`, tutan ya da ADMIN; başkası için 404 (`INV-BUS-0012`).
7. **Zamanlanmış işler platformda:** `@EnableScheduling` bütün servislere `platform-starter`'dan gelir;
   `reservation.scheduling.enabled=false` kapatır. ArchUnit: `@Scheduled` metotlar yalnızca `adapter.in.scheduling`'de.
8. **Tek süre ayarı:** `inventory.seat-hold.ttl` → `inventory.hold.ttl`.
9. **Adlar:** kiralamanın zaman ızgarası "adım" (`incrementMinutes`), "slot" değil: slot, step-04.10'da koltuğun yerini
   alacak genel ad (rezervasyon bir slot tutar).
10. **Proje ilkeleri tek yerde:** [ADR-0000](../adr/0000-proje-ilkeleri-ve-indeks.md) bütün adımlara yayılan kararları (genel
    rezervasyon, slot, her özellik bütün projelerde, dil, adım = tag + ADR) ve ADR indeksini toplar; `arch/adr/README.md`
    oraya yönlendirir.

## Öğrenilecekler

* **Kısıt zamanı bilmez.** Dışlama kısıtının koşulu değişmez olmalı; "süresi geçmemişse" yazılamaz. Süresi geçen satır,
  silinene kadar aralığı kapatır. Çözüm: yazan işlem, yalnızca **kendi aralığıyla kesişen** süresi geçmiş tutmaları
  aynı işlemde siler. Zamanlanmış iş doğruluk için değil, tablo şişmesin diye var.
* **Silme sırası kilitlenmeyi önler.** İki istek aynı süresi geçmiş satırları farklı sırayla silmeye kalkarsa
  birbirini bekler; PostgreSQL birini `40P01` ile öldürür (500). `select id ... order by id for update` herkesin aynı
  sırayla kilitlemesini sağlar.
* **Zamanlanmış iş bir giriş adapter'ıdır.** Controller HTTP'yi, iş saati bir use case çağrısına çevirir. Her kopyada
  çalışır; bu yüzden use case aynı anda iki kez çalışsa da doğru olmalı (`delete where expires_at <= now`).
* **Adım takvimi düzenli tutar.** 30 dakikalık adımda her rezervasyon :00 ya da :30'da başlar; odayı kullanılamaz
  boşluklara bölen 14:07-15:53 gibi aralıklar olmaz. Adım günü tam böldüğünden hizalama her gün aynı.
* **Koşulu kaynağın alanları söyler.** Bölüm varsa etkinlik, kiralama koşulu varsa tutma. Ayrı "oda" türü yerine
  alanlar: stüdyo ikisini birden açar, ikisi aynı kısıtla birbirini dışlar.
* **Aynı kısa ad, tek şema.** springdoc şemayı sınıfın kısa adıyla adlandırır. Kaynağın kiralama ücreti için
  yazılan iç içe `PriceRequest`, etkinliğin `PriceRequest`'iyle aynı şemaya düştü: sözleşmede etkinlik fiyatından
  `section` alanı sessizce kayboldu. Derleme ve testler görmedi, oasdiff "istek alanı kaldırıldı" diye uyardı. Kayıt
  `MoneyRequest` oldu; yeni ArchUnit kuralı (`WEB_MODELS_HAVE_UNIQUE_NAMES`) bütün servislerde aynı adı yasaklar.
* **`MessageFormat` biçimleri.** `{0,number,#}` binlik ayırıcıyı kaldırırdı, ama hata kataloğu testi mesajları metin
  argümanla biçimlendirir ve sayı biçimi orada kırılır. Düz `{0}` kullanıldı (Türkçede 1440 → "1.440").

## Kendin dene

Servis (`V7` uygulanır):

```bash
cd inventory-service && ./gradlew bootRun
```

Token'lar ve 15 dakika hazırlık süreli, koltuksuz bir toplantı odası (30 dakikalık adım, 1-8 saat, saati 400 TRY):

```bash
token() { curl -s -d grant_type=password -d client_id=reservation-dev-cli -d username=$1 -d password=test \
  http://localhost:8180/realms/reservation/protocol/openid-connect/token | jq -r .access_token; }
ORHAN=$(token orhan); AYSE=$(token ayse); JOHN=$(token john)
API=http://localhost:8081/api/v1
ROOM=$(curl -s -H "Authorization: Bearer $ORHAN" -H 'Content-Type: application/json' $API/resources -d '{
  "name":"Toplantı odası","turnoverMinutes":15,
  "rental":{"hourlyPrice":{"amount":400,"currency":"TRY"},"incrementMinutes":30,"minMinutes":60,"maxMinutes":480}}' | jq -r .id)
```

Ayşe 14:00-16:00'ı tutar (800 TRY); John 15:00-17:00'ı (kesişiyor) ve 16:00-17:00'ı (hazırlık süresi bitmedi) ister,
16:30-17:30 olur:

```bash
DAY=$(date -u -d '+10 days' +%F)
hold() { curl -s -w ' %{http_code}\n' -H "Authorization: Bearer $1" -H 'Content-Type: application/json' \
  $API/resources/$ROOM/holds -d "{\"from\":\"${DAY}T$2:00Z\",\"to\":\"${DAY}T$3:00Z\"}"; }
hold $AYSE 14:00 16:00     # 201, price 800.00
hold $JOHN 15:00 17:00     # 409 INV-BUS-0013
hold $JOHN 16:00 17:00     # 409 INV-BUS-0013 (16:00-16:15 hazırlık)
hold $JOHN 16:30 17:30     # 201
hold $JOHN 18:10 19:10     # 400 INV-VAL-0029 (adıma hizalı değil)
```

Program (tutanın kim olduğu görünmez):

```bash
curl -s -H "Authorization: Bearer $AYSE" \
  "$API/resources/$ROOM/schedule?from=${DAY}T00:00:00Z&to=${DAY}T23:59:59Z" | jq '.entries[] | {kind, startsAt, occupiedUntil}'
```

Süresi geçen tutma aralığı kapatmaz. Ayşe'nin tutmasının süresini elle geçir, John aynı saati alır:

```bash
docker compose exec postgres psql -U postgres -d reservation -c "
  update inventory.resource_occupancy set expires_at = now() - interval '1 second'
  where resource_id = '$ROOM' and lower(booked) = '${DAY}T14:00:00Z'"
hold $JOHN 14:00 16:00     # 201: süresi geçen tutma aynı işlemde silindi
```

Koltuksuz odada etkinlik açılmaz (`INV-BUS-0015`):

```bash
curl -s -H "Authorization: Bearer $ORHAN" -H 'Content-Type: application/json' $API/events -d "{
  \"name\":\"Toplantı\",\"resourceId\":\"$ROOM\",\"startsAt\":\"${DAY}T20:00:00Z\",\"endsAt\":\"${DAY}T21:00:00Z\",
  \"prices\":[{\"section\":\"A\",\"amount\":100,\"currency\":\"TRY\"}]}" | jq '{errorCode, detail}'
```

Yük testi (servis açıkken, ayrı terminalde):

```bash
cd load-tests && ./gradlew gatlingRun --simulation com.reservation.loadtest.inventory.SameRangeHoldSimulation
```

### Kır ve gör

* **Yazarken silmeyi kaldır** (`JdbcResourceOccupancy.hold` içindeki `PURGE_OVERLAPPING`): `RangeHoldApiIT` süresi
  geçen tutmanın yerine yazamaz, 409 alır.
* **Silmedeki sırayı kaldır** (`order by id`): denendi, kilitlenme olmadı; aynı plan satırları zaten aynı sırayla
  kilitliyor. `order by` bunu plana bırakmayan bir güvence (ADR-0037, Doğrulama).
* **Zamanlanmış işi kapat** (`reservation.scheduling.enabled=false`): kural yine tutar, yalnızca süresi geçen satırlar
  tabloda kalır.
* **Aynı adlı iki web kaydı:** `MoneyRequest`'i yeniden `PriceRequest` yap; `WEB_MODELS_HAVE_UNIQUE_NAMES` build'i kırar.
* **ArchUnit:** `@Scheduled` metodu `adapter.in.web`'e taşı; `SCHEDULED_JOBS_ARE_INBOUND_ADAPTERS` build'i kırar.

Bu deneylerin sonuçları ve ölçümler: [ADR-0037, Doğrulama](../adr/0037-dogrudan-aralik-tutmasi.md#doğrulama).
