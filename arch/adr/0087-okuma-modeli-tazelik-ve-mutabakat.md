---
status: "accepted"
date: 2026-12-24
decision-makers: [proje ekibi]
---

# Okuma modelinin tazeliği ve günlük mutabakatı: yazma anında gecikme histogramı ve tüketici grubunun Kafka geriliği; reporting'de bellek içi Quartz ve Redis kilidiyle günde tek mutabakat, booking ve payment'ın SERVICE uç noktalarıyla; uyuşmazlık metrik, WARN ve alarm

## Bağlam ve Problem

Okuma modeli (ADR-0078...0086) olaylardan besleniyor; ne kadar geride olduğu ve sahiplerle tutarlı olup olmadığı
ölçülmüyor. Raporun `asOf`'u (tüketicinin su seviyesi, ADR-0082) yalnızca okuyana "veri şu ana kadar" der; geride
kalan tüketiciyi ya da kaybolan olayı kimse görmez. Araştırma ("Test, tazelik ve mutabakat", step-14.1) iki şey önerdi:
`reporting_ingest_lag_seconds = now − max(occurred_at)` ve sahiplerin `SERVICE` uç noktalarıyla günlük bir mutabakat.

Üç soru var: tazelik nasıl ölçülür (boşta yanlış alarm vermeden), mutabakat nerede ve nasıl zamanlanır (reporting'in
PostgreSQL'i yok, Quartz'ın JDBC kümesi orada kurulamaz; prod'da iki kopya), uyuşmazlıkta ne olur.

## Karar Etkenleri

* Boşta alarm yok: gece olay gelmezken "okuma modeli geride" demek yanlış.
* Takılan tüketici görünür: olay geliyor ama yazılmıyorsa.
* Sahiplik kuralı (step-14.1): okuma modeli sahibin tablosunu okumaz; sahip kendisi sayar.
* Günde tek mutabakat, iki kopyada da; reporting'e yalnızca zamanlayıcı için veritabanı gelmesin.
* Geçici fark (o an yolda olan olay) uyuşmazlık sayılmasın; gerçek fark kalsın.
* Özellik platforma: tüketen her servisin geriliği aynı metrikle.

## Değerlendirilen Seçenekler

Tazelik:

* Yazma anında olay başına gecikme histogramı + tüketici grubunun Kafka geriliği (seçilen, kullanıcı seçti)
* Su seviyesinin yaşı (`now − max(occurred_at)`, araştırmanın önerisi)
* Kalp atışı olayı (sahipler aralıklarla outbox'tan heartbeat yayınlar)

Zamanlama:

* reporting'de bellek içi Quartz + Redis kilidi (seçilen, kullanıcı seçti)
* reporting'e PostgreSQL, Quartz JDBC kümesi
* Kubernetes CronJob

Kapsam ve uyuşmazlık: booking + payment (seçilen; dört kaynak ya da yalnızca booking değil), metrik + WARN + alarm
(seçilen; otomatik onarım değil). Dört soru da kullanıcıya soruldu, önerilen seçenekler seçildi (2026-12-24).

## Karar

### Tazelik

* **Gecikme** (`reporting-service`, `IngestMetrics`): `reservation.reporting.ingest.delay{reporting.source}`, saniye,
  olay başına (yazıldığı an − olayın anı). `ChangeIngestService` su seviyesini çektikten sonra ölçer: yazılamayan parti
  ölçülmez. Kovalar 100 ms...10 dk (alarm eşikleri kova sınırında). Saati ileride olan üreticinin olayı sıfır sayılır.
* **Gerilik** (platform, `KafkaConsumerLag`): `reservation.kafka.consumer.lag{messaging.consumer.group.name,
  messaging.destination.name}`, konu başına bölümlerin toplamı (son offset − grubun commit ettiği). Gözlemlenen ölçer,
  her toplamada Kafka'nın yönetim API'sinden (Boot'un `KafkaAdmin` ayarları, istemci adı `<client-id>-lag`, 5 s zaman
  aşımı); tüketicinin kendi `records-lag`'i takılan tüketicide güncellenmez. Kafka'ya ulaşılamazsa nokta yok ("bilinmiyor",
  sıfır değil). Grubu olan her serviste (`spring.kafka.consumer.group-id`).
* **Alarmlar** (`infra/lgtm/rules/reservation.yaml`, grup `reporting`): `ReadModelStale` (p95 beş dakika 60 s üstü,
  uyarı), `ReadModelStaleCritical` (300 s, kritik), `ConsumerLagStuck` (gerilik on dakikadır 100'ün altına inmedi).
  Eşikler araştırmanın önerisi, ölçülmüş değil. `promtool test rules` (`infra/lgtm/rules-tests/reporting.test.yaml`).

### Mutabakat

* **Sahiplerin uç noktaları** (`SERVICE`): `GET /api/v1/bookings/daily-totals?day=` (günün açılan rezervasyonları, son
  durum ve para birimi başına sayı ve tutar; gün kimlikten, UUIDv7'nin zamanı, sorgu yalnızca o ayın partition'ını okur)
  ve `GET /api/v1/payments/daily-totals?day=` (son değişikliği günde olan sonuçlanmış ödemeler; bekleyenin olayı yok,
  sayılmaz; günde bir sorgu, `updated_at` indekssiz). Gün UTC.
* **Okuma modeli** (`ClickHouseReconciliationReadModel`, kapsam `all`): `booking_current FINAL`, `created_at` (kimlikten)
  günde; `fact_payment`'ta ödemenin son sürümü (`argMax(..., version)`) ve onun anı günde, önce günde bir sürümü olan
  ödemeler seçilir (bölüm budaması). Tanım iki tarafta aynı: rezervasyon açılış anıyla, ödeme son değişikliğin anıyla
  (payment olayın anını `updated_at`'ten yazar).
* **Karşılaştırma** (`Reconciliation.compare`): durum × para birimi; sayı ve tutar (ölçekten bağımsız); bir tarafın
  görmediği grup sıfıra karşı.
* **Zamanlama:** Quartz bellekte (`RAMJobStore`; reporting'e `spring-boot-starter-quartz`), her gün 03:00 UTC
  (`reporting.reconciliation.at`), dün. Platforma `ScheduledJobs.dailyAt` (UTC cron, kaçırılan tur bir kez). Her kopya
  tetiklenir; günü `SET reporting:reconciliation:<gün> <rastgele> NX EX 2 gün` ile alan kopya karşılaştırır. Redis'e
  ulaşılamazsa kopya atlar (iki kopya çift sayardı); o gün mutabakat yok, WARN.
* **Geçici fark:** uyuşmayan kaynak `reporting.reconciliation.recheck-delay` (1 dk) sonra bir kez daha karşılaştırılır;
  ikincisi de uyuşmazsa gerçek. Sahibe ulaşılamayan kaynak atlanır (`unavailable`), tur düşmez.
* **Uyuşmazlık:** `reservation.reporting.reconciliation.mismatches{reporting.source}` (son karşılaştırmada uyuşmayan
  grup sayısı), `reservation.reporting.reconciliations{reporting.source, reconciliation.outcome}` (`match`, `mismatch`,
  `unavailable`), WARN satırı `event.action=reporting.reconciliation` farkın ayrıntısıyla; alarm `ReadModelMismatch`.
  Onarım elle.
* **Elle:** `POST /api/v1/reports/reconciliations?day=` (yalnızca ADMIN): günü hemen karşılaştırır, yeniden deneme ve
  kilit yok, sonuç metriğe de yazılır; sahibin hatası 502/503.
* **Dağıtım:** reporting'e `spring.http.serviceclient.{booking,payment}.base-url` (compose, Helm values) ve servis
  istemcisinin gizli anahtarı (kind: `reporting-service-secrets`; Keycloak'ta istemci ve `SERVICE` rolü zaten vardı).

### Kapsam dışı

* inventory'nin katalog ve satışları (kullanıcı booking + payment'ı seçti); otomatik onarım (eksik olayı sahipten isteyip
  yeniden yazmak); Alertmanager bildirimi (ADR-0062'den beri yok).

### AWS'de

* Gerilik aynı ölçerle MSK'dan (yönetim API'si); MSK'nın CloudWatch `SumOffsetLag`'i ikinci kaynak olabilir. Redis kilidi
  ElastiCache'te aynı komutla. Alarmlar Amazon Managed Prometheus'un kural gruplarına aynı dosyayla.

### Doğrulama

* `ReconciliationIT` 5/5 (gerçek ClickHouse, Redis, Keycloak; sahipler sahte, istek ağdan servis token'ıyla): uyuşma,
  kaybolan olayda uyuşmazlık metriği 1, sahibin hatası 502 `PLT-API-0002`, sağlayıcıya 403, günün kilidi tek kopyaya.
* booking `DailyTotalsIT` 4/4 (gün kimlikten, yarı açık aralık, müşteriye 403, tokensiz 401, ISO dışı gün 400), payment
  `DailyTotalsIT` 2/2 (ertesi gün iade edilen o güne düşmez, bekleyen sayılmaz); platform `KafkaConsumerLagIT` 3/3,
  `ScheduledJobsTest` 5/5; reporting `ReconciliationServiceTest` 8/8, `ReconciliationTest` 5/5,
  `ChangeIngestServiceTest` 7/7.
* `promtool test rules`: dört alarm eşikte çalar, eşiğin altında çalmaz.
* Kır ve gör 9/9 ([step-14.9](../steps/step-14.9.md)): yazmadan önce ölçüm, `NX`'siz kilit, herkese açık uç nokta,
  kapsamsız sorgu, son sürümsüz ödeme, iki günlük aralık, eşik 600, ulaşılamayınca sıfır, yeniden karşılaştırmasız tur.
* Testin bulduğu: yardımcı her sürüme başka sağlayıcı verince `booking_current FINAL` iki satır bıraktı (anahtar
  `(provider_id, booking_id)`), mutabakat farkı gösterdi. Sahip sağlayıcıyı değiştirmez; test düzeltildi.
* Gatling yok: sıcak yola yeni iş yok (gecikme ölçümü partide bir histogram kaydı), yeni simülasyon step-14.14'te.

## Seçeneklerin Artı ve Eksileri

### Gecikme histogramı + Kafka geriliği (seçilen)

* İyi, çünkü olay yokken nokta yok, boşta alarm çalmaz; olay geliyorsa gecikmesi doğrudan ölçülür.
* İyi, çünkü takılan tüketiciyi (olay geliyor, okunmuyor) gerilik gösterir; platformda, her tüketen serviste.
* Kötü, çünkü gecikme üreticinin saatine dayanır (olayın anı); saat kayması ölçümü kaydırır (geleceğe kayan sıfır).
* Kötü, çünkü gerilik ölçeri her toplamada Kafka'ya iki istek atar (15 s'de bir).

### Su seviyesinin yaşı

* İyi, çünkü tek sayı, raporun `asOf`'uyla aynı.
* Kötü, çünkü olay yokken büyür: gece yanlış alarm (Karar Etkenleri).

### Kalp atışı olayı

* İyi, çünkü uçtan uca en doğru ölçüm (Debezium'un önerisi, DBZ-441), boşta da çalışır.
* Kötü, çünkü dört sahibe yeni Avro olayı, outbox satırı ve dinleyici; şema ve topic yükü.

### Bellek içi Quartz + Redis kilidi (seçilen)

* İyi, çünkü yeni veritabanı yok; Redis reporting'de zaten var (ADR-0085); platformun iş metrikleri ve izi çalışır.
* Kötü, çünkü tetik bellekte: kopya 03:00'te kapalıysa o gün kaçar (elle karşılaştırılır); Redis kapalıysa da.

### reporting'e PostgreSQL

* İyi, çünkü öbür servislerle aynı Quartz kümesi, kaçan tur geri gelir.
* Kötü, çünkü yalnızca zamanlayıcı için yeni bir veritabanı, şema, göç, Secret ve chart parçası.

### Kubernetes CronJob

* İyi, çünkü zamanlama uygulamadan çıkar.
* Kötü, çünkü compose ve yerel geliştirmede ayrıca tetiklenir; tetik ile kural ayrı yerlerde.

## Ek Bilgiler

* [Kafka Admin API](https://kafka.apache.org/documentation/#adminapi), [Burrow (LinkedIn): tüketici geriliği](https://github.com/linkedin/Burrow),
  [OpenTelemetry semantic conventions: messaging metrics](https://opentelemetry.io/docs/specs/semconv/messaging/messaging-metrics/),
  [DBZ-441: heartbeat](https://issues.redhat.com/browse/DBZ-441), [Redis SET NX EX](https://redis.io/docs/latest/commands/set/),
  [Quartz RAMJobStore](https://www.quartz-scheduler.org/documentation/quartz-2.3.0/configuration/ConfigRAMJobStore.html),
  [Prometheus: kuralların birim testi](https://prometheus.io/docs/prometheus/latest/configuration/unit_testing_rules/)
* Araştırma: [Backoffice ve rapor için analitik veritabanı](../research/backoffice-ve-rapor-analitik-veritabani.md)
* İlgili: ADR-0044 (Quartz), ADR-0062 (metrikler ve kurallar), ADR-0078 (okuma modeli), ADR-0082 (su seviyesi),
  ADR-0085 (Redis), ADR-0086 (kind)
* **Güncelleme (2026-12-24, [ADR-0091](0091-uctan-uca-tazelik-ve-rapor-yuk-testi.md)):** uçtan uca tazelik `infra/smoke/freshness.sh` ile ölçülüyor: onay olayının anından
  sağlayıcının raporunda görünmeye, okuma modeli (p95 hedefi 10 s, ölçülen ~4 s) ve önbellekli ekran (60 s, ölçülen
  ~30 s) ayrı; gecelik. Yazma gecikmesinin histogramı önbelleği ve sorguyu görmediği için ikisi birbirini tamamlar.
