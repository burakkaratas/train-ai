---
status: "accepted"
date: 2026-12-22
decision-makers: [proje ekibi]
---

# Bağlantı ve istemci ayarları ölçümle platformda: HikariCP sabit 10 ve 2 s bekleme, Lettuce kopukken ret ve keepalive, Kafka üretici/tüketici paketi; `max_connections` bütçesi `check-charts.sh`'te; PgBouncer yok; Collector'a CPU sınırı

## Bağlam ve Problem

Üç istemcinin ayarları varsayılanında duruyordu (issue #44). HikariCP'ye platform yalnızca şema ve havuz adı veriyordu:
kopya başına 10 bağlantı, havuz doluyken 30 s bekleme, 30 dakika ömür, yoklama yok. Lettuce'a bağlantı 2 s ve komut 1 s
(ADR-0029) verilmişti; bağlantı kopukken komutlar tamponlanıyor, her istek 1 s bekleyip düşüyordu (ADR-0070 bu yüzden
komut süresini "düşüş" saydı). Kafka'da yalnızca `max.block.ms` 2 s vardı (ADR-0072). `max_connections` bütçesi kâğıt
üstündeydi (ADR-0064): formül vardı, denetim yoktu; havuz boyutu yükle hiç ölçülmemişti.

Sorular:

* Kopya başına kaç bağlantı: az bağlantı ve kuyruk mu, çok bağlantı mı? Bekleme ne kadar?
* Bütçe nasıl denetlenir, PgBouncer gerekir mi?
* Lettuce bağlantı kopunca ne yapmalı; keepalive, havuz?
* Kafka üreticisi ve tüketicisi hangi ayarlarla; hangisi ölçümsüz yazılmaz?
* Ölçüm nerede ve neyle: uçtan uca akış, gerçek kaynak sınırları.

## Karar Etkenleri

* Her değerin gerekçesi bir ölçüm ya da başka bir ADR'nin süresi olmalı (#44).
* Ayar platformdan gelir, ortam Helm values ile ezer (ADR-0045, ADR-0050).
* Zaman aşımları sıralı: servisler arası okuma 2 s (ADR-0041), satır kilidi 5 s (ADR-0028), gateway proxy 10 s (ADR-0049),
  Redis komutu 1 s (ADR-0029), Kafka `max.block.ms` 2 s (ADR-0072). Yeni süre bu sırayı bozmamalı.
* Sanal thread'ler (ADR-0064): thread sayısı sınır değil, kuyruk havuzda oluşur.
* Redis ve Kafka'nın devreleri (ADR-0070, ADR-0072) düşüşü mümkün olan en erken anda görmeli.
* Ölçüm gerçekçi olmalı: kind'da CPU ve bellek sınırlı pod'lar, gateway üzerinden tam akış, prod'un iz oranı (0,1).
* Disk dar (ADR-0072: kind kurulumu 16 GB): yeni imaj yüklemeden, ortam değişkeniyle ölçülür.

## Değerlendirilen Seçenekler

1. Havuz: 10 sabit (seçildi) / 5 / 20 / havuzu bırakıp PgBouncer transaction pooling.
2. Havuz beklemesi: 2 s, çağıranın okuma süresi kadar (seçildi) / 30 s varsayılan / 250 ms (anında düş).
3. Bütçe denetimi: `check-charts.sh` render edilmiş manifestlerden (seçildi) / Helm `fail` şablonda / yalnızca belge.
4. Lettuce kopukken: `REJECT_COMMANDS` + keepalive (seçildi) / tamponlama kalsın (yalnızca keepalive) / bağlantı havuzu.
5. Kafka: üretici ve tüketici paketi (seçildi) / yalnızca `acks` ve idempotence açık yazımı / hepsi varsayılan.
6. Ölçüm ortamı: kind + yeni Gatling senaryosu (seçildi) / compose + bootRun / yalnızca birim ve IT.

## Karar

### HikariCP

Platform (`PersistenceDefaultsEnvironmentPostProcessor`) her veritabanı servisine:

| Ayar | Değer | Neden |
| --- | --- | --- |
| `maximum-pool-size`, `minimum-idle` | 10, 10 (sabit havuz) | 15 rezervasyon/s'te (gateway üzerinden tut → rezervasyon → öde, 4 servis × 2 kopya) kullanılan bağlantı pod başına en çok 3, bekleyen istek 0; 20 ile fark gürültü içinde, 5 ile de yeterli (tablo). 10: Quartz'ın 4 thread'i (ADR-0044) + istek tepesi için pay; bütçe üç ortamda da sığıyor. Boşta bağlantı ucuz, açmak pahalı: sabit havuz |
| `connection-timeout` | 2 000 ms | Çağıranın okuma süresi (ADR-0041). Varsayılan 30 s'de bağlantı bekleyen istek, çağıran çoktan 2 s'de vazgeçmişken bağlantıyı alıp işi yine yapardı. 2 s'de `SQLTransientConnectionException`, yanıt bugün 500 `PLT-SYS-0001` (beklenmeyen hata; çağıran yeniden denemez: retry yalnızca ulaşılamama ve 503'te, ADR-0069) |
| `max-lifetime` | 25 dk | Ara kutuların boşta sınırlarının altında: PgBouncer `server_lifetime` 1 saat ama RDS Proxy `IdleClientTimeout` 30 dk; sunucuda bağlantı başına birikenler (plan önbelleği, bellek) ömürle temizlenir |
| `keepalive-time` | 60 s | Boştaki bağlantı dakikada bir `isValid` ile yoklanır: NAT ve yük dengeleyicinin sessiz bağlantıyı düşürmesi (AWS NLB 350 s) istekte değil yoklamada fark edilir. HikariCP'nin alt sınırı 30 s |
| `leak-detection-threshold` | 10 s, yalnızca dev ve test | Satır kilidi 5 s'de düşer (ADR-0028); 10 s tutulan bağlantı işlem dışına çıkmış bağlantıdır. Üretimde kapalı: her alımda yığın izi |

