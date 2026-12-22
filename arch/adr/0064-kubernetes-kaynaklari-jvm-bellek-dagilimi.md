---
status: "accepted"
date: 2026-12-20
decision-makers: [proje ekibi]
---

# Kubernetes kaynakları ve JVM'in bellek dağılımı: bellek isteği sınıra eşit, CPU sınırı yok, Paketo memory calculator ölçülmüş girdilerle, PostgreSQL bağlantı bütçesi

## Bağlam ve Problem

Servisler Kubernetes'te Paketo imajlarıyla çalışır (ADR-0049, ADR-0050). Kaynaklar bugüne kadar library chart'ın tek
varsayılanıydı: istek 100m CPU ve 768Mi, sınır 768Mi, CPU sınırı yok; `startupProbe` 36 × 5 s. JVM'in bellek bölgelerini
imajdaki **memory calculator** konteynerin sınırından böler: sınır − (thread sayısı × yığın) − kod önbelleği − metaspace −
doğrudan bellek = heap. step-05.9 bunun 768 MB'ta heap'e yalnızca ~124 MB bıraktığını gördü (250 thread × 1 MB, 240 MB kod
önbelleği, ~150 MB metaspace); `BPL_JVM_THREAD_COUNT=50` boşta fark yaratmadığı için eklenmedi ve "yük altında, Kubernetes'te
ölçülür" denildi (ADR-0049). step-06.4–06.6 ölçüm araçlarını getirdi: JVM metrikleri (heap, metaspace, kod önbelleği, thread,
GC, `jvm.cpu.count`), HTTP histogramları, Gatling'in gateway üzerinden koşusu.

Sorular: CPU sınırı konmalı mı? Bellek sınırı ne olmalı ve heap'i kim hesaplamalı: hesaplayıcı mı, `-XX:MaxRAMPercentage` mi,
elle `-Xmx` mi? `startupProbe` eşiği yeter mi? Bu adım sonraki üç JVM adımının (GC seçimi, Leyden, native image) ölçüm
tabanıdır; aynı kümede aynı yükle karşılaştırılacak sayılar burada çıkar. Ölçüm sırasında bir de beklenmeyen sorun çıktı:
rolling update'te yeni kopyalar PostgreSQL'e bağlanamadı.

## Karar Etkenleri

* Ölçüm Kubernetes'te (kind, test ortamı: beş servisten ikişer kopya) ve yük altında; compose ya da makine ölçümü yerine
  geçmez, çünkü cgroup sınırı JVM'in ergonomisini (işlemci sayısı, GC thread'leri, heap) değiştirir.
* Ayar tek yerden bütün servislere: JVM bayrakları imajda (build-logic), Kubernetes kaynakları chart'ın ortak values'ında;
  servise özel fark gerekçesiyle.
* Ortam başına değişebilmeli (dev tek kopya, prod daha büyük düğüm); heap sınırla birlikte ölçeklenmeli.
* Sanal thread'ler (servisler Tomcat'te ve işlerde sanal thread kullanır): platform thread sayısı az, yığın payı küçük olmalı.
* AWS'de: EKS düğümlerinde aynı chart; RDS için bağlantı sınırı parametre grubundan gelir (bkz. bağlantı bütçesi).

## Değerlendirilen Seçenekler

1. CPU: sınır yok, yalnızca istek (seçildi) / istek = sınır (Guaranteed) / yüksek bir sınır (ör. 2).
2. Heap: memory calculator kalır, girdileri ölçüme göre (seçildi) / hesaplayıcısız `-XX:MaxRAMPercentage` / elle `-Xmx`.
3. Bellek sınırı: 768Mi kalır (seçildi) / 512Mi / 1Gi.
4. Bağlantı bütçesi: PostgreSQL `max_connections=200` ve formül (seçildi) / havuzu küçültmek (10 → 5) / ikisi.

## Karar

### 1. CPU: istek 250m, sınır yok

