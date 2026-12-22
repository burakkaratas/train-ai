# step-08.3: Bağlantı ve istemci ince ayarı: HikariCP, Lettuce, Kafka; bütçe denetimi; Collector bulgusu

**Konu:** Üç istemcinin ayarları ölçümle seçilir ve platformdan gelir; `max_connections` bütçesi CI'da denetlenir; ölçüm
uçtan uca akışla kind'da. **ADR:** [ADR-0073](../adr/0073-baglanti-ve-istemci-ayarlari.md). **Issue:** #44.
**Önceki:** [step-08.2](step-08.2.md) (Kafka ve Avro). **Sonraki:** step-09 (saga, koreografi).

## Bu adımda ne yaptık?

Önce tarama: HikariCP'ye platform yalnızca şema ve havuz adı veriyordu; Lettuce'a 2 s / 1 s süreler (ADR-0029);
Kafka'ya `max.block.ms` (ADR-0072). Bütçe formülü ADR-0064'te yazılıydı, denetimi yoktu. Yük testi (ADR-0033) yalnızca
inventory'nin tutma uçlarını, bootRun ile ölçüyordu; gateway üzerinden tam akışın senaryosu yoktu.

Kararlar (üç soru turu, hepsinde önerilen):

* **Ölçüm:** kind + yeni Gatling senaryosu (`BookingFlowSimulation`: token → tut → rezervasyon → öde), havuz ortam
  değişkeniyle değiştirilip koşu tekrarlanır; iz oranı prod gibi 0,1; imajsız (disk dar).
* **PgBouncer:** yalnızca ADR'de değerlendirilir; kurulmaz.
* **Bütçe:** `check-charts.sh` render edilmiş manifestlerden hesaplar, `global.datasource.maxConnections` ile karşılaştırır.
* **Collector bulgusu** bu adımda düzeltilir (CPU sınırı, bayt kuyruğu, LGTM yoklamaları).
* **Redis:** keepalive + kopukken ret (`REJECT_COMMANDS`), havuz yok.
* **Kafka:** üretici ve tüketici paketi (`acks=all`, idempotence, `linger.ms` 5, lz4, `delivery.timeout.ms` 10 s;
  `max.poll.records` 100, `max.poll.interval.ms` 600 s, eşzamanlılık = bölüm sayısı).

Kod:

```
platform-starter/.../persistence/PersistenceDefaultsEnvironmentPostProcessor  Hikari: havuz 10 sabit, bekleme 2 s, ömür 25 dk, yoklama 60 s, sızıntı (dev/test)
platform-starter/.../profile/ReservationProfiles                              isDevOrTest
platform-starter/.../redis/LettuceClientOptions                               REJECT_COMMANDS, keepalive 30/10/3, TCP_NODELAY, bağlantı süresi yeniden
platform-starter/.../redis/ReservationRedisAutoConfiguration                   Lettuce iç yapılandırması (customizer bean)
platform-starter/.../redis/ResilientStringRedisTemplate                        isRedisDown: istemci tarafı Lettuce hatası da yokluk
platform-starter/.../messaging/KafkaDefaultsEnvironmentPostProcessor           üretici ve tüketici paketi
platform-starter/.../metrics/HistogramBucketAdvice                             enstrümantasyonun histogramına saniye kovaları (Hikari)
platform-starter/.../metrics/HikariMetricsBeanPostProcessor                    kovalı OpenTelemetry ile HikariTelemetry
infra/load-tests/.../booking/BookingFlowSimulation                             uçtan uca akış, açık model, token yenileyici
infra/helm/reservation/values*.yaml, reservation-lib/_configmap.tpl           global.datasource.poolSize -> SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE, maxConnections
infra/k8s/check-charts.sh                                                     bağlantı bütçesi denetimi
infra/otel/collector.yaml, infra/helm/reservation-infra/templates/otel.yaml  kuyruk baytla, GOMEMLIMIT, CPU sınırı, yoklama süreleri; LGTM startupProbe, 1Gi/3Gi
infra/smoke/smoke.sh                                                          le="0.0005" kovası
```

