---
status: "accepted"
date: 2026-12-18
decision-makers: [proje ekibi]
---

# Zamanlanmış işler: Quartz, JDBC JobStore ile cluster; tablolar Flyway ile, servisin kendi şemasında

## Bağlam ve Problem

Bugün zamanlanmış işler platformun `@EnableScheduling`'i ile her serviste açık (ADR-0037) ve **her kopyada** çalışır.
Tek iş `ExpiredHoldPurgeJob` (5 dakikada bir süresi geçen tutmaları siler): idempotent olduğu için üç kopyada üç kez
çalışması zararsız. ADR-0037 bunu bilerek seçti ve "tek kopyada çalışması gereken bir iş gelirse dağıtık kilit o gün
eklenir" dedi.

O gün geldi:

* booking-service (step-05.4) rezervasyonu `PENDING_PAYMENT` açar; ödeme belli bir sürede gelmezse rezervasyon
  `EXPIRED` olmalı. Bu "her 5 dakikada bir tara" değil, **her rezervasyon için belli bir anda bir kez** çalışan bir iş.
* Servis yeniden başlarken (dağıtım, çökme) o an çalışacak iş kaybolmamalı; kaçırılan iş servis dönünce çalışmalı.
* step-05.5'in iki açığı (ADR-0047 "Kötü"): parası alınmış ama rezervasyona yazılamamış ödeme ve `PENDING` kalmış
  ödeme. İkisini de kapatan bir iş gerekiyor; aynı anda iki kopyada çalışmamalı.

## Karar Etkenleri

* Kopya sayısından bağımsız: iş bir kez çalışır, hangi kopyada olduğu önemli değil.
* Kalıcı tetik: "rezervasyon X'i 10:15'te düşür" süreç ölse de kaybolmaz; kaçırılan tetik (misfire) kuralla işlenir.
* Ek altyapı istemesin: her servisin zaten PostgreSQL şeması var (ADR-0022); gateway'in veritabanı yok, işi de yok.
* Platform kuralı: zamanlayıcı bütün veritabanlı servislere platformdan gelir; iş yine `adapter.in.scheduling`'de.
* Göçler Flyway'de (ADR-0023); uygulama tablo yaratmaz.

## Değerlendirilen Seçenekler

