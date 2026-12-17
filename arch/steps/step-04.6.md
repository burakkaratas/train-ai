# step-04.6: Genel rezervasyon modeli (tasarım)

Karar: [ADR-0034](../adr/0034-genel-rezervasyon-modeli.md)

## Bu adımda ne yaptık?

Kod yazmadık; karar verdik. step-04.5'ten sonra iki soru geldi: "Salondaki film seansları çakışırsa?" ve "Bu yalnızca
sinema ve konser; otel odası, toplantı odası, yoga dersi ne olacak?" booking-service (step-05) yazılmadan önce
neyin rezerve edildiğine karar vermek gerekiyordu.

```text
arch/adr/0034-genel-rezervasyon-modeli.md   karar, seçenekler, PostgreSQL 18.7 denemeleri
arch/roadmap.md                             hedef mimari, step-04.6 ... step-04.9, sonraki adımlara etkisi
arch/services.md                            hedef servis sorumlulukları
arch/adr/0005, 0014, 0031, 0032, 0033       ADR-0034'e işaret eden güncelleme notu
```

1. **Üç ayırma türü.** Rezervasyonun konusu çok çeşitli (koltuk, oda, ders); ama "aynı şey iki kişiye verilmez"
   kuralı yalnızca üç biçimde gelir:

   | Tür | Müşteri ne alır? | Kural | Örnek |
   |---|---|---|---|
   | Birim | Adı olan bir birim | Birime bir etkin ayırma | Koltuk A-3-12 |
   | Adet | Havuzdan N tane | Toplam ≤ kapasite | Yoga dersinde 2 yer |
   | Zaman aralığı | Kaynağı `[başlangıç, bitiş)` için | Aralıklar kesişmez | Oda 12-15 Mart |

2. **Film programı bir özellik değil, bir kuralın sonucu.** Seans salonu bir aralık için kullanır; salonda aralıklar
   kesişmez. Seansın içinde koltuklar birim türüyle satılır.
3. **Tek envanter servisi.** event-service inventory-service olur. Tür başına ayrı servis, film seansı gibi iki türe
   birden dokunan bir komut için dağıtık işlem isterdi.
4. **Zaman aralığı veritabanında korunur:** PostgreSQL `EXCLUDE USING gist`, `WHERE` ile (iptal edilen kısıta girmez).
   Redis yok: kesişme tek bir anahtar komutuyla denetlenemez.
5. **Adlar genelleşir, ayrı adımda (step-04.7):** `reservation`, `inventory-service`, `PROVIDER`, `INV-`. ADR'ler ve
   `arch/` belgeleri de yeni adlarla düzeltilir; adım rehberleri kendi tag'lerinde kalır.

## Öğrenilecekler

* **Rezervasyonun konusu ile çakışma kuralı ayrı şeylerdir.** schema.org onlarca rezervasyon türü sayar (etkinlik,
  konaklama, restoran, uçuş, ...). Veri modelini konuya göre değil, çakışma kuralına göre kurmak üç türde bitirir.
* **Yarı açık aralık `[başlangıç, bitiş)`.** 14:00-15:00 ile 15:00-16:00 kesişmez; arka arkaya iki seans ya da çıkış ve
  giriş aynı saatte olabilir. iCalendar'da `DTEND` de dahil değildir; PostgreSQL `tstzrange`'in varsayılanı `[)`'dir.
* **Exclusion constraint.** `UNIQUE`, "iki satır eşit olamaz" der. `EXCLUDE`, "iki satır bu operatörlerle birlikte
  doğru olamaz" der: `resource_id WITH =, period WITH &&` = aynı kaynakta kesişen iki aralık olamaz. Aynı anda gelen iki
  işlemin ikincisi beklenir ve reddedilir; uygulamada `SELECT` sonra `INSERT` bunu yapamaz.
* **Kısıtın koşulu değişmez olmalı.** `WHERE (expires_at > now())` reddedilir: `now()` her an başka bir değer döner,
  indeks bir kez yazılır. Süresi geçen tutmayı uygulama silmeli (ADR-0036).
* **Yeni olan her zaman uygun olan değil.** PostgreSQL 18'in `WITHOUT OVERLAPS`'ı daha okunur, ama koşul almıyor:
  iptal edilen etkinliğin aralığı kapalı kalır.
* **Tasarım adımı da doğrulanır.** ADR'deki veritabanı iddiaları geçici bir şemada denendi; biri (koşul) planı değiştirdi.

## Kendin dene

ADR'deki denemeleri tekrarla. Compose'un PostgreSQL'i açık olmalı (`docker compose up -d --wait postgres`).

```bash
docker compose exec -T postgres psql -U postgres <<'SQL'
create schema demo;
set search_path = demo;
create extension btree_gist schema demo;

create table booking (
  resource_id uuid,
  period tstzrange,
  status text,
  exclude using gist (resource_id with =, period with &&) where (status <> 'CANCELLED')
);

insert into booking values ('00000000-0000-0000-0000-000000000001', '[2026-12-17 14:00, 2026-12-17 15:00)', 'PUBLISHED');
insert into booking values ('00000000-0000-0000-0000-000000000001', '[2026-12-17 15:00, 2026-12-17 16:00)', 'PUBLISHED');
insert into booking values ('00000000-0000-0000-0000-000000000001', '[2026-12-17 14:30, 2026-12-17 15:30)', 'PUBLISHED');
insert into booking values ('00000000-0000-0000-0000-000000000001', '[2026-12-17 14:30, 2026-12-17 15:30)', 'CANCELLED');

reset search_path;
drop schema demo cascade;
SQL
```

Beklenen: ikinci satır kabul (bitişik), üçüncüsü `conflicting key value violates exclusion constraint`, dördüncüsü kabul
(iptal edilen kısıta girmez).

Aynı anda gelen iki işlem: iki ayrı `psql` aç. Birinde `begin;` ve 14:30-15:30 aralığını ekle, işlemi açık bırak.
Öbüründe 15:00-15:30 aralığını ekle: bekler. İlkinde `commit;` yazınca ikincisi kısıt hatası alır; `rollback;` yazarsan
ikincisi başarılı olur.

## Alıştırmalar

1. `WHERE` koşulunu kaldır ve `CANCELLED` satırı yeniden dene. Ne oldu? İptal edilen bir seansın salonu neden
   yeniden kullanılabilmeli?
2. Aynı tabloyu `unique (resource_id, period without overlaps)` ile kur. Aralık kesişmesini yakalıyor mu? `where`
   eklemeyi dene.
3. Sinema salonunda iki seans arasında 20 dakika temizlik gerekiyor. Bunu kısıtı değiştirmeden nasıl modellersin?
   (İpucu: kısıta giren aralık seansın kendisi olmak zorunda değil.)
4. Otel odası "gece" ile satılır: giriş 14:00, çıkış 11:00, kaynağın saat diliminde. 12-15 Mart üç gecesi hangi
   `tstzrange` olur? Yaz saatine geçilen gece ne değişir?
5. Bir konser salonunda tribün numaralı, saha ayakta. Aynı etkinlikte iki tür birlikte satılırsa booking-service tek
   tutmadan rezervasyon kuralıyla ne yapar? Sepet neden bu planın dışında?