Testler: `PersistenceDefaultsEnvironmentPostProcessorTest` (havuz ve süreler, ortam ezer, sızıntı yalnızca dev/test),
`LettuceClientOptionsTest`, `ResilientStringRedisTemplateTest` (reddedilen komut yokluk, sunucu hatası değil),
`KafkaDefaultsEnvironmentPostProcessorTest` (paketler, `delivery ≥ linger + request`, en kötü parti < poll aralığı),
`HistogramBucketAdviceTest`; `check-charts.sh` bütçe satırı; smoke'ta kova denetimi.

## Öğrenilecekler

### Havuz kuyruğu bir karar

Sanal thread'lerle thread sayısı sınır değil; eşzamanlı istek havuzu aşınca kuyruk havuzda oluşur ve `connection-timeout`
bu kuyrukta ne kadar beklenebileceğini söyler. Varsayılan 30 s, çağıranın 2 s'lik okuma süresinin (ADR-0041) on beş
katı: çağıran vazgeçmişken istek bağlantıyı alıp işi yine yapar, hiç kimsenin okumayacağı bir yanıt için havuzu tutar.
Süreler zincir boyunca azalan sırada olmalı; havuzun beklemesi çağıranınki kadar.

### Az bağlantı, çok iş

HikariCP'nin havuz boyutu notu (çekirdek × 2 + disk) burada da doğru çıktı: 15 rezervasyon/s'te pod başına 1-3 bağlantı
kullanıldı; havuzu ikiye katlamak hiçbir şeyi hızlandırmadı, makine doyunca PostgreSQL'de kilit kuyruğunu büyüttü.
Veritabanı eşzamanlılığı CPU ve diskten gelir, bağlantı sayısından değil.

### Birim uyuşmazlığı metrikte

OpenTelemetry'nin Hikari enstrümantasyonu saniye yazar, SDK'nın varsayılan histogram kovaları milisaniye için
tasarlanmıştır (0, 5, 10 ... 10000). Sonuç: bütün beklemeler ilk kovada, p99 4,95 s "görünür". Kovayı View yerine
öneriyle (`setExplicitBucketBoundariesAdvice`) verdik: View platformun `*` View'ıyla çakışıp metriği iki kez yazıyordu.
Bir histogramı okumadan önce kovalarına bak.

### Gözlem altyapısı da kaynak tüketir

İlk yük koşusunu bozan servisler değil Collector'dı: CPU sınırsız, bellek baskısında Go'nun çöp toplayıcısı 9,5 çekirdek
yedi, LGTM'nin yoklaması düştü. "JVM'e CPU sınırı koyma" (ADR-0064) kuralı Collector'a uymaz; kuyruk sayıyla değil
baytla sınırlanmalı.

### Devre, tamponlamayı görmez

Lettuce'un varsayılanı kopuk bağlantıda komutu kuyruğa koymaktır; devre kesici ancak komut süresi dolunca hata görür.
`REJECT_COMMANDS` hatayı hemen verir; ama Spring'in çevirisi onu `RedisSystemException`'a sarar, "sunucunun hatası" ile
"istemcinin hatası" ayrımını sebep sınıfından yapmak gerekir.

### Java özellikleri

`HistogramBucketAdvice` üç `record` ile arayüz uyarlar (delege + kovalar; eşitlik ve `toString` bedava); `ResilientStringRedisTemplate`
desen eşleme (`failure instanceof RedisSystemException system && ...`).

## Kendin dene