* **`@Scheduled` + ShedLock** (iş her kopyada tetiklenir, kilidi alan çalışır)
* **Quartz Scheduler, JDBC JobStore, `isClustered = true`** (Spring Boot'un `spring-boot-starter-quartz`'ı)
* **db-scheduler** (tek tablo, cluster'a uygun, kalıcı tek seferlik ve tekrarlayan görevler)
* **JobRunr** (görev kuyruğu, panel; bazı özellikler ücretli sürümde)
* **Kubernetes CronJob** (iş servisin dışında, ayrı bir pod)

## Karar

**Quartz, cluster modunda**, veritabanı olan dört serviste platformdan:

1. **Bağımlılık build-logic'ten** (`reservation.persistence`: `spring-boot-starter-quartz`). Gateway'de yok.
2. **Ayarlar platformdan** (`SchedulingDefaultsEnvironmentPostProcessor`, şema varsa, en düşük öncelikle):
   `job-store-type=jdbc`, `jdbc.initialize-schema=never`, zamanlayıcının adı şemanın adı, `instanceId=AUTO`,
   `isClustered=true`, `clusterCheckinInterval=7500`, `acquireTriggersWithinLock=true`, `PostgreSQLDelegate`,
   `misfireThreshold=60000`, 4 thread; kapanışta çalışan iş beklenir, açılışta servisin iş tanımları tablodakinin
   üstüne yazılır.
3. **Tablolar platformun göçüyle**: `V3__create_quartz_tables.sql`, Quartz 2.5.2'nin `tables_postgres.sql`'inden
   (yalnızca `DROP` ve `COMMIT` çıkarıldı). ADR-0026'nın ayrı geçmişiyle dört servise birden gelir.
4. **İki tür iş, iki misfire kuralı** (`ScheduledJobs`):
   * *Tekrarlayan*: kalıcı iş + `SimpleTrigger` her aralıkta, `@DisallowConcurrentExecution`; misfire'da **sonrakini
     bekle** (`NextWithRemainingCount`); kurtarma yok.
   * *Varlığa bağlı tek seferlik*: kalıcı, tetiksiz **tek** iş tanımı + her varlık için bir tetik. Tetiğin adı
     varlığın kimliği (`TriggerKey`), kimlik tetiğin verisinde de taşınır (kurtarma tetiğinin adı başkadır);
     misfire'da **hemen çalıştır** (`FireNow`); kurtarmalı (`requestsRecovery`).
5. **Yer**: iş sınıfı `adapter.in.scheduling`'de, bir giriş portunu çağırır (ArchUnit `QUARTZ_JOBS_ARE_INBOUND_ADAPTERS`).
   Tetiği kuran taraf giden bir adapter'dır (`adapter.out.scheduling`) ve işi sınıfıyla değil adıyla (`JobKey`) planlar:
   hexagonal kural adapter'ların birbirine bağlanmasını yasaklar.
6. **İşler**:
   * inventory `ExpiredHoldPurgeJob`: `@Scheduled`'dan Quartz'a, cluster'da tek kopyada.
   * platform `IdempotentRequestPurgeJob`: süresi geçen `idempotent_request` satırları, saatte bir, her serviste.
   * payment `StalePaymentJob`: bir dakikadan eski `PENDING` ödemenin sonucunu sağlayıcıya sorar (yeni port
     `PaymentProvider.lookup`); gördüyse `CAPTURED`/`DECLINED`, görmediyse `FAILED`.
   * booking `BookingExpiryJob`: rezervasyon açılırken tetik kurulur (tutmanın bitişi + `booking.expiry.grace`,
     varsayılan 1 dakika), ödeme gelince kaldırılır. Çalışınca: etkin ödeme yoksa `EXPIRED`; para alınmış ama
     yazılamamışsa satış tamamlanır (`CONFIRMED`) ya da satılamazsa para iade edilir (`FAILED`); ödeme sürüyorsa ya da
     bir servise ulaşılamazsa `booking.expiry.retry` sonra yeniden. payment'a `GET /payments?bookingId=` eklendi.
7. `@EnableScheduling` (ADR-0037) kalır: yalnızca kopya başına iş (yerel önbellek yenilemesi gibi) için.

Önerideki "`JobKey` rezervasyonun kimliği" yerine iş bir kez tanımlandı, tetik varlık başına: binlerce iş tanımı
yerine tek tanım, ve tetiği kuran giden adapter iş sınıfını tanımak zorunda kalmaz.

### Neden

* *ShedLock* aynı anda iki kopyada çalışmayı önler ama tetik kalıcı değil: kopya o an kapalıysa iş o tur kaçar,
  "rezervasyon X'i 10:15'te düşür" gibi tek seferlik bir iş de yok. Booking'in ihtiyacı tam olarak bu.
* *db-scheduler* aynı ihtiyacı tek tabloyla karşılar ve sade; Quartz ise Spring Boot'ta hazır yapılandırma
  (`spring.quartz.*`, iş fabrikası, veritabanı başlatma sırası), geniş belge ve öğretici değeri (cluster, misfire,
  kurtarma, JobStore) yüzünden seçildi.
* *JobRunr* bir görev kuyruğu; ek panel ve lisans kararları getirir.
* *Kubernetes CronJob* tekrarlayan işe uyar, varlığa bağlı tek seferlik işe uymaz; yerelde de yok.

## Sonuçlar

* İyi: iş kopya sayısından bağımsız bir kez çalışır; tetik veritabanında, dağıtımda kaybolmaz.
* İyi: rezervasyon süre aşımı bir sorgu taraması değil, kendi anında çalışan bir iş; step-05.5'in yarıda kalan
  ödemesi de onunla kapanır.
* İyi: Spring Framework 7'nin test bağlamı duraklatması (`spring.test.context.cache.pause`, varsayılan
  `ON_CONTEXT_SWITCH`) önbellekteki test bağlamlarının zamanlayıcısını durdurur; aynı veritabanını paylaşan test
  bağlamları birbirinin işini çalıştırmaz.