Ortam havuzu `global.datasource.poolSize` ile ezer (ConfigMap `SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE`); üç ortamda
da 10. `minimum-idle` ezilmez: HikariCP verilmemiş `minimumIdle`'ı `maximumPoolSize`'a eşitler, havuz yine sabit kalır.

### Bütçe

```
Σ_servis (kopya + maxSurge) × poolSize + kayıt servisi (10) + superuser_reserved_connections (3) + yedek (10) ≤ max_connections
```

`infra/k8s/check-charts.sh` render edilmiş manifestlerden hesaplar: Deployment'ın `replicas` ve `maxSurge`'ü (canary açıksa
onun Deployment'ı da), ConfigMap'teki havuz, kayıt servisinin `APICURIO_DATASOURCE_JDBC_MAX_SIZE`'ı; sınır umbrella
chart'ın `global.datasource.maxConnections`'ı (dev ve test'te reservation-infra'nın `postgres.settings`'indeki
`max_connections` ile aynı olmalı, betik karşılaştırır). Bugün: dev 103, test 143, prod 163 / 200. Aşım CI'da `config`
işini düşürür.

### PgBouncer (kurulmadı)

Transaction pooling bugünkü bütçede gereksiz: 163/200 ve bağlantı başına sunucu maliyeti birkaç MB. Gerekeceği yer:
kopya sayısı × havuz `max_connections`'ı aşınca (ör. 10 kopya × 10 × 4 servis), ya da sunucu belleği bağlantı sayısıyla
sıkışınca. Bedeli: transaction pooling'de oturum durumu yok; pgjdbc'nin sunucu taraflı hazırlanmış sorguları
(`prepareThreshold`, ADR-0052'nin generic plan testi buna dayanır) PgBouncer 1.21+'da `max_prepared_statements` ile
izlenir, eski sürümde `prepareThreshold=0` gerekir ve ADR-0052'nin plan denetimi anlamını yitirir; `SET` ve advisory
kilitler (Flyway'in oturum kilidi, ADR-0052) transaction pooling'de güvenilmez, Flyway'in bağlantısı doğrudan
sunucuya gitmeli. AWS'de karşılığı RDS Proxy (pinning: `SET`, hazırlanmış sorgu oturumu sabitler). Yeniden
değerlendirme: bütçe %80'i aşınca ya da kopya sayısı iki katına çıkınca.

### Lettuce

`LettuceClientOptions` (Boot'un `LettuceClientOptionsBuilderCustomizer`'ı): `disconnectedBehavior=REJECT_COMMANDS`,
TCP keepalive (30 s boşta, 10 s aralık, 3 deneme), `TCP_NODELAY`, `autoReconnect` (Lettuce'un üstel beklemesi), bağlantı
süresi (2 s) yeniden yazılır (Boot soket seçeneklerini tek parça verir, değiştirince süre kaybolurdu). Havuz yok:
servisler bloklayan komut ve `MULTI` kullanmaz (ADR-0029), tek paylaşılan bağlantı yeter. Reddedilen komut Lettuce'tan
düz `RedisException` gelir, Spring `RedisSystemException`'a sarar: `ResilientStringRedisTemplate.isRedisDown` sunucudan
gelmeyen her Lettuce hatasını (sebep `RedisCommandExecutionException` değilse) yokluk sayar; WRONGTYPE, NOSCRIPT, betik
hatası yine Redis'in yanıtıdır (ADR-0070 güncelleme notu).

Deney (Testcontainers `redis:8.12.2`, komut süresi 1 s, bağlantı açıkken kapsayıcı `docker kill`): varsayılanda üç
komutun her biri 1000-1002 ms bekleyip `RedisCommandTimeoutException` ile düştü; `REJECT_COMMANDS` ile her biri 0 ms,
`RedisException: Currently not connected`. kind'da ölçülmedi (kümedeki imajlar eski).

### Kafka

`KafkaDefaultsEnvironmentPostProcessor`'a:

| Taraf | Ayar | Neden |
| --- | --- | --- |
| Üretici | `acks=all`, `enable.idempotence=true` | Kafka 3+'ın varsayılanı; açıkça yazılır: olay bir kez ve bölümün bütün kopyalarına yazılınca onaylanır (üretimde 3 kopya) |
| Üretici | `linger.ms=5` | Kafka 4.0'dan beri varsayılan (KIP-1030; önce 0), açıkça yazılır: aynı anda yayınlanan olaylar tek istekte; 5 ms kullanıcı gecikmesine girmez (yayın beklenmez, ADR-0072) |
| Üretici | `compression.type=lz4` | Avro olay 280 B, parti sıkışır; lz4 CPU'ya en ucuzu (zstd daha küçük, daha pahalı); kafka-clients lz4-java'yı getirir |
| Üretici | `delivery.timeout.ms=10000`, `request.timeout.ms=5000` | Varsayılan 120 s: yavaş broker'da gönderim iki dakika askıda, devre (ADR-0072) hiç açılmazdı; 10 s gateway'in proxy süresiyle aynı mertebede. Kafka'nın kuralı `delivery ≥ linger + request`, testte denetlenir |
| Tüketici | `max.poll.records=100` | Varsayılan 500; her kayıt bir e-posta, uzun parti bir kopyada yığılır ve `max.poll.interval`'ı zorlar |
| Tüketici | `max.poll.interval.ms=600000` | En kötü parti: 100 kaydın hepsi dört denemeyle (0,5 + 1 + 2 s bekleme) + işleme ≈ 400 s, varsayılan 300 s'i aşar ve broker tüketiciyi gruptan atardı. Çökmüş tüketiciyi kalp atışı yakalar (`session.timeout.ms` 45 s) |
| Dinleyici | `concurrency=3` | Topic'in bölüm sayısı (`ReservationTopics.PARTITIONS`); fazlası boşta durur |

`isolation.level` outbox ile birlikte (step-10). Ölçümle değil kuralla seçildi: üretim yükü olay başına mikrosaniye
(ADR-0072), bu ayarların farkı laboratuvarda ölçülemez; gerekçeleri süre sıralaması ve Kafka'nın belgelenmiş kuralları.

### Ölçüm ortamı ve bulgular

Yeni Gatling senaryosu `BookingFlowSimulation` (gateway üzerinden token → 1 yer tut → rezervasyon → kartla ödeme; açık
model: yük gecikmeye bağlı değil, sistem yavaşlayınca eşzamanlı istek artar ve havuz o zaman dolar). kind, test values
(4 veritabanı servisi × 2 kopya, 768Mi, CPU sınırı yok), iz oranı 0,1 (prod gibi), havuz ortam değişkeniyle.
Örnekleyici 2 s'de bir: kapsayıcı CPU/bellek (`crictl stats`), `pg_stat_activity` (rol, durum, bekleme).

İlk 15 rezervasyon/s koşusu beklenmedik bir şey buldu: hata %26, p95 4 s; servisler değil **otel-collector** (CPU
sınırsız, 256Mi) worker düğümde 9,5 çekirdek yakıyordu ve LGTM'nin liveness'ı düşüp kapsayıcı döngüye girdi (21
yeniden başlama, Tempo'nun blok listesi bozuldu). Sebep: Collector'ın gönderim kuyruğu parti sayısıyla sınırlıydı (1000
parti × 1024 öğe), bellekte GOMEMLIMIT'ten çok veri tutabiliyordu; `memory_limiter` kuyruğa girmiş veriyi bırakamaz,
yığın sınıra dayanınca Go'nun çöp toplayıcısı durmadan çalıştı. Düzeltme bu adımda: kuyruk baytla sınırlı
(`sizer: bytes`, 64 MiB), GOMEMLIMIT 400MiB / sınır 512Mi, **CPU sınırı 1** (ADR-0064'ün "CPU sınırı yok" kararı JVM
içindir), yoklamalara 5 s zaman aşımı; LGTM'ye startupProbe, 1Gi/3Gi (sayfa önbelleği sınıra sayılır). Aynı yükte
Collector en çok 27-137 millicore (20/s'te 311), hata 0.

20 rezervasyon/s ve üstü bu makinede (Windows, Docker Desktop, kind üç düğüm, LGTM dahil) doyma noktası: hata
%25-54, hata türü gateway 502/503 (proxy 10 s); havuz 5, 10 ve 20'de de aynı. Havuz büyüdükçe PostgreSQL'e giren
eşzamanlı işlem artıyor ve kilitte sıralanıyor (`QRTZ_LOCKS` `Lock:tuple` 4 → 32 → 42 örnek), kazanç yok. Havuz
kararı için temiz karşılaştırma 15 rezervasyon/s'te.

### Ölçüm

kind, 2026-12-21/22. Her koşu 20 s rampa + 60 s sabit; p95 ms (tut / rezervasyon / öde); "kullanılan" `pg_stat_activity`'de
active + idle in transaction, rolün bütün pod'ları.

| Koşu | Hata | p95 tut / rez / öde | Bekleyen istek | Kullanılan bağlantı (en çok) | Not |
| --- | --- | --- | --- | --- | --- |
| havuz 10, 10/s, iz 1,0 | 0 | 92 / 190 / 345 | 0 | - | ısınma dahil |
| havuz 10, 15/s, iz 1,0 (Collector düzeltmesi öncesi) | %26 | 1013 / 3095 / 5779 | - | - | Collector 9,5 çekirdek, LGTM döngüde, 502/503 |
| havuz 10, 15/s, iz 0,1 (düzeltme sonrası) | 0 | 57 / 120 / 243 | 0 | - | ilk temiz koşu |
| havuz 10, 20/s | %25 | 1001 / 3065 / 5968 | - | booking 19, inventory 16 / 20 | makine doydu; `Lock:tuple` 32 örnek |
| havuz 5, 20/s | %42 | 5452 / 10135 / 10580 | - | booking 4, inventory 7 / 10 | LGTM 1,8 çekirdek, 2,6 GB |
| havuz 20, 20/s | %45 | 5051 / 12973 / 10323 | - | booking 20, inventory 24 / 40 | LGTM 9,8 çekirdek, 3,0 GB; `Lock:tuple` 42 örnek |
| havuz 10, 25/s | %54 | 11217 / 8339 / 11035 | - | - | |
| **havuz 20, 15/s** | 0 | 33 / 63 / 129 | 0 | pod başına 2 | booking CPU en çok 2,1 çekirdek |
| **havuz 10, 15/s** | 0 | 61 / 149 / 279 | 0 | pod başına 3 | booking CPU en çok 1,6 çekirdek |
| **havuz 5, 15/s** | 0 | 36 / 74 / 147 | 0 | pod başına 2 | booking CPU en çok 1,6 çekirdek |

Okuma: 15 rezervasyon/s'te (bu makinenin temiz üst sınırı) havuzun hiçbir boyutunda bekleyen istek yok; kullanılan
bağlantı pod başına 1-3. Havuzlar arasındaki p95 farkı koşudan koşuya gürültünün içinde (aynı havuzla iki koşu: 145 ve
171 ms). Darboğaz havuz değil, CPU (JVM'ler + LGTM aynı dizüstünde). 10 kalır: ölçülen yükün üç katı pay, bütçe sığıyor.

Kullanılan bağlantının az olmasının bir nedeni ölçümün ilk ve asıl bulgusu: enstrümantasyonun bekleme histogramı
`db.client.connection.wait_time` saniyeyle yazar ama kova önermez; SDK'nın varsayılan kovaları (0, 5, 10 ... 10000)
milisaniye içindir, bütün beklemeler ilk kovaya düşüyor ve p99 her serviste 4,95 s görünüyordu. `HistogramBucketAdvice`
(platform) enstrümantasyona verilen `OpenTelemetry`'nin açtığı her histograma saniye kovalarını önerir (0,5 ms - 30 s);
View ile yapılmadı (platformun `*` View'ı her araca uyar, ikinci View aynı metriği iki kez yazar). Smoke `le="0.0005"`
kovasını denetler. kind'daki eski imajlar hâlâ milisaniye kovalarında; CI'ın kind işi yeni imajla geçer.

### Sonuçlar

* İyi, çünkü üç istemcinin her ayarı tek yerde, gerekçeli; ortam yalnızca havuz boyutunu ve sınırı söyler.
* İyi, çünkü bütçe CI'da denetlenir: kopya sayısı ya da havuz değişince `config` işi düşer, `max_connections` sürprizi
  (ADR-0064'teki rollout bulgusu) tekrarlanmaz.
* İyi, çünkü Redis'e bağlantı koptuğunda komut 1 s beklemeden reddedilir (deneyde 1000 ms → 0 ms) ve devre ilk
  isteklerde açılır. kind'da ölçülmedi (kümedeki imajlar eski, disk yeni imaj yüklemeye dar).
* İyi, çünkü Collector artık düğümü yiyemez; LGTM yük altında açılıp kalıyor.
* Kötü, çünkü 2 s bekleme havuz tükenince isteği hızla hataya düşürür: yavaşlayan veritabanında hata oranı varsayılana
  göre erken yükselir. Bilinçli: bekleyen istek çağıranı da tutar. Hata bugün 500 `PLT-SYS-0001`; havuz tükenmesini
  503 + `Retry-After` yapan bir katalog kodu (çağıran yeniden dener, gateway devresi sayar) ayrı bir iş.
* Kötü, çünkü havuz tükenmesi (kır ve gör) bu adımda yük altında denenmedi: kümedeki imajlar platformun yeni
  varsayılanlarını taşımıyor (eski 30 s bekleme). Yeni imajla ilk ölçümde yapılacak.
* Kötü, çünkü bu makinede 20 rezervasyon/s üstü ölçülemiyor; havuzun gerçekten dolduğu rejim görülmedi. Bütçe formülü ve
  `ConnectionPoolSaturated` uyarısı (ADR-0062) üretimde bunu söyler.
* Nötr, çünkü Kafka ayarları ölçümle değil kuralla seçildi.

### Doğrulama

* Birim: `PersistenceDefaultsEnvironmentPostProcessorTest` (havuz, bekleme, ömür, yoklama, sızıntı yalnızca dev/test, ortam
  ezer), `LettuceClientOptionsTest`, `ResilientStringRedisTemplateTest` (reddedilen komut yokluk, sunucu hatası değil),
  `KafkaDefaultsEnvironmentPostProcessorTest` (üretici paketi, `delivery ≥ linger + request`, tüketici paketi ve en kötü
  parti hesabı), `HistogramBucketAdviceTest`.
* CI: `check-charts.sh` bütçe satırı üç ortam için (dev 103, test 143, prod 163 / 200); test'te havuz 20 ile 263 > 200
  düştü, `maxConnections` 150 ile chart'lar arası uyuşmazlık düştü (step-08.3 kır ve gör 6-7); smoke
  `db_client_connection_wait_time_seconds_bucket{le="0.0005"}`.
* Ölçüm: tablo; betikler `infra/load-tests` (`BookingFlowSimulation`, `-Ploadtest.rate/seconds/rampSeconds`).
* CI (3b36726) yeşil: build'ler, Trivy (Tomcat tabanı 11.0.29 sonrası; ilk push 218e2d0'da beş imaj CVE-2026-118028 ile
  düştü), kind işinde yeni imajlarla smoke geçti: havuzun bekleme histogramında `le="0.0005"` kovası var. İki iş Maven
  Central 429 ve eklenti deposu hatasıyla düştü, yeniden koşunca geçti.

## Seçeneklerin Artı ve Eksileri

### Havuz 10 sabit (seçilen)

* İyi, çünkü ölçülen yükte bekleyen istek yok, üç katı pay var; bütçe sığıyor.
* Kötü, çünkü 20 boşta bağlantı/rol sunucuda bellek tutar (birkaç MB × 80).

### Havuz 5

* İyi, çünkü 15/s'te yetiyor (tablo), bütçeyi yarıya indirir.
* Kötü, çünkü Quartz 4 thread'i ve istek tepesi aynı anda gelince kuyruk; ölçülmemiş rejimde 2 s bekleme 503 üretir.

### Havuz 20

* Kötü, çünkü ölçülebilir kazanç yok; 20/s'te PostgreSQL'de kilit kuyruğu büyüdü; bütçe test'te 263 > 200.

### PgBouncer transaction pooling

* İyi, çünkü sunucu bağlantısı kopya sayısından bağımsız.
* Kötü, çünkü hazırlanmış sorgu ve oturum durumu kısıtları (yukarıda), bir bileşen daha; bugün gereksiz.

### Bekleme 30 s (varsayılan) / 250 ms

* 30 s: çağıran 2 s'de vazgeçer, bekleyen iş boşa gider ve havuzu tutar. 250 ms: kısa tepeyi bile 503 yapar; kuyruk
  havuzun işi (Tomcat'in değil).

### Bütçe denetimi: Helm şablonunda `fail`

* İyi, çünkü `helm install`'da da yakalar. Kötü, çünkü umbrella şablonu alt chart'ların render'ını göremez; kayıt
  servisi başka chart'ta. Betik render çıktısına bakar, CI'da zaten çalışır.

### Lettuce: tamponlama kalsın

* Kötü, çünkü her istek 1 s bekler; devre ancak 10 komut sonra açılır (ADR-0070 ölçümü: ilk istekler 1 s).

### Lettuce bağlantı havuzu

* Kötü, çünkü gereksiz (bloklayan komut yok) ve havuz başına bağlantı maliyeti; Lettuce'un tek bağlantısı
  multiplexing yapar.

### Kafka: yalnızca açık yazım / hepsi varsayılan

* Kötü, çünkü `delivery.timeout.ms` 120 s devreyi anlamsız kılar ve `max.poll.interval` 300 s en kötü partide
  tüketiciyi gruptan atar; ikisi kuralla hesaplanabilir, ölçüm gerektirmez.

### Ölçüm compose + bootRun

* Kötü, çünkü CPU sınırsız ve tek kopya: havuz dolmaz, bütçe görünmez. kind test values prod'a en yakını.

## Ek Bilgiler

**Güncelleme (2026-12-22, [ADR-0075](0075-transactional-outbox.md)):** outbox Kafka işlemi (`transactional.id`) kullanmıyor:
gönderim ile satırın işaretlenmesi iki ayrı sistemde kalırdı. `isolation.level` varsayılanında (`read_uncommitted`)
kalır; işlemsiz üreticide `read_committed`'ın etkisi yok. Yayınlayıcının parti beklemesi (`reservation.outbox.send-timeout`,
15 s) buradaki `delivery.timeout.ms`'ten (10 s) uzun tutuldu. Bu ADR'nin kararları değişmedi.

* HikariCP ayarları ve havuz boyutu: <https://github.com/brettwooldridge/HikariCP#gear-configuration-knobs-baby>,
  <https://github.com/brettwooldridge/HikariCP/wiki/About-Pool-Sizing>
* PgBouncer: <https://www.pgbouncer.org/features.html> (pooling modları, hazırlanmış sorgular 1.21+),
  <https://www.pgbouncer.org/config.html> (`server_lifetime`, `max_prepared_statements`)
* RDS Proxy pinning ve `IdleClientTimeout`: <https://docs.aws.amazon.com/AmazonRDS/latest/UserGuide/rds-proxy-managing.html#rds-proxy-pinning>
* Lettuce `ClientOptions` (`disconnectedBehavior`, `SocketOptions.KeepAliveOptions`):
  <https://redis.github.io/lettuce/advanced-usage/#client-options>
* Kafka üretici ve tüketici ayarları: <https://kafka.apache.org/documentation/#producerconfigs>,
  <https://kafka.apache.org/documentation/#consumerconfigs>
* OpenTelemetry Collector `sending_queue` (`sizer`, `queue_size`), `memory_limiter`:
  <https://github.com/open-telemetry/opentelemetry-collector/blob/main/exporter/exporterhelper/README.md>
* OpenTelemetry Java: `setExplicitBucketBoundariesAdvice`: <https://opentelemetry.io/docs/specs/otel/metrics/api/#instrument-advisory-parameters>
* İlgili: ADR-0028 (kilit), ADR-0029 (Redis süreleri), ADR-0041 (istemci süreleri), ADR-0044 (Quartz), ADR-0052
  (generic plan), ADR-0062 (metrikler, `ConnectionPoolSaturated`), ADR-0064 (bütçe formülü), ADR-0070 (Redis devresi),
  ADR-0072 (Kafka). Issue #44. Yeniden değerlendirme: bütçe %80'i aşınca (PgBouncer / RDS Proxy), `ConnectionPoolSaturated`
  üretimde çalınca (havuz), outbox gelince (`isolation.level`, step-10).