```bash
# 1. Birim testleri
./gradlew :platform-starter:test --tests '*Defaults*' --tests '*Lettuce*' --tests '*ResilientStringRedis*' --tests '*HistogramBucket*'

# 2. Bütçe denetimi (helm, docker)
infra/k8s/check-charts.sh          # "==> Bağlantı bütçesi" satırları: dev 103, test 143, prod 163 / 200

# 3. Uçtan uca yük (kind ayakta, Gateway localhost:8080, Keycloak localhost:8180)
cd infra/load-tests && ./gradlew gatlingRun --simulation com.reservation.loadtest.booking.BookingFlowSimulation \
  -Ploadtest.rate=15 -Ploadtest.seconds=60 -Ploadtest.rampSeconds=20
# havuzu değiştirip tekrarla:
kubectl -n reservation set env deploy/booking-service deploy/inventory-service deploy/payment-service deploy/notification-service \
  SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE=5

# 4. Havuzun metrikleri (Prometheus, lgtm:9090 port-forward)
#   max by (service_name) (db_client_connection_pending_requests)
#   max by (service_name) (db_client_connection_count{db_client_connection_state="used"})
#   histogram_quantile(0.99, sum by (le, service_name) (rate(db_client_connection_wait_time_seconds_bucket[1m])))
```

## Ölçüm

Tablo ADR-0073'te. Özet:

* 15 rezervasyon/s (bu makinenin temiz üst sınırı): havuz 20, 10 ve 5'te bekleyen istek 0, kullanılan bağlantı pod
  başına 1-3; p95 farkları koşu gürültüsünün içinde.
* 20 rezervasyon/s ve üstü: hata %25-54, türü gateway 502/503; havuz boyutundan bağımsız; büyük havuz PostgreSQL'de
  `QRTZ_LOCKS` kilit kuyruğunu büyüttü (4 → 32 → 42 örnek).
* Collector: düzeltme öncesi 15/s'te 9,5 çekirdek, hata %26; sonrası en çok 27-137 millicore (20/s'te 311), hata 0.

CI (3b36726) yeşil: kind işi yeni imajlarla smoke'u geçti, havuz histogramı saniye kovalarında (kır ve gör 4 ve 13).

## Kır ve gör

1. **Collector düğümü yedi.** İlk 15 rez/s koşusu: Collector (CPU sınırı yok, 256Mi, GOMEMLIMIT 200MiB) 9,5 çekirdek,
   LGTM liveness düştü (varsayılan 1 s zaman aşımı), kapsayıcı 21 kez yeniden başladı, Tempo "blocklist" hatası;
   servisler 502/503, hata %26. Kuyruk baytla sınırlanıp CPU sınırı konunca aynı yük hatasız.
2. **LGTM açılamadı.** Yük altında Grafana bir dakikadan geç açıldı; `startupProbe` yoktu, liveness (10 s × 12) onu
   öldürdü. startupProbe (30 × 10 s) ve 5 s zaman aşımı eklendi.
3. **Port-forward koptu.** Ölçüm betiği Prometheus'u `port-forward` ile sordu; LGTM yeniden başlarken "connection
   refused inside namespace", sorgular boş kaldı. Sorgu LGTM'nin sağlığı doğrulanınca yapılır (ikinci turda sorunsuz).
4. **Havuz histogramı milisaniye kovalarında.** Prometheus'ta `db_client_connection_wait_time_seconds_bucket`'ın
   kovaları `0, 5, 10, 25 ... 10000`: saniyeyle yazılan bekleme hep ilk kovada, p99 her serviste 4,95 s.
   `HistogramBucketAdvice` ile saniye kovaları; kind'daki imajlar eski (yeni imaj yüklenmedi, disk), CI'ın kind işi yeni
   imajla smoke'ta `le="0.0005"` kovasını arar.
5. **Makine doydu.** 20 rez/s'te hata %25-45 havuz 5, 10 ve 20'de de; LGTM 9,8 çekirdek ve 3 GB (3Gi sınırında).
   Büyük havuzda PostgreSQL'de `QRTZ_LOCKS` satırında kilit bekleyen oturum çoğaldı (`Lock:tuple` örnekleri 4, 32, 42).