* Kötü: her veritabanlı serviste 11 `qrtz_*` tablosu.
* Kötü: Quartz düğümleri veritabanı satır kilidiyle eşgüdümlenir; boştaki bir düğüm bile düzenli sorgu atar
  (Doğrulama'da ölçüldü). Çok sık tetikte kilit darboğaz olabilir.
* Kötü: saatleri kayan düğümler cluster'ı bozar (Quartz belgesi); konteyner ortamında saat eşitlemesi varsayılır.
  Süre aşımı işi erken çalışırsa tetiği zamanına taşır.
* Kötü: ölen düğümün yarım işi en erken `clusterCheckinInterval` + 7,5 saniye sonra kurtarılır; Quartz "en az bir
  kez" çalıştırır, işler idempotent yazıldı.
* Kötü: bir düğüm zamanı yakın tetikleri önceden üstlenir (`acquireNextTriggers(now + idleWaitTime)`) ve zamanını
  bekler. Kapanırken bunları bırakır; öbür düğüm onları bir sonraki bakışında görür. Varsayılan `idleWaitTime` 30
  saniye olduğu için dağıtım anına denk gelen bir süre aşımı 30 saniyeye kadar gecikebilir. 1 dakikalık
  `booking.expiry.grace` yanında bu kabul edildi; daha sık bakış daha çok sorgu demek.
* Kötü: payment'ta takılı ödemenin `Idempotency-Key` satırı `IN_PROGRESS` kalır: aynı anahtarla gelen istek 24 saat
  409 alır. Rezervasyonu süre aşımı işi kapatır; müşteri durumu `GET /bookings/{id}` ile görür.
* Kötü: `StalePaymentJob` "sağlayıcı görmedi"yi bir dakika sonra `FAILED` sayar; bir istek sağlayıcıyı bir dakikadan
  uzun beklerse (zaman aşımları saniyeler) para alınmış ödeme `FAILED` yazılabilir.

## Doğrulama

Ölçüldü (2026-12-18, Spring Boot 4.2.0, Quartz 2.5.2, PostgreSQL ve Redis Testcontainers, Keycloak 26.8.2):

| Ne | Sonuç |
|---|---|
| platform-starter testleri | 177 birim + 84 IT (step-05.5: 169 + 84), hepsi geçti; `SchedulingDefaultsEnvironmentPostProcessorTest`, `ScheduledJobsTest`, `AbstractIdempotentRequestsIT`'ye temizlik testleri |
| `QuartzClusterIT` (dört serviste, iki düğüm) | her tur bir kez ve `qrtz_scheduler_state`'te iki düğüm; tetiği planlayan düğüm durunca öbürü çalıştırır; ölen düğümün yarım işi öbüründe yeniden çalışır, yaşayan düğümünkine dokunulmaz; misfire: tek seferlik açılışta hemen, tekrarlayanın kaçan turları atlanır |
| booking-service testleri | 84 birim + 96 IT (step-05.5: 68 + 85); `BookingServiceTest$Expire` 11 test, `BookingExpiryIT` 5 test |
| payment-service testleri | 68 birim + 88 IT (step-05.5: 59 + 78); `StalePaymentIT` 2 test, `PaymentApiIT`'ye listeleme |
| inventory, notification, gateway | 244 + 198, 28 + 68, 28 + 31 |
| PIT | booking 47/47 (satır 129/130); payment 23/23 (87/88); platform 53/55 (119/122); inventory 264/265 (hayatta kalan eskisi) |
| OpenAPI sözleşmesi | payment yalnızca ekleme (53 satır: `GET /payments?bookingId=`); öbürleri değişmedi |
| Uygulanmış göçler | değişmedi; platforma `V3__create_quartz_tables.sql`, payment'a `V2__payment_queries.sql`, booking'e `V3__booking_expired.sql` eklendi |
| Canlı deneme (yerel; inventory, payment, iki booking kopyası 8082 ve 8092; tutma 40 sn, pay 5 sn) | `qrtz_scheduler_state`'te iki kopya; iki rezervasyon için iki tetik (tutmanın bitişi + 5 sn); 8092'den ödenen `CONFIRMED`, tetiği kalktı; ödenmeyen süresi gelince `EXPIRED`; 8082'den açılan rezervasyondan sonra 8082 sert biçimde durduruldu: rezervasyonu 8092 zamanında `EXPIRED` yaptı, ölen kopyanın satırı silindi |
| Boştaki yük (canlı, iki booking kopyası, 61 sn) | booking'in `qrtz_*` tablolarında 42 tarama, 15 satır güncellemesi ("yaşıyorum", 7,5 sn'de bir); bütün veritabanında dört kopyayla 117 işlem |

