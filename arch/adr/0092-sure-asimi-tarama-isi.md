---
status: "accepted"
date: 2026-12-25
decision-makers: [proje ekibi]
---

# Rezervasyonun süre aşımı tekrarlayan bir taramayla: rezervasyon başına Quartz tetiği ve küme kilidi kalkar

## Bağlam ve Problem

ADR-0044 booking'in süre aşımını rezervasyon başına tek seferlik bir Quartz tetiğiyle kurdu: rezervasyon açılınca
tetik yazılır, kapanınca silinir, süresi dolan `PAYING` için yeniden kurulur. Quartz'ın JDBC deposu her kurma ve
silmede küme kilidini alır (`SELECT * FROM QRTZ_LOCKS ... FOR UPDATE`, `TRIGGER_ACCESS` satırı). Bütün kopyaların bütün
rezervasyonları aynı satırda sıraya girer.

step-11'in ölçümünde (ADR-0076, kind, saniyede 15 rezervasyon, iki booking kopyası) bu sorgu booking'in en pahalısıydı:
54 bin çağrı, ortalama 20 ms, toplam 1108 s. Yük altında havuz tükendi, istemcinin sorguları zinciri uzattı (#65).

Soru: süresi dolan rezervasyon küme kilidi rezervasyonun yolunda olmadan nasıl kapanır?

## Karar Etkenleri

* Rezervasyonu açan ve kapatan istek Quartz'a dokunmaz; kilit rezervasyon sayısıyla büyümez.
* Kural aynı kalır: tutmanın bitişinden `grace` sonra, ödeme bekleyen rezervasyon `EXPIRED`; `PAYING` saga'nın
  (ADR-0076).
* Servis kapalıyken dolan süreler açılınca kapanır (ADR-0044'ün "kaçırma" kuralı).
* Geçiş kesintisiz: eski ve yeni kopyalar bir süre birlikte çalışır (ADR-0068).
* Var olan araç: inventory süresi geçen tutmaları zaten tekrarlayan bir taramayla siliyor (ADR-0037, ADR-0044).

## Değerlendirilen Seçenekler

* Tekrarlayan tarama işi, kısmi indeksle (seçilen).
* Tetik yazmasını işlemin dışına almak.
* Quartz'ın kilidini değiştirmek (`RAMJobStore` ya da kilitsiz JobStore).
* Sorgulayan istemciye `Retry-After` vermek.

Soru kullanıcıya sorulmadı, önerilen seçildi (2026-12-25).

## Karar

Seçilen seçenek: "Tekrarlayan tarama işi, kısmi indeksle". Gerekçe: kilit turda bir kez alınır, rezervasyon sayısından
bağımsız; kural tek bir sorguda, inventory'nin deseniyle aynı.

### Tarama

* `BookingExpiryScanJob`: `ScheduledJobs.recurringJob` ve `every(booking.expiry.interval)` (10 s), cluster'da tek
  kopyada (`@DisallowConcurrentExecution`), kurtarmasız: yarım kalan turu sonraki yapar.
* Use case `BookingCommands.expireDue()`: `findDue(now − grace, batch)` ödeme bekleyen ve bitişi geçmiş rezervasyonları
  bitiş sırasıyla okur, her birini kendi işleminde `EXPIRED` yapar (olay outbox'a, ADR-0075). Sayfa (`batch`, 200) dolu
  geldikçe sonraki okunur; bir sayfada hiçbiri kapanmazsa (hepsini aynı anda başka bir istek yazdı) tur biter.
* `PAYING` sorguya girmez: sonucu saga yazar. Saga parayı alamazsa rezervasyon yeniden ödeme bekler, sonraki tur kapatır.
  ADR-0044'ün `retry` ayarı kalkar.
* Rezervasyon bitiş + `grace` ile bitiş + `grace` + `interval` arasında kapanır. Tek seferlik tetik bitişte kapatırdı;
  10 s gecikme ödeme süresine eklenir, müşteri için bir fark yok (tutma zaten `grace` kadar uzun).

### Kısmi indeks (V9)

`booking_expiry_due_idx on booking (expires_at) where status = 'PENDING_PAYMENT'`. Rezervasyonların çoğu kısa sürede
kapanır: indeks tabloyla büyümez. Bölünmüş tabloda (ADR-0052) her partition'a iner; plan `Merge Append` ve partition
başına `Index Scan`, sıralama ve tablo taraması yok (`BookingQueryPlanIT`).

Göç kilitsiz ve bir Java göçü (`ExpiryDueIndexMigration`, Spring bean'i, işlem dışında): bölünmüş tabloda
`CREATE INDEX CONCURRENTLY` yok, düz `CREATE INDEX` her partition'da indeks bitene kadar yazmayı durdurur (ArchUnit
`migrationsBuildIndexesWithoutLocking`). Üç adım: üst tabloda `ON ONLY` (geçersiz başlar), her partition'da
`CONCURRENTLY`, sonra `ATTACH PARTITION`; son partition bağlanınca üstteki geçerli olur. Partition adları aya göre ve
`CONCURRENTLY` PL/pgSQL bloğunda çalışamaz: liste SQL göçünde okunamaz. Yarıda kalan geçersiz indeks yeniden çalışmada
silinip kurulur. Sonradan açılan partition indeksi `ATTACH` sırasında alır. İlk sürüm düz `CREATE INDEX`'li bir SQL
dosyasıydı (5149355); CI'ın mimari testi düşürdü, hiçbir kalıcı ortamda uygulanmadan (CI'ın boş veritabanları, yerel
compose onarıldı) aynı sürüm numarasıyla bu göçe çevrildi. Platformun ikinci Flyway'i servisin yapılandırmasını
kopyalıyordu, Java göçleri dahil: `PlatformMigrations` artık onları almaz (yoksa V9 platformun geçmişine de yazılıyordu,
kır ve gör).

### Geçiş: genişlet, daralt

* Bu sürüm (genişlet): yeni kopya tetik kurmaz, tarar. Önceki sürümün işi (`booking-expiry`, `BookingExpiryJob`) ve
  `BookingCommands.expire(BookingId)` kalır: kalan tetikler ve geçiş sırasında eski kopyaların kurduğu tetikler
  çalışır, rezervasyonu aynı kuralla kapatır. İş tanımı silinseydi eski kopyalar tetik kuramaz, rezervasyon açamazdı.
* Sonraki sürüm (daralt, #77, 2026-12-26): `V10__booking_expiry_triggers_removed.sql` kalan tetikleri
  (`booking-expiry` grubu) ve iş tanımını siler (V6'nın deseni; taramanın `recurring` grubuna dokunmaz),
  `BookingExpiryJob`, bean'i ve `BookingCommands.expire(BookingId)` kalkar. Göç `DataMigrationIT`'te var olan satırlarla
  sınanır (Quartz tabloları platformun V3'ündeki tanımla testin içinde açılır: platformun göçleri servisinkilerden
  sonra çalışır, boş veritabanında V10 boşa geçer). Kalan tetiğin rezervasyonu kaybolmaz: tarama onu zaten kapatır.

### Platform

`ScheduledJobs`'un belgesine "Hangisi" bölümü: tek seferlik tetik her kurulup silinişte küme kilidini alır; sık açılıp
kapanan varlıkta (her rezervasyon) tarama seçilir. Bugün tek seferlik tetik kullanan başka servis yok.

### kind'da bellek (#65'in ikinci parçası)

Yük altında 16 GB'lık VM'de 12 JVM yaklaşık 7,3 GB, LGTM 3 GiB sınırına kadar tutuyordu; boş bellek bitince
PostgreSQL ve Keycloak-db'nin yoklamaları zaman aşımına düşüyordu. LGTM'in sınırını düşürmek onu yalnızca daha erken
OOMKilled yapar. Karar: yük ölçümünün belleği belgelenir (`infra/k8s/README.md`, Bellek), ölçümden önce LGTM yeniden
başlatılır ya da `-var environment=dev`. Tetiklerin kalkması yük altındaki veritabanı işini de azaltır (aşağıda).

### Sonuçlar

* İyi: rezervasyon açan, ödeyen, kapatan istek Quartz'a yazmaz; küme kilidi turda bir kez.
* İyi: `qrtz_triggers` rezervasyon sayısıyla büyümez; tek tetik.
* İyi: kural tek sorguda ve tek use case'te; tetiğin "erken çalıştı, yeniden kur" dalı kalktı.
* Kötü: rezervasyon en çok `interval` (10 s) geç kapanır.
* Kötü: tarama tek kopyada; çok büyük birikimde bir tur uzar. Sayfalı ve indeksli: 200'lük sayfa birkaç milisaniye.
* Kötü: geçiş iki sürüm sürer; eski iş ve use case #77'ye kadar durdu (2026-12-26'da kalktı).

### AWS'de

* Aynı Quartz cluster'ı Aurora PostgreSQL'de; kısmi indeks ve sorgu aynı.
* Alternatif: EventBridge Scheduler'da rezervasyon başına tek seferlik zamanlama (kilit yok, hesap başına milyonlarca
  zamanlama). Yine de rezervasyonun yoluna bir ağ çağrısı ekler; tarama daha basit kalır.

### Doğrulama

* Yerel compose, saniyede 15 rezervasyon akışı 120 s, gateway üzerinden (`BookingFlowSimulation`, 2040 rezervasyon),
  booking tek kopya, `pg_stat_statements` her koşudan önce sıfırlandı:

  | | Önce (rezervasyon başına tetik) | Sonra (tarama), iki koşu |
  |---|---|---|
  | `QRTZ_LOCKS ... FOR UPDATE` | 8119 çağrı, 1799 ms (booking'in en pahalı sorgusu) | 72 / 64 çağrı, 12 / 77 ms |
  | Quartz'ın tetik yazma ve silmesi | `DELETE` 2040 (649 ms), `INSERT` 2040 (431 ms) | yok |
  | `booking-expiry` tetikleri | rezervasyon başına bir | 0 |
  | Rezervasyon isteği p95 | 122 ms | 26 / 109 ms |
  | Hata | 0 | 0 / 0 |

  Gecikme farkı tek kopyada gürültünün içinde (yeni imajın iki koşusu 26 ve 109 ms). Kilit çekişmesi kopya sayısıyla
  büyür; ölçülen, kilidin istek yolundan çıktığı.
* booking birim testleri 78/78 (`BookingServiceTest`'in süre aşımı bölümü taramaya göre: bekleme payı, aynı anda yazan,
  kapanmış, `PAYING`, yeniden açılan, sayfa sayfa beş rezervasyon, kalan tetik, erken tetik; `BookingExpiryJobTest`).
* `BookingExpiryIT` 6/6: taramanın tek tekrarlayan tetiği (500 ms), rezervasyon açılınca tetik yok, ödenmeyen kendiliğinden
  `EXPIRED`, ödenen `CONFIRMED` kalır, `PAYING` saga'yı bekler ve yeniden açılınca kapanır, önceki sürümün iş tanımı duruyor.
* `BookingQueryPlanIT` 6/6: tarama kısmi indeksten, `Merge Append`, sıralama ve tablo taraması yok; indeks üstte
  geçerli ve her partition'da bağlı (gelecek aylar dahil), göç yeniden çalışabilir, V9 yalnızca servisin geçmişinde
  (`JDBC`), platformunkinde yok. Kır ve gör: `PlatformMigrations`'tan `.javaMigrations()` çıkınca test düşer
  (platformun geçmişinde 1 satır).
* booking'in bütün testleri (birim, mimari, entegrasyon): 303, hata yok.
* Göç V9 compose'da, var olan veritabanında: SQL'li ilk sürümün satırı ve indeksi silinip yeni imaj açıldı; Java göçü
  dört partition'da (2026-12 ile 2027-03, toplam 6965 rezervasyon) `CONCURRENTLY` kurdu ve bağladı, üstteki indeks
  geçerli, `flyway_schema_history`'de `9 | JDBC`, platformun geçmişinde yok.
* OpenAPI değişmedi (oasdiff boş); uygulanmış göçlere dokunulmadı.

## Seçeneklerin Artı ve Eksileri

### Tekrarlayan tarama, kısmi indeks (seçilen)

* İyi, çünkü kilit istek yolundan çıkar ve turda bir kez alınır.
* İyi, çünkü inventory'nin deseni; kural bir SQL sorgusunda.
* Kötü, çünkü kapanış `interval` kadar gecikir.

### Tetik yazmasını işlemin dışına almak

* İyi, çünkü kilit uygulamanın işlemi boyunca tutulmaz, daha kısa sürer.
* Kötü, çünkü kilit yine her rezervasyonda iki kez alınır; çekişme kopya sayısıyla büyümeye devam eder.

### Quartz'ın kilidini değiştirmek

* İyi, çünkü kod değişmez.
* Kötü, çünkü `RAMJobStore` cluster'sız ve kalıcı değil (ADR-0044'ün gerekçesi); kilitsiz bir JDBC deposu Quartz'ta yok.

### Sorgulayan istemciye `Retry-After`

* İyi, çünkü yük altında istemcinin sorgusu azalır, zincir kısalır.
* Kötü, çünkü nedeni değil belirtiyi hafifletir; kilit yine her rezervasyonda.

## Ek Bilgiler

* [Quartz: JDBC JobStore ve kilitler](https://www.quartz-scheduler.org/documentation/quartz-2.3.0/configuration/ConfigJobStoreTX.html)
* [PostgreSQL: kısmi indeksler](https://www.postgresql.org/docs/current/indexes-partial.html)
* [PostgreSQL: bölünmüş tablolarda indeks](https://www.postgresql.org/docs/current/ddl-partitioning.html)
* [ADR-0044](0044-zamanlanmis-isler-quartz-cluster.md): zamanlanmış işler, Quartz. [ADR-0076](0076-saga-orkestrasyon.md): ölçüm.
  [ADR-0037](0037-dogrudan-aralik-tutmasi.md): inventory'nin taraması. [ADR-0068](0068-kesintisiz-dagitim-graceful-shutdown-canary.md):
  kesintisiz dağıtım.
* Issue: #65; daraltma #77.