Kubernetes CPU sınırı CFS kotasıdır: konteyner 100 ms'lik periyotta payını bitirince periyot sonuna kadar durur. JDK 19'dan
beri JVM `cpu.shares`'i (isteği) saymaz, yalnızca kotayı sayar (JDK-8281571): sınır yoksa düğümün bütün işlemcilerini görür
(kind'da 16), 500m sınırda **tek işlemci** görür (`jvm_cpu_count` 16 → 1); GC ve JIT thread sayısı, `ForkJoinPool`
paralelliği ona göre kurulur. Ölçüm (Doğrulama): 500m sınırda açılış 1,5 kat uzadı (inventory 95–102 s → 142–148 s), cgroup
2 318 periyodun 2 075'inde kısıldı (250 s kısılma), Gatling'de 1 057 isteğin 1 038'i gateway'den 502/504 döndü ve liveness
probe'u zaman aşımına düşünce kopya yeniden başladı (exit 143). Bu yüzden CPU sınırı konmaz; istek 250m (boşta 10–30m, yükte
inventory 2–3 çekirdek; zamanlayıcıya makul bir pay, düğüm dolunca komşular adil paylaşır). `-XX:ActiveProcessorCount`
verilmez: düğümün işlemci sayısı ortamdan ortama değişir, JVM'in gördüğü doğru sayıdır. Pod QoS sınıfı Burstable
(bellek isteği = sınır, CPU isteği < sınırsız); bellek baskısında önce BestEffort pod'lar atılır.

### 2. Bellek: istek sınıra eşit, 768Mi; hesaplayıcı kalır, girdileri ölçümle

Bellek isteği sınıra eşittir: zamanlayıcı JVM'in gerçekten kullanacağı yeri ayırır, düğüm dolunca kopya "isteğinden fazla
kullanan" sayılıp ilk atılanlardan olmaz. Sınır 768Mi kalır (ölçüm: boşta çalışma kümesi 300–430 MiB, yükte inventory
454 MiB; 512Mi denemesi için Doğrulama).

**Heap'i hesaplayıcı belirler, yüzde değil.** Paketo'nun hesaplayıcısı kapatılamaz (değişkeni yok) ve `-Xmx` yazdığı için
`-XX:MaxRAMPercentage` anlamsız kalır (`-Xmx` yüzdeyi ezer). Hesaplayıcının mantığı doğru: heap "kalan"dır, heap dışı
bölgeler önce ayrılır; yüzde yaklaşımı heap dışını tahmin etmeye zorlar. Yanlış olan girdileriydi; girdiler Kubernetes'te
yük altında ölçüldü; sınıf payı ve kod önbelleği imajın varsayılanı (build-logic `reservation.container-image`, Paketo
`BPE_DEFAULT_*` ve `BPE_APPEND_*`, ortam ezebilir), thread sayısı chart ve compose'tan:

| Girdi | Varsayılan | Ölçülen | Seçilen |
|---|---|---|---|
| `BPL_JVM_THREAD_COUNT` (× `-Xss1M`) | 250 | platform thread en çok 35 (sanal thread'ler) | **50**, chart `global.env` ve compose'tan (aşağıda neden) |
| Yüklenen sınıf (metaspace = 14 MB + 5 800 B × sınıf) | jar'lardan sayılan × %35 (inventory 24 749) | `jvm.class.count` 28 304 (%14 fazla); metaspace 143 MB, sınır 150 MB | **`BPL_JVM_CLASS_ADJUSTMENT=120%`** → 29 699, sınır 178 MB |
| `-XX:ReservedCodeCacheSize` | 240M | kod önbelleği en çok 29 MB (gateway), 20 MB (servisler) | **96M** (`JAVA_TOOL_OPTIONS`) |
| `-XX:MaxDirectMemorySize` | 10M | — | 10M kalır |

Sonuç 768Mi'de: heap 124 MB → **434 MB** (`-Xmx444799K`), metaspace 178 MB. Hesaplayıcı `JAVA_TOOL_OPTIONS`'taki kullanıcı
bayrağını hesaba katar ve yeniden yazmaz (Doğrulama: pod logundaki satırda kod önbelleği yok, heap ona göre). Kubernetes'in
verdiği `JAVA_TOOL_OPTIONS` imajın eklediklerine (`BPE_APPEND`) **eklenir**, ezmez: CNB launcher'ı `.append` dosyasını
sürecin ortamındaki değere ekler; ephemeral konteynerle `/proc/1/environ` okunarak doğrulandı. $1 Thread sayısı imajdan verilemedi: `BPE_DEFAULT_BPL_JVM_THREAD_COUNT` yazıldı
ama Spring Boot buildpack'i (`web-application-type` katmanı) aynı değişkene kendi `.default` dosyasını sonraki katmanda yazar ve
kazanır (yeniden alınan imajda hesaplayıcı 250 saydı, sınıf payı ve kod önbelleği uygulandı); `BPE_BPL_JVM_THREAD_COUNT`
`.override` olurdu ve ortamın elini bağlardı. Değer umbrella chart'ın `global.env` varsayılanı ve compose.apps'in ortak
bloğu oldu; imajda yalnızca kimsenin ezmediği iki girdi kaldı. Heap'in başlangıcı (`-Xms`) verilmez: hesaplayıcı yalnızca üst
sınır yazar, heap ihtiyaçla büyür; GC'nin bu davranışı step-06.9'da. Paketo 1 GB altındaki konteynerde uyarıyor: ilerideki sürüm "low memory profile" uygulayacak (`BPL_LOW_MEMORY_PROFILE_DISABLED=true` ile kapatılır); builder yükseltilince hesaplayıcı satırı yeniden okunur.

### 3. Helm: ortam başına `global.resources`, `global.startupFailureThreshold`, `global.env`

`values-<ortam>.yaml` kaynakları verir (test ve dev 250m/768Mi; prod örnek 500m/1Gi, step-05.13'te gerçeğiyle); servis
kendi `resources`'ıyla ezebilir; ikisi de yoksa library chart'ın varsayılanı. `startupProbe` eşiği 36 → **60** (5 dakika):
on JVM birlikte açılırken Spring 170 s'de başladı, kopyalar 156–186 s'de hazır oldu; 36 × 5 = 180 s kıl payıydı, CPU dar
bir düğümde yetmezdi. `global.env` JVM değişkenlerini bütün servislere geçirir (servisin `env`'i aynı adı ezer).

### 4. Bağlantı bütçesi: PostgreSQL `max_connections=200`

Her kopya Hikari ile 10 bağlantı tutar (`maximumPoolSize` varsayılanı, `minimumIdle` ona eşit; sanal thread'ler havuzu
büyütmez, veritabanı tarafı darboğaz). Test ortamı: 4 veritabanı servisi × 2 kopya × 10 = 80 + Keycloak ayrı veritabanında.
Rolling update (maxSurge 1, maxUnavailable 0) her servise geçici üçüncü kopya ekler: 120 > 100 ve yeni kopyalar `FATAL:
remaining connection slots are reserved for roles with the SUPERUSER attribute` ile açılamadı (exit 1, CrashLoopBackOff'a
giden yeniden başlatmalar; rollout 293 s). Karar: PostgreSQL `max_connections=200` (compose ve Helm `postgres.settings`,
Keycloak'ın veritabanı ayrı) ve bütçe formülü:

```
max_connections ≥ Σ_servis (kopya + maxSurge) × maximumPoolSize + superuser_reserved_connections (3) + yedek (bakım, pg_stat)
test: 4 × 3 × 10 + 3 + ~10 = 133 ≤ 200
```

Havuzu küçültmek (10 → 5) yerine sınırı büyütmek seçildi: havuz boyutu yükle ölçülmedi (step-07'de sorgu yolu), bağlantı
başına sunucu belleği birkaç MB ve 200 bağlantı küçük bir sunucuda da sorunsuz. Canlı denemede `max_connections=200` ile
aynı rollout 148 s sürdü, yeniden başlatma olmadı. **AWS'de:** RDS'te `max_connections` parametre grubundan gelir ve örnek
belleğinden türer (`LEAST({DBInstanceClassMemory/9531392}, 5000)`); formül kopya sayısıyla birlikte oraya yazılır ya da RDS
Proxy havuzu paylaştırır.

### 5. Gözlem

`Reservation: JVM` panosuna iki panel: JVM'in toplam committed ve kullanılan belleği konteyner sınırına karşı (sınır pano
değişkeni, varsayılan 768 MiB; çalışma kümesi JVM havuzlarının üstündedir, fark yerel bellektir) ve platform thread sayısı
`BPL_JVM_THREAD_COUNT` çizgisine karşı. Konteyner düzeyi (çalışma kümesi, kısılma) Prometheus'ta yok: cluster'da
metrics-server ve kube-state-metrics kurulmadı, kubelet 1.36'nın cAdvisor ucu `container_cpu_cfs_*` metriklerini vermiyor;
ölçüm kubelet'in `stats/summary` özeti ve cgroup `cpu.stat` ile (el kitabı `infra/k8s/README.md`, "Kaynaklar ve JVM
belleği"). AWS'de Container Insights ya da kube-prometheus-stack bu boşluğu doldurur; burada bilinçli olarak kurulmadı.

### 6. Doğrulama yolu

kind'da `terraform apply` (test), Gatling `SameSlotHoldSimulation` gateway üzerinden (500 eşzamanlı tutma + 50 okuma),
her değişkende: pod logundaki hesaplayıcı satırı, Spring'in `Started ... in` süresi ve konteyner başlangıcı → Ready, kubelet
çalışma kümesi ve CPU, cgroup kısılma, Prometheus heap/metaspace/kod önbelleği/thread/GC, Gatling yüzdelikleri.

### Sonuçlar

* İyi: heap 3,5 kat büyüdü, aynı sınırda; metaspace sınıra dayanmıyor; CPU kararı ölçümle; rolling update bağlantı sınırına
  çarpmıyor; sonraki JVM adımlarının karşılaştıracağı taban (açılış, çalışma kümesi, p99, GC) yazılı.
* İyi: ayarlar tek yerden (imaj varsayılanları, umbrella values) ve ortam ezebilir.
* Kötü: ölçüm Docker Desktop'taki kind'da, Gradle ve Gatling aynı makinede: mutlak sayılar gürültülü (aynı yük iki koşuda
  p95 8,9 s ve 2,3 s verdi), karşılaştırmalar aynı oturumda ve aynı sırayla yapılmalı. İstemci tarafı 500 eşzamanlı
  bağlantıda Docker port eşlemesi bir kısmını reddetti (`Connection refused` 253–338); sunucu metrikleri yalnızca gelen
  isteği sayar.
* Kötü: CPU sınırsız pod komşularını etkileyebilir; düğüm başına kopya sayısı ve istekler bunu dengeler (prod'da ölçülür).
* Kötü: konteyner metrikleri Grafana'da yok; kubelet ve cgroup elle okunur.

### Doğrulama

Kubernetes 1.36.4 (kind, 2 işçi düğüm), Docker Desktop 16 vCPU / 15,5 GiB; her servisten iki kopya; tarih 2026-12-20.

| Değişken | Açılış (Spring `Started`, s) | Boşta çalışma kümesi (MiB) | Hesaplayıcı | Gatling (1 058 istek) | Not |
|---|---|---|---|---|---|
| Temel: 768Mi, CPU sınırı yok, 250 thread | gateway 67–69, servisler 131–143, inventory 168–170 (on JVM + cluster kurulumu) | gateway 301, servisler 375–422 | `-Xmx120580K`, metaspace 150 MB, kod 240M | p50 2,3 s, p95 8,9 s, p99 10 s; 502 ×5, refused 338 | GC inventory 66 duraklama / 32,7 s (90 s pencere); heap en çok 69 MiB |
| Temel, yalnızca yeniden başlatma | gateway 19–36, servisler 32–72, inventory 95–102 (beş JVM birlikte) | — | aynı | — | rollout 293 s; booking/payment/notification 2–3 kez çöktü: PostgreSQL bağlantı sınırı |
| `BPL_JVM_THREAD_COUNT=50`, `max_connections=200` | gateway 13–26, servisler 39–56, inventory 41–82 | gateway 293–301, servisler 361–407 | `-Xmx325380K` | p50 3,1 s, p95 6,4 s, p99 8,1 s; refused 38 | rollout 148 s, yeniden başlatma yok; GC inventory 96 / 28 s |
| + CPU sınırı 500m | gateway 42–45, servisler 92–102, inventory 142–148 | gateway 295–327, servisler 333–420 | aynı | 1 038 / 1 057 KO: 502 ×770, 504 ×9, refused 259; p50 6,6 s, p99 13,9 s | `jvm_cpu_count` 1; cgroup 2 318 periyot / 2 075 kısılmış / 250 s; liveness zaman aşımı, inventory exit 143 |
| + `BPL_JVM_CLASS_ADJUSTMENT=120%`, `ReservedCodeCacheSize=96M`, CPU sınırı yok (**seçilen**) | gateway 24–28, servisler 39–49, inventory 41–54 | gateway 307–320, servisler 370–407 | `-Xmx444799K`, metaspace 178 MB | p50 0,41 s, p95 2,3 s, p99 2,5 s; 502 yok, refused 253 | GC inventory 10 / 0,36 s; heap en çok 60 MiB; yükte inventory 442 MiB, gateway 345 MiB |
| Seçilen ayarlar, sınır 512Mi | gateway 16–20, servisler 33–38, inventory 37–41 | gateway 258–265, servisler 342–401 | inventory `-Xmx182655K`, gateway `-Xmx230663K`; metaspace 178 MB | p50 0,19 s, p95 2,6 s, p99 3,0 s; 502 yok, refused 200 | yükte inventory 459 MiB (sınıra 53 MiB kaldı), yeniden başlatma yok; GC inventory 0,43 s; çalışır ama pay dar, 768Mi kalır |
| Seçilen ayarlar, sınır 384Mi (kır ve gör) | inventory boşta çöktü | gateway 297–325, diğerleri 308–317, inventory 162–194 (yeniden başlarken) | inventory `-Xmx51583K` (384 − 50 − 178 − 96 − 10), gateway 384 − 50 − 134 − 96 − 10 ≈ 94 MB | 1 057 isteğin 1 050'si KO: 502 ×744, refused 306 | inventory Quartz cluster'ı açılırken `Terminating due to java.lang.OutOfMemoryError: Java heap space`, exit 3 (`-XX:+ExitOnOutOfMemoryError`), iki kopya da yeniden başladı; diğer servisler 50–94 MB heap'le boşta ayakta kaldı |

Compose'daki 06.5 koşusuyla karşılaştırma: gateway üzerinden p95 2,1–2,2 s, p99 2,2 s; seçilen ayar kind'da aynı
mertebede. Chart denetimi (`check-charts.sh`: lint, üç ortam render, kubeconform) ve Terraform testleri geçti; smoke (iz, metrik ve profil
denetimleriyle) seçilen ayarlarla kind'da geçti, hesaplayıcı her pod'da `Thread Count: 50` yazdı.

## Seçeneklerin Artıları ve Eksileri

### CPU sınırı yok, yalnızca istek (seçilen)

* İyi: kısılma yok; JVM düğümün işlemcilerini görür, GC ve JIT paralel; açılış kısa.
* İyi: istek zamanlayıcıya pay verir, komşular `cpu.shares` ile adil paylaşır.
* Kötü: tek pod düğümü doyurabilir; istekler ve kopya sayısıyla dengelenir. Guaranteed QoS yok (bellek için zaten istek = sınır).

### İstek = sınır (Guaranteed)

* İyi: öngörülebilir pay, static CPU manager ile çekirdek sabitleme mümkün.
* Kötü: ölçüm 500m'de JVM'i tek işlemciye düşürdü; yeterince büyük bir sınır (2–4) düğüm kapasitesini boşa ayırır. Patlamalı
  yük (500 eşzamanlı tutma) için pahalı.

### Hesaplayıcısız, `-XX:MaxRAMPercentage`

* İyi: JVM'in kendi ergonomisi, tek bayrak, sınır değişince heap kendiliğinden ölçeklenir.
* Kötü: Paketo'nun hesaplayıcısı kapatılamaz ve `-Xmx` yazar; yüzde etkisiz kalır. Heap dışı bölgeleri elle tahmin etmek
  gerekir; %75 gibi bir yüzde 768Mi'de 576 MB heap + 178 MB metaspace + 96 MB kod > sınır, OOMKilled.

### Elle `-Xmx`

* İyi: kesin.
* Kötü: sınır ortam başına değişince her yerde elle değişir; hesaplayıcı yine de kalan bölgeleri yazar ve uyarır.

### Bağlantı: havuzu küçültmek (10 → 5)

* İyi: PostgreSQL ayarı değişmez; boşta bağlantı azalır.
* Kötü: yük altında bağlantı bekleme (Hikari 30 s zaman aşımı, ADR-0027'nin gecikme bulgusu) ölçülmeden riske girer; sorgu
  yolu step-07'de. Sunucu sınırını büyütmek ucuz ve ölçülebilir.

## Ek Bilgiler

* Kubernetes kaynak yönetimi ve QoS: <https://kubernetes.io/docs/concepts/configuration/manage-resources-containers/>,
  <https://kubernetes.io/docs/concepts/workloads/pods/pod-qos/>
* CFS kotası ve kısılma tartışması: <https://github.com/kubernetes/kubernetes/issues/67577>
* JDK konteyner desteği, `cpu.shares` artık sayılmıyor (JDK 19+): <https://bugs.openjdk.org/browse/JDK-8281571>
* Microsoft, Kubernetes'te Java için konteyner ayarları (CPU sınırı, bellek): <https://learn.microsoft.com/en-us/azure/developer/java/containers/kubernetes>
* Paketo, çalışma zamanında JVM yapılandırması ve memory calculator değişkenleri: <https://paketo.io/docs/howto/java/#configure-the-jvm-at-runtime>,
  <https://github.com/paketo-buildpacks/bellsoft-liberica#configuration>; hesaplayıcı kaynak kodu:
  <https://github.com/paketo-buildpacks/libjvm/blob/main/helper/memory_calculator.go>
* CNB, ortam değişkeni değiştirme kuralları (`.append`, `.default`): <https://github.com/buildpacks/spec/blob/main/buildpack.md#environment-variable-modification-rules>
* Sanal thread'ler: <https://openjdk.org/jeps/444>
* HikariCP havuz boyutu: <https://github.com/brettwooldridge/HikariCP/wiki/About-Pool-Sizing>
* PostgreSQL `max_connections`, `superuser_reserved_connections`: <https://www.postgresql.org/docs/18/runtime-config-connection.html>
* Amazon RDS PostgreSQL `max_connections` varsayılanı: <https://docs.aws.amazon.com/AmazonRDS/latest/UserGuide/CHAP_Limits.html#RDS_Limits.MaxConnections>
* İlgili: ADR-0022 (veritabanı), ADR-0049 (imaj, hesaplayıcı bulgusu), ADR-0050 (chart, probe'lar), ADR-0051 (ısınma),
  ADR-0062 (JVM metrikleri), ADR-0063 (profil); issue #40; sonraki: step-06.9 (GC), step-06.10 (Leyden), step-06.11 (native, CRaC).
* **Güncelleme (2026-12-21, [ADR-0066](0066-cop-toplayici-secimi.md)):** bu ADR'nin Kubernetes ölçümleri bayraksız pod'un
  çöp toplayıcısıyla alındı ve o toplayıcı G1 değil **Serial**'dır (768Mi'de JVM "server-class machine" değildir; eşik 2 işlemci
  ve 1792 MB). Metindeki "G1" ifadeleri bu notla okunur. step-06.9'dan sonra servisler Generational ZGC ve yüzde 20 head room ile
  koşar (heap 434 → 281 MB); açılış, çalışma kümesi ve p99 karşılaştırması ADR-0066 tablosunda.
* **Güncelleme (2026-12-21, [ADR-0072](0072-kafka-avro-olaylar-bildirim.md)):** bağlantı bütçesine kayıt servisi girer: Apicurio'nun havuzu varsayılan 20 yerine
  2-10 (`APICURIO_DATASOURCE_JDBC_*`, compose ve Helm). notification-service (veritabanı servisi) zaten hesabın içindeydi.
  Kafka (640Mi, heap 256 MB), kayıt servisi (512Mi) ve Mailpit (64Mi) kind düğümünün belleğine eklenir.
* **Güncelleme (2026-12-22, [ADR-0073](0073-baglanti-ve-istemci-ayarlari.md)):** havuz boyutu artık ölçüldü ve platformdan
  gelir (`maximum-pool-size` 10, `minimum-idle` 10; Helm `global.datasource.poolSize` ortam başına ezer); bütçe formülü
  `check-charts.sh`'te denetlenir (`global.datasource.maxConnections`, dev ve test'te `postgres.settings`'le aynı). Collector'a
  CPU sınırı kondu: bu ADR'nin "CPU sınırı yok" kararı servisler (JVM) içindir, Collector'da sınırsız CPU bellek baskısında
  düğümü yedi (ADR-0073 bulgusu).
