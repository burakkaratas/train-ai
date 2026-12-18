---
status: "proposed"
date: 2026-12-18
decision-makers: [proje ekibi]
---

# Zamanlanmış işler: Quartz, JDBC JobStore ile cluster; tablolar Flyway ile, servisin kendi şemasında

Önerildi; step-05.6'da uygulanıp ölçülünce kabul edilir.

## Bağlam ve Problem

Bugün zamanlanmış işler platformun `@EnableScheduling`'i ile her serviste açık (ADR-0037) ve **her kopyada** çalışır.
Tek iş `ExpiredHoldPurgeJob` (5 dakikada bir süresi geçen tutmaları siler): idempotent olduğu için üç kopyada üç kez
çalışması zararsız. ADR-0037 bunu bilerek seçti ve "tek kopyada çalışması gereken bir iş gelirse dağıtık kilit o gün
eklenir" dedi.

O gün geliyor:

* booking-service (step-05.4) rezervasyonu `PENDING_PAYMENT` açar; ödeme belli bir sürede gelmezse rezervasyon
  `EXPIRED` olmalı. Bu "her 5 dakikada bir tara" değil, **her rezervasyon için belli bir anda bir kez** çalışan bir iş.
* Servis yeniden başlarken (dağıtım, çökme) o an çalışacak iş kaybolmamalı; kaçırılan iş servis dönünce çalışmalı.
* Ödemenin bekleyen sonuçları (step-05.5) gibi işler aynı anda iki kopyada çalışmamalı.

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

## Önerilen Karar

**Quartz, cluster modunda**:

1. Platform, `DataSource` olan serviste Quartz'ı JDBC JobStore ile açar: `spring.quartz.job-store-type=jdbc`,
   `org.quartz.jobStore.isClustered=true`, `org.quartz.scheduler.instanceId=AUTO`, PostgreSQL delegesi, boyutu
   ayarlanan sınırlı bir thread havuzu. Gateway'de (veritabanı yok) açılmaz.
2. Quartz tabloları (`qrtz_*`) servisin kendi şemasında, Flyway göçüyle; `spring.quartz.jdbc.initialize-schema=never`.
   Göç Quartz'ın dağıttığı PostgreSQL betiğinden alınır, servise platformun bir Flyway konumuyla gelir.
3. İki tür iş:
   * **Tekrarlayan**: cron ya da aralık, cluster'da bir kopyada. `ExpiredHoldPurgeJob` buna taşınır.
   * **Tek seferlik, varlığa bağlı**: "rezervasyon X, şu anda" (`JobKey` rezervasyonun kimliği; aynı iş ikinci kez
     planlanmaz). Booking'in süre aşımı bununla.
4. İş sınıfı bir giriş adapter'ı (`adapter.in.scheduling`); bir giriş portunu çağırır. İşin kendisi yine idempotent:
   Quartz "en az bir kez" çalıştırır (kurtarma, `requestsRecovery`).
5. Misfire kuralı iş türüne göre açıkça yazılır (tek seferlikte "hemen çalıştır", tekrarlayanda "sonrakini bekle").
6. `@EnableScheduling` (ADR-0037) kalır: yalnızca kopya başına iş (yerel önbellek yenilemesi gibi) için.

### Neden

* *ShedLock* aynı anda iki kopyada çalışmayı önler ama tetik kalıcı değil: kopya o an kapalıysa iş o tur kaçar,
  "rezervasyon X'i 10:15'te düşür" gibi tek seferlik bir iş de yok. Booking'in ihtiyacı tam olarak bu.
* *db-scheduler* aynı ihtiyacı daha az tabloyla karşılar ve sade; Quartz ise Spring Boot'ta hazır yapılandırma,
  geniş belge ve öğretici değeri (cluster, misfire, JobStore kavramları) yüzünden seçildi. Fark ölçülerek
  doğrulanacak; db-scheduler'ın ölçütü daha iyi çıkarsa bu ADR değişir.
* *JobRunr* bir görev kuyruğu; ek panel ve lisans kararları getirir.
* *Kubernetes CronJob* tekrarlayan işe uyar, varlığa bağlı tek seferlik işe uymaz; yerelde de yok.

## Sonuçlar

* İyi: iş kopya sayısından bağımsız bir kez çalışır; tetik veritabanında, dağıtımda kaybolmaz.
* İyi: rezervasyon süre aşımı bir sorgu taraması değil, kendi anında çalışan bir iş.
* Kötü: her veritabanlı serviste 11 `qrtz_*` tablosu ve onların göçü.
* Kötü: Quartz düğümleri veritabanı satır kilidiyle eşgüdümlenir; çok sık tetikte bu kilit darboğaz olabilir
  (yük testinde ölçülecek).
* Kötü: saatleri kayan düğümler cluster'ı bozar (Quartz belgesi); konteyner ortamında saat eşitlemesi varsayılır.

## Doğrulama

step-05.6'da ölçülecek. Önerilen deneyler:

* Aynı veritabanında iki Spring bağlamı (iki düğüm): tekrarlayan iş her turda bir kez çalışır.
* Tek seferlik iş planlanır, düğüm durdurulur, öbür düğüm işi zamanında çalıştırır.
* Servis kapalıyken zamanı geçen iş servis açılınca misfire kuralıyla çalışır.
* Kır ve gör: `isClustered=false` → iki düğümde iş iki kez çalışır, test düşer.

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
  <https://www.quartz-scheduler.org/documentation/quartz-2.2.2/configuration/ConfigJDBCJobStoreClustering.html>
* ShedLock: <https://github.com/lukas-krecan/ShedLock>
* db-scheduler: <https://github.com/kagkarlsson/db-scheduler>
* JobRunr: <https://www.jobrunr.io/>
* Kubernetes CronJob: <https://kubernetes.io/docs/concepts/workloads/controllers/cron-jobs/>
* İlgili: ADR-0022 (servis başına şema), ADR-0023 (Flyway), ADR-0037 (zamanlanmış işler platformda, her kopyada).