Geliştirme sırasında bulunanlar:

| Sorun | Düzeltme |
|---|---|
| Testin ikinci düğümü `SpringApplicationBuilder.properties()` ile açılıyordu: bu kaynak en sondadır, platformun varsayılanları onu ezdi. Düğüm testin container'ı yerine yerel Postgres'e bağlandı, zamanlayıcının adı `payment` oldu (`qrtz_locks` yok) | düğümün ayarları en önce gelen kaynakta; düğüm açılınca zamanlayıcısının adı doğrulanır |
| payment'ın takılı ödeme sorgusu `updated_atfrom` oldu: text block'un ilk satırının başındaki boşluk düşer | sorgu tek bir string |
| "Öbür düğüm çalıştırır" testi yükte 6 sn geç kaldı: duran düğüm tetiği önceden üstlenmişti, kapanırken bıraktı, öbürü onu `idleWaitTime` (30 sn) sonunda gördü | test düğümlerinde `idleWaitTime` 1 sn; sınır Sonuçlar'a yazıldı |
| Kurtarma testi cluster kapalıyken de geçiyordu: cluster olmayan JobStore açılırken yaşayan düğümün çalışan işini "yarım" sanıp yeniden çalıştırdı | test ölümden önce yaşayan düğümün işinin kurtarılmadığını da doğrular |
| Kotlin Gradle eklentisinin build sonu istatistik servisi `~/.gradle/kotlin-profile`'daki ~132 bin dosyayı sıralarken derlemeler dakikalarca asılı kaldı | yerelde `-Pkotlin.internal.collectFUSMetrics=false`; projenin ayarı değil, makinenin klasörü |
| Üç derleme paralelken Keycloak test container'ı zamanında açılamadı (`/health/ready` zaman aşımı) | derlemeler sırayla çalıştırıldı; kod değişmedi |

Kır ve gör:

| Bozma | Sonuç |
|---|---|
| `isClustered=false` | `aRecurringJobRunsOncePerRound` (0 düğüm) ve `anotherNodeRecoversTheJobOfANodeThatDied` (yaşayan düğümün işi `recover_NON_CLUSTERED_…` ile ikinci kez çalıştı) düştü. Aynı turun iki kez çalıştığı görülmedi: tetik `WAITING`'den `ACQUIRED`'a koşullu güncellemeyle alınır |
| Tekrarlayan işte misfire `IgnoreMisfires` | `missedTriggersFollowTheirMisfireRules` düştü: kaçan turlar arka arkaya çalıştı |
| Rezervasyon açılırken tetik kurulmadı | `placingABookingSchedulesItsExpiry` ve `BookingExpiryIT`'nin dört testi düştü |
| Süre aşımında etkin ödeme yok sayıldı | `aCapturedButUnrecordedPaymentIsCompleted`, `aCapturedPaymentForALostHoldIsRefunded`, `anUnreachableInventoryIsRetriedLater` ve iki IT düştü |
| Süren ödemeyi bekleyen dal silindi | `aPaymentInProgressIsWaitedFor` düştü |

## Seçeneklerin Artı ve Eksileri

### `@Scheduled` + ShedLock

* İyi: en az değişiklik; bugünkü işler aynen kalır, tek bir kilit tablosu.
* Kötü: tetik kalıcı değil, kaçan tur kaçar; varlığa bağlı tek seferlik iş yok.

### Quartz, JDBC JobStore, cluster

* İyi: kalıcı tetikler, cluster, misfire kuralları, kurtarma; Spring Boot'ta hazır yapılandırma.
* Kötü: 11 tablo, ayrıntılı yapılandırma; satır kilidiyle eşgüdüm.

### db-scheduler

* İyi: tek tablo, sade API, cluster'a uygun; kalıcı tek seferlik ve tekrarlayan görevler.
* Kötü: Spring Boot'ta hazır değil (ayrı starter), daha küçük topluluk.

