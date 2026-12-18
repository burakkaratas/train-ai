# step-05.6: Zamanlanmış işler, Quartz cluster

Karar: [ADR-0044](../adr/0044-zamanlanmis-isler-quartz-cluster.md) · Kopya başına işler: [ADR-0037](../adr/0037-dogrudan-aralik-tutmasi.md) ·
Rezervasyon: [ADR-0046](../adr/0046-rezervasyon.md) · Ödeme: [ADR-0047](../adr/0047-odeme-ve-idempotency-key.md)

## Bu adımda ne yaptık?

Zamanlanmış işler artık kopya sayısından bağımsız **bir kez** çalışıyor ve tetikleri veritabanında duruyor. Servisin
bütün kopyaları aynı `qrtz_*` tablolarıyla tek bir zamanlayıcı gibi davranır (Quartz cluster). Bununla dört iş
geldi. En önemlisi rezervasyonun süre aşımı: ödeme gelmeyen rezervasyon tutmanın bitişinde kendiliğinden kapanır.

```text
infra/build-logic/.../reservation.persistence.gradle.kts              spring-boot-starter-quartz
platform-starter/.../scheduling/SchedulingDefaultsEnvironmentPostProcessor  cluster, JDBC JobStore, 4 thread
platform-starter/.../scheduling/ScheduledJobs.java                    iki iş türü, iki misfire kuralı
platform-starter/.../persistence/migration/V3__create_quartz_tables.sql  Quartz'ın PostgreSQL betiği
platform-starter/.../idempotency/IdempotentRequestPurgeJob.java       platformun işi: eski anahtarlar
platform-starter/src/testFixtures/.../AbstractQuartzClusterIT.java    iki düğüm: tek çalışma, devir, kurtarma, misfire
infra/architecture-rules/...                                          QUARTZ_JOBS_ARE_INBOUND_ADAPTERS
inventory-service/.../adapter/in/scheduling/ExpiredHoldPurgeJob.java  @Scheduled'dan Quartz'a
payment-service/.../adapter/in/scheduling/StalePaymentJob.java        PENDING kalmış ödemeyi sağlayıcıya sorar
payment-service/.../adapter/in/web/PaymentController.java             GET /payments?bookingId=
booking-service/.../adapter/out/scheduling/QuartzBookingExpiries.java rezervasyon başına bir tetik
booking-service/.../adapter/in/scheduling/BookingExpiryJob.java       tetik çalışınca: expire
booking-service/.../application/service/BookingService.java           expire: EXPIRED, satışı tamamla ya da iade
booking-service/src/main/resources/db/migration/V3__booking_expired.sql  EXPIRED yazılır
```

1. **Quartz her veritabanlı serviste.** build-logic bağımlılığı getirir, platform ayarlarını verir: JDBC JobStore,
   `isClustered=true`, kopyanın adı `AUTO`, zamanlayıcının adı şemanın adı, 4 thread. Tabloları platformun Flyway göçü
   açar; Quartz kendisi tablo açmaz. Servis hiçbir şey yazmaz.
2. **İki tür iş.** `ScheduledJobs.recurringJob` + `every`: tekrarlayan, her turda tek kopyada; servis kapalıyken kaçan
   turlar arka arkaya çalışmaz. `ScheduledJobs.onDemandJob` + `once`: tek tanım, varlık başına bir tetik; kaçırılan
   tetik açılışta hemen çalışır, ölen kopyanın yarım işi öbür kopyada yeniden çalışır.