6. **Bütçe aşıldı.** `values-test.yaml`'da `poolSize: "20"`: `check-charts.sh` düştü (rc=1): `test:
   booking-service=3×20 ... = 263 / 200`, `test: bağlantı bütçesi aşıldı (263 > 200); havuzu ya da kopyayı küçült,
   maxConnections'ı büyüt`.
7. **Sınırlar uyuşmuyor.** Aynı dosyada `maxConnections: "150"` (bütçe 143 sığıyor): yine düştü, `test:
   global.datasource.maxConnections (150) ile reservation-infra'nın max_connections'ı (200) farklı`. Helm'deki sayı
   PostgreSQL'in gerçek sınırından kopamaz.
8. **Redis kapsayıcısı öldü.** Geçici bir testte (Testcontainers `redis:8.12.2`, komut süresi 1 s) bağlantı açıkken
   kapsayıcı `docker kill` ile öldürüldü, üç `GET`: Lettuce'un varsayılanında her biri 1000-1002 ms,
   `RedisCommandTimeoutException: Command timed out after 1 second(s)`; `REJECT_COMMANDS` ile her biri 0 ms,
   `RedisException: Currently not connected. Commands are rejected.`
9. **Yüklem reddi görmezse.** `isRedisDown`'ın istemci tarafı dalı hiç eşleşmeyecek biçimde bozuldu:
   `aCommandRejectedWhileDisconnectedCountsAsRedisBeingDown` düştü, `expected: OPEN but was: CLOSED`. Dal tamamen
   silinince test koşmadan Error Prone durdurdu: `[UnusedMethod] Method 'isClientSide' is never used`.
10. **Bağlantı süresi kaybolursa.** Boot `spring.data.redis.connect-timeout`'u `SocketOptions`'a yazar (Boot 4.2
    `LettuceConnectionConfiguration.createClientOptions`); customizer soket seçeneklerini yeniden kurduğu için süre
    yeniden verilir. Süre değiştirilince `LettuceClientOptionsTest` düştü (`expected: 2S but was: 10S`); süreyi yazan
    satır silinince Error Prone (`[UnusedVariable] The field 'connectTimeout' is never read`).
11. **Kafka'nın süre kuralı.** `delivery.timeout.ms=10000`, `request.timeout.ms` varsayılan (30 s): üretici açılmadı,
    `KafkaException: Failed to construct kafka producer / delivery.timeout.ms should be equal to or larger than
    linger.ms + request.timeout.ms`. Platform istek süresini 5 s yapar; kural birim testte.
12. **Docker Desktop kapalı bulundu.** Ölçümün ikinci gününde Docker'a ulaşılamıyordu (`dockerDesktopLinuxEngine`
    yok); `wsl --shutdown` ve Docker Desktop'ı başlatmak kind pod'larını olduğu gibi geri getirdi, Kafka pod'u yeniden
    açılmadı (topic'ler yerinde, step-08.2 kır ve gör 12'nin tuzağı oluşmadı).
13. **CI'da Trivy kapısı.** İlk push'ta (218e2d0) beş imaj da düştü: gömülü Tomcat 11.0.27'de CVE-2026-118028
    (RewriteValve, CRITICAL; düzeltme 11.0.29). Açık bu adımdan önce yayımlanmıştı (Dependabot 21 Aralık), Spring Boot
    4.2.0'ın BOM'u 11.0.27 seçiyor. Tomcat'in üç modülüne taban (`tomcat-floor`, reservation.java-conventions'ta Jackson
    tabanıyla aynı kovalarda), kilitler yenilendi. Kilit yenilemede `lockAll` dokuz build'de build-logic'i aynı anda
    derleyip Kotlin derleyicisini bellek yetmezliğine düşürdü (`OutOfMemoryError: Java heap space`); build'ler sırayla
    yazıldı.