### JobRunr

* İyi: görev kuyruğu, yeniden deneme, panel.
* Kötü: ek kavram ve lisans; zamanlayıcıdan çok kuyruk.

### Kubernetes CronJob

* İyi: servis kodu yok; platformun işi.
* Kötü: varlığa bağlı iş yok; yerel ortamda yok; her iş ayrı bir pod başlatır.

## Daha Fazla Bilgi

* Spring Boot, Quartz: <https://docs.spring.io/spring-boot/reference/io/quartz.html>
* Quartz, JDBC JobStore ile cluster:
  <https://www.quartz-scheduler.org/documentation/quartz-2.3.0/configuration/ConfigJDBCJobStoreClustering.html>
* Quartz, misfire talimatları (`SimpleTrigger`):
  <https://www.quartz-scheduler.org/documentation/quartz-2.3.0/tutorials/tutorial-lesson-05.html>
* Spring Framework, test bağlamının duraklatılması:
  <https://docs.spring.io/spring-framework/reference/testing/testcontext-framework/ctx-management/caching.html>
* ShedLock: <https://github.com/lukas-krecan/ShedLock>
* db-scheduler: <https://github.com/kagkarlsson/db-scheduler>
* JobRunr: <https://www.jobrunr.io/>
* Kubernetes CronJob: <https://kubernetes.io/docs/concepts/workloads/controllers/cron-jobs/>
* İlgili: ADR-0022 (servis başına şema), ADR-0023 (Flyway), ADR-0026 (platformun göçleri), ADR-0037 (kopya başına
  işler), ADR-0046 (rezervasyon), ADR-0047 (ödeme).
* **Güncelleme (2026-12-21, [ADR-0068](0068-kesintisiz-dagitim-graceful-shutdown-canary.md)):** `wait-for-jobs-to-complete-on-shutdown`
  kapanış zincirinin bir parçası: Spring Boot'un graceful fazı (30 s) Quartz'ın çalışan işi bitirmesini de kapsar; daha uzun
  süren iş SIGKILL'e kalır ve `requestsRecovery` ile öbür kopyada yeniden çalışır.
* **Güncelleme (2026-12-22, [ADR-0074](0074-saga-koreografi.md)):** süre aşımı işi koreografinin emniyet ağı: sonucu gelmeyen `PAYING` rezervasyonu
  da kapatır (ödeme yoksa `EXPIRED`, alınmışsa satış HTTP ile, reddedilirse iade). Kayıp olayın penceresi outbox'la
  (step-10) kapanacak.
* **Güncelleme (2026-12-22, [ADR-0075](0075-transactional-outbox.md)):** platformun ikinci tekrarlayan işi
  `OutboxPurgeJob` (`outbox-purge`, saatte bir, `@DisallowConcurrentExecution`): saklama süresi (7 gün) dolan gönderilmiş
  outbox satırlarını 1000'erlik partilerle siler. Outbox'ın yayınlayıcısı Quartz işi değil (saniye altı gecikme,
  uyandırma); tek etkinliği advisory lock'la. Kayıp olay penceresi kapandı; emniyet ağı DLT'ye düşen olay için kalır.
* **Güncelleme (2026-12-25, [ADR-0092](0092-sure-asimi-tarama-isi.md)):** booking'in süre aşımı rezervasyon başına tek seferlik tetikten tekrarlayan bir
  taramaya geçti: tetiği kurmak ve silmek küme kilidini (`QRTZ_LOCKS`) her rezervasyonda alıyordu, step-11'in ölçümünde
  booking'in en pahalı sorgusuydu (#65). `booking.expiry.retry` kalktı, `interval` (10 s) ve `batch` (200) geldi.
  Tek seferlik tetik platformda duruyor; `ScheduledJobs`'un belgesi hangisinin ne zaman seçileceğini söylüyor.
* **Güncelleme (2026-12-26, #77):** daraltma: `BookingExpiryJob` ve `BookingCommands.expire(BookingId)` kalktı, V10 kalan
  `booking-expiry` tetiklerini ve iş tanımını siler (V6'nın deseni). Yukarıdaki 6. maddenin booking satırı tarihçedir;
  bugünkü iş `BookingExpiryScanJob` (ADR-0092).