3. **Rezervasyonun süre aşımı.** Rezervasyon açılırken tetik kurulur (tutmanın bitişi + 1 dakika pay), ödeme gelince
   kaldırılır. Tetik çalışınca booking payment'a rezervasyonun etkin ödemesini sorar:
   * yoksa `EXPIRED`;
   * para alınmış ama rezervasyona yazılamamışsa (step-05.5'in açığı) satışı tamamlar: `CONFIRMED`, satılamazsa iade
     ve `FAILED`;
   * ödeme sürüyorsa ya da bir servise ulaşılamazsa bir dakika sonra yeniden.
4. **Takılı ödeme.** payment'ta bir dakikadan eski `PENDING` ödemenin sonucu sağlayıcıya sorulur: gördüyse sonucu,
   görmediyse `FAILED`.
5. **Temizlik işleri.** inventory'nin süresi geçen tutma temizliği artık tek kopyada. Platform, süresi geçen
   `idempotent_request` satırlarını saatte bir siler.

## Öğrenilecekler

* **Tetik bir veri satırıdır.** "Rezervasyon X'i 10:15'te kapat" bellekte bir zamanlayıcı değil, `qrtz_triggers`'ta
  bir satır. Süreç ölse de dağıtım olsa da kaybolmaz.
* **Cluster bir kilit ve bir yoklama.** Kopyalar tetiği `qrtz_locks` satır kilidiyle sırayla alır. Her kopya
  `qrtz_scheduler_state`'e "yaşıyorum" yazar; yazmayan kopyanın yarım işini öbürü üstlenir.
* **Misfire, işin anlamına göre.** Kaçan temizlik turunu tekrarlamak anlamsızdır, sonrakini beklemek yeter. Kaçan süre
  aşımını beklemek ise işi hiç yapmamaktır, hemen çalışır.
* **"En az bir kez".** Kurtarma işi ikinci kez çalıştırabilir. İş idempotent yazılır: kapanmış rezervasyona dokunmaz,
  satış onayı ve iade tekrarlanabilir.
* **Önce tetik, sonra kayıt.** Kayıt yazılamazsa tetik boşa çalışır ve hiçbir şey bulmaz. Tersi, hiç kapanmayan bir
  rezervasyon bırakabilirdi.
* **Telafi işi.** Yarıda kalan bir ödeme isteğinin kalanını bir zamanlanmış iş tamamlar. Olaylı saga gelene kadar
  (step-09–11) tutarlılığı bu sağlar.
* **Hexagonal sınır.** Tetiği kuran giden adapter iş sınıfını tanımaz, işi adıyla planlar. İş sınıfı gelen adapter'da
  durur ve giriş portunu çağırır.

## Kendin dene

Süreleri kısaltarak inventory, payment ve booking'i iki kopya açın. Tutma 40 saniye, süre aşımı payı 5 saniye
olsun:

```bash
(cd inventory-service && INVENTORY_HOLD_TTL=40s ./gradlew bootRun)
(cd payment-service && ./gradlew bootRun)
cd booking-service && ./gradlew bootJar
BOOKING_EXPIRY_GRACE=5s java -jar build/libs/booking-service-0.0.1-SNAPSHOT.jar --spring.profiles.active=local
BOOKING_EXPIRY_GRACE=5s java -jar build/libs/booking-service-0.0.1-SNAPSHOT.jar --spring.profiles.active=local \
  --server.port=8092
```

İki kopya aynı zamanlayıcının üyesi:

```sql
select instance_name, checkin_interval from booking.qrtz_scheduler_state;   -- iki satır
```

step-05.4'teki gibi Ayşe iki tutma yapıp iki rezervasyon açsın (`B1`, `B2`). Her biri için bir tetik kurulur,
zamanı tutmanın bitişi + 5 saniyedir:

```sql
select trigger_name, job_name, to_timestamp(next_fire_time / 1000.0), trigger_state
from booking.qrtz_triggers where trigger_group = 'booking-expiry';
```

`B2`'yi **öbür kopyadan** (8092) ödeyin; tetiği kalkar. `B1`'i ödemeyin. Bir dakika içinde:

```sql
select id, status, payment_id from booking.booking order by created_at desc limit 2;
-- B1 EXPIRED (ödeme yok), B2 CONFIRMED
```

Devir: 8082'den bir rezervasyon daha açın ve 8082'yi sert biçimde durdurun (görev yöneticisinden ya da
`kill -9`). Süresi gelince rezervasyonu 8092 kapatır. `qrtz_scheduler_state`'te tek satır kalır, ölen kopyanınki
silinir.

Boştaki iki kopyanın Quartz yükü (yerelde, 61 saniye ölçüldü): booking'in `qrtz_*` tablolarında 42 tarama ve 15 satır
güncellemesi. Güncellemeler kopyaların 7,5 saniyede bir yazdığı "yaşıyorum"dur:

```sql
select sum(seq_scan) + sum(coalesce(idx_scan, 0)), sum(n_tup_upd)
from pg_stat_user_tables where schemaname = 'booking' and relname like 'qrtz%';
```

## Kır ve gör

Kodu bozup testin düştüğünü gör, sonra geri al:

| Bozma | Düşen test |
|---|---|
| `SchedulingDefaultsEnvironmentPostProcessor`: `isClustered` `false` | `QuartzClusterIT.aRecurringJobRunsOncePerRound` (`qrtz_scheduler_state` boş: 0 düğüm) ve `anotherNodeRecoversTheJobOfANodeThatDied`: yeni açılan düğüm, **yaşayan** düğümün çalışan işini "yarım kalmış" sanıp ikinci kez çalıştırdı (`recover_NON_CLUSTERED_...`) |
| `ScheduledJobs.every`: misfire `IgnoreMisfires` | `missedTriggersFollowTheirMisfireRules`: kapalıyken kaçan turlar açılışta arka arkaya çalıştı |
| `BookingService.place`: `expiries.schedule(...)` silindi | `BookingServiceTest$Expire.placingABookingSchedulesItsExpiry` ve `BookingExpiryIT`'nin dört testi: tetik yok, rezervasyon hiç kapanmıyor |
| `expire`: etkin ödeme yok sayıldı (her zaman `booking.expired()`) | `aCapturedButUnrecordedPaymentIsCompleted`, `aCapturedPaymentForALostHoldIsRefunded`, `anUnreachableInventoryIsRetriedLater` ve iki IT: parası alınmış rezervasyon `EXPIRED` yazılıyor |
| `expire`: süren ödemeyi bekleyen dal silindi | `aPaymentInProgressIsWaitedFor`: sonucu belli olmayan ödeme satış sayıldı |

Cluster kapalıyken aynı turun iki kez çalıştığı **görülmedi**. Kopyalar arasında kilit yok (`SimpleSemaphore` yalnızca
JVM içinde), ama tetiği alan güncelleme koşullu (`WAITING`'den `ACQUIRED`'a). Satırı önce değiştiren alır, öbürü bir
sonrakine geçer. Cluster'ın asıl kazancı "yaşıyorum" kaydı ve onunla gelen doğru kurtarma.

`&& false` ile dalı kapatmayı denerseniz Error Prone derlemeyi durdurur (`ComplexBooleanConstant`); dalı silin.
