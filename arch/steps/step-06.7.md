# step-06.7: JVM ve Kubernetes kaynakları (istek ve sınırlar, bellek dağılımı, startupProbe)

**Konu:** Servislerin Kubernetes'teki kaynakları ve JVM'in bellek dağılımı ölçülerek seçilir; CPU sınırı kararı, Paketo
memory calculator'ın girdileri, `startupProbe` eşiği ve yoldan çıkan bir bulgu: PostgreSQL bağlantı bütçesi.
**ADR:** [ADR-0064](../adr/0064-kubernetes-kaynaklari-jvm-bellek-dagilimi.md). **Issue:** #40. **Önceki:** step-06.6 (APM,
ölçüm araçları), step-05.9 (imaj ve hesaplayıcı bulgusu), step-05.10 (chart). **Sonraki:** step-06.8 (Modern Java),
step-06.9 (GC), step-06.10 (Leyden), step-06.11 (native image, CRaC): hepsi bu adımın sayılarıyla karşılaştırılır.

## Bu adımda ne yaptık?

Önce tarama: chart'ta kaynaklar tek varsayılandı (100m / 768Mi, sınır 768Mi, CPU sınırı yok), probe'lar vardı, metrics-server
ve cAdvisor hiç kullanılmamıştı; step-05.9 hesaplayıcının 768 MB'ta heap'e ~124 MB bıraktığını yazmış, `BPL_JVM_THREAD_COUNT`
kararını yük altına ertelemişti. Ölçüm kind'da (test ortamı, her servisten iki kopya), Gatling gateway üzerinden koştu;
her değişkende hesaplayıcı satırı, açılış süresi, çalışma kümesi, cgroup kısılması ve JVM metrikleri alındı.

Kararlar ve değişiklikler:

* **CPU sınırı yok, istek 250m.** 500m sınır JVM'e tek işlemci gösterdi (`jvm_cpu_count` 16 → 1), açılışı 1,5 kat uzattı,
  yük altında kopyayı liveness zaman aşımıyla yeniden başlattı. `-XX:ActiveProcessorCount` verilmez.
* **Bellek isteği sınıra eşit, 768Mi; hesaplayıcı kalır, girdileri ölçümle.** `BPL_JVM_THREAD_COUNT=50` chart ve
  compose'tan (platform thread en çok 35; sanal thread'ler; imajdan verilemedi, Kır ve gör 10), imajın varsayılanları
  (build-logic) `BPL_JVM_CLASS_ADJUSTMENT=120%` (inventory 28 304
  sınıf yükledi, hesaplayıcı 24 749 saymıştı; metaspace 143/150 MB'a dayanmıştı), `-XX:ReservedCodeCacheSize=96M` (en çok
  29 MB kullanıldı). Heap 124 MB → 434 MB, metaspace 150 → 178 MB. `MaxRAMPercentage` seçilmedi: hesaplayıcı kapatılamaz ve
  `-Xmx` yazar.
* **Helm:** `global.resources` ortam başına (`values-test/dev/prod.yaml`), `global.startupFailureThreshold` 60 (on JVM birlikte
  açılırken 170 s ölçüldü; 36 × 5 s kıl payıydı), `global.env` JVM değişkenlerini bütün servislere (çalışma zamanı
  `JAVA_TOOL_OPTIONS` imajınkine eklenir; ephemeral konteynerle doğrulandı).
* **PostgreSQL `max_connections=200`** (compose ve Helm) ve bağlantı bütçesi formülü: rolling update'in geçici kopyaları
  100 bağlantıyı doldurmuş, yeni kopyalar açılamamıştı.
* **Gözlem:** JVM panosuna "toplam committed ve konteyner sınırı" ile "platform thread sayısı ve `BPL_JVM_THREAD_COUNT`"
  panelleri; el kitabına ölçüm komutları (kubelet `stats/summary`, cgroup `cpu.stat`, hesaplayıcı satırı).

| Dosya | Ne |
|---|---|
| `infra/build-logic/.../reservation.container-image.gradle.kts` | `BPE_DEFAULT_BPL_JVM_CLASS_ADJUSTMENT=120%`, `-XX:ReservedCodeCacheSize=96M` (thread sayısı neden burada değil: yorum) |
| `infra/compose.apps.yaml` | ortak blokta ve gateway'de `BPL_JVM_THREAD_COUNT=50` |
| `infra/helm/reservation-lib/templates/_deployment.tpl`, `_configmap.tpl`, `_helpers.tpl` | `global.resources` ve `global.startupFailureThreshold` sırası, `global.env`, varsayılan istek 250m |
| `infra/helm/reservation/values*.yaml` | ortam başına kaynaklar, eşik 60, `global.env.BPL_JVM_THREAD_COUNT=50` |
| `infra/helm/reservation-infra/values.yaml`, `infra/compose.yaml` | PostgreSQL `max_connections=200` |
| `infra/lgtm/grafana/dashboards/jvm.json` | iki panel, `limit_mib` değişkeni |
| `infra/k8s/README.md` | "Kaynaklar ve JVM belleği": ölçüm ve deneme komutları; values tablosu |
| `arch/adr/0064-...md`, ADR-0022/0049/0050 güncelleme notları, indeks, roadmap, README, testing.md | karar ve ölçümler |

## Öğrenilecekler

### Hesaplayıcının matematiği

Heap = sınır − thread × yığın − kod önbelleği − metaspace − doğrudan bellek. 768 MB'ta varsayılanlarla 768 − 250 − 240 − 150 −
10 = 118 MB. Üç girdi ölçümle değişince 768 − 50 − 96 − 178 − 10 = 434 MB. Hesaplayıcı `JAVA_TOOL_OPTIONS`'ta gördüğü bayrağı
yeniden yazmaz, hesaba katar; metaspace'i jar'lardaki sınıfları sayıp %35'ini "yüklenecek" varsayarak tahmin eder;
`BPL_JVM_CLASS_ADJUSTMENT=120%` bu sayıyı çarpar (`20%` yazmak beşte bire düşürür!).

### Sınır, JVM'in gördüğü dünyadır

CPU sınırı varsa JVM işlemci sayısını kotadan türetir (500m → 1): GC thread'leri, JIT derleyici thread'leri, ortak
`ForkJoinPool` ona göre kurulur. İstek (`cpu.shares`) JDK 19'dan beri sayılmaz. Bellek sınırı da öyle: hesaplayıcı cgroup
sınırını okur, `-Xmx` oradan çıkar. Aynı imaj compose'da `mem_limit`, kind'da `limits.memory` ile farklı heap alır.

### Kısılma görünmez bir gecikmedir

CFS kotası dolunca konteyner periyot sonuna kadar durur; CPU kullanımı "düşük" görünürken istekler bekler. 500m'de 2 318
periyodun 2 075'i kısıldı ve 250 s beklendi; sunucu histogramı bunu süre olarak gösterir ama nedenini söylemez, cgroup
`cpu.stat` söyler. kubelet 1.36'nın cAdvisor ucu bu metriği vermiyor; metrics-server da yok: kubelet'in `stats/summary`'si
ve düğümdeki cgroup dosyası okunur.

### Rolling update'in gizli maliyeti: bağlantılar

maxSurge 1 her servise geçici bir kopya ekler; her kopya havuzunu açılışta doldurur (Hikari `minimumIdle` =
`maximumPoolSize`). 4 × 3 × 10 = 120 > 100: yeni kopya "connection slots are reserved" ile çöker, eskisi sağlıklı kalır,
rollout uzar. Bütçe formülü ADR'de; aynı hesap AWS'de RDS parametre grubuna gider.

### Java özellikleri

* Sanal thread'ler (JEP 444): Tomcat'in işleyicileri sanal; platform thread sayısı 16–35 arasında kaldı. Hesaplayıcının
  "thread sayısı" platform thread'leridir; sanal thread'in yığını heap'te yaşar.
* `-XX:+ExitOnOutOfMemoryError` Paketo'nun varsayılanı: heap biterse süreç çıkar, Kubernetes yeniden başlatır.
* `jvm.cpu.count` (OTel runtime-telemetry) JVM'in gördüğü işlemci sayısını verir: kota kararının en hızlı kanıtı.

## Kendin dene

```bash
# 1. Cluster (test: her servisten iki kopya) ve Prometheus:
cd infra/terraform/kind && terraform apply -auto-approve && cd -
kubectl port-forward -n reservation service/lgtm 9090:9090 &
# 2. Hesaplayıcının bölüşümü (ilk log satırları) ve JVM'in gördüğü işlemci:
kubectl logs -n reservation deploy/inventory-service | grep -m1 "Calculated JVM Memory"
curl -sG --data-urlencode 'query=jvm_cpu_count' localhost:9090/api/v1/query | jq '.data.result[] | [.metric.service_instance_id, .value[1]]'
# 3. Çalışma kümesi ve CPU (metrics-server yok; Git Bash'te MSYS_NO_PATHCONV=1):
MSYS_NO_PATHCONV=1 kubectl get --raw /api/v1/nodes/reservation-worker/proxy/stats/summary \
  | jq -r '.pods[] | select(.podRef.namespace=="reservation") | "\(.podRef.name) \((.memory.workingSetBytes/1048576)|floor)Mi \((.cpu.usageNanoCores/1e6)|floor)m"'
# 4. Yük (gateway üzerinden) ve Grafana "Reservation: JVM" → committed / sınır, platform thread, GC panelleri:
cd infra/load-tests && ./gradlew gatlingRun --simulation com.reservation.loadtest.inventory.SameSlotHoldSimulation -Ploadtest.baseUrl=http://localhost:8080
# 5. Bir girdiyi dene, geri al (kalıcısı values-<ortam>.yaml global.env ya da build-logic):
kubectl set env -n reservation deployment/inventory-service BPL_JVM_THREAD_COUNT=250   # heap 434 → ~230 MB
kubectl set env -n reservation deployment/inventory-service BPL_JVM_THREAD_COUNT-
```

## Ölçüm

Kod değişmedi (build-logic ortam değişkenleri, chart, pano, doküman); birim ve entegrasyon sayıları step-06.6 ile aynı
(platform 388 / 111). Chart denetimi (`infra/k8s/check-charts.sh`) ve `terraform test` geçti. Kubernetes ölçümleri ADR-0064
Doğrulama tablosunda; özet:

| Değişken | Açılış (inventory, s) | Heap (`-Xmx`) | Gatling p95 / p99 | Not |
|---|---|---|---|---|
| Temel (250 thread, 240M kod) | 95–102 (yeniden başlatma), 168–170 (cluster kurulumu) | 118 MB | 8,9 s / 10 s, 502 ×5 | GC inventory 32,7 s / 90 s |
| 50 thread | 41–82 | 318 MB | 6,4 s / 8,1 s | rollout 148 s, `max_connections=200` ile çökme yok |
| + CPU sınırı 500m | 142–148 | 318 MB | 1 038 / 1 057 KO | `jvm_cpu_count` 1, %90 periyot kısıldı |
| **Seçilen** (50 thread, %120 sınıf, 96M kod) | 41–54 | 434 MB | 2,3 s / 2,5 s, 502 yok | GC inventory 0,36 s / 90 s |
| Seçilen, sınır 512Mi | 37–41 | 178 MB | 2,6 s / 3,0 s, 502 yok | yükte inventory 459 / 512 MiB; çalışır, pay dar | | | |

## Kır ve gör

Her deney gerçekten çalıştırıldı:

1. **Rolling update PostgreSQL'i doldurdu:** yalnızca `rollout restart` sonrası booking, payment ve notification'ın yeni
   kopyaları 20–33 saniyede exit 1 ile çöktü (2–3 kez); logda `FATAL: remaining connection slots are reserved for roles
   with the SUPERUSER attribute`, `pg_stat_activity` 99/100 (booking 30, diğerleri 20'şer). Her kopya 10 bağlantı; maxSurge'ün
   geçici kopyalarıyla 120. `max_connections=200` canlı patch edildi, aynı rollout 293 s'den 148 s'ye indi, çökme yok.
2. **CPU sınırı 500m:** JVM tek işlemci gördü; açılış inventory 95–102 → 142–148 s; cgroup `cpu.stat` 2 318 periyodun
   2 075'i kısılmış (250 s); Gatling'de 1 057 isteğin 1 038'i KO (gateway 502 ×770, 504 ×9: 10 s proxy süresi doldu), p99
   13,9 s; liveness probe'u zaman aşımına düşünce inventory kopyası yeniden başladı (exit 143). cAdvisor'da `container_cpu_cfs_*`
   yoktu (kubelet 1.36 yalnızca usage/user/system/load verir); kısılma düğümdeki cgroup dosyasından okundu.
3. **Metaspace sınıra dayanmıştı:** inventory `jvm.class.count` 28 304, hesaplayıcı 24 749 saymış ve 150 MB vermişti; ölçülen
   metaspace 143 MB. `BPL_JVM_CLASS_ADJUSTMENT=120%` ile sınır 178 MB. Yanlış yazım tuzağı: `20%` çarpandır, sınıf sayısını
   beşte bire düşürür.
4. **Çalışma zamanı `JAVA_TOOL_OPTIONS` imajınkini ezer mi?** Helm ile `-XX:ReservedCodeCacheSize=96M` verildi; ephemeral
   konteyner (`kubectl debug --target`) `/proc/1/environ`'da hem bu bayrağı hem imajın eklediği `-XX:+UseCompactObjectHeaders`
   ve `--enable-native-access`'i gösterdi: CNB launcher'ı `.append`'i sürecin ortamına ekler. Hesaplayıcı satırında kod önbelleği
   yok, heap ona göre (`-Xmx444799K`): kullanıcı bayrağı hesaba katıldı, yeniden yazılmadı.
5. **Gatling'in `Connection refused`'ları servisten değil:** her koşuda 38–338 istek istemcide `ConnectException` aldı; gateway
   ve inventory loglarında karşılığı yok, Prometheus yalnızca gelen istekleri saydı. 500 eşzamanlı bağlantı Docker Desktop'ın
   kind port eşlemesinden geçiyor; sunucu metrikleri karşılaştırma için, istemci sayıları makine için.
6. **İlk koşuda 502'ler soğuk JVM'den:** yüklemenin ilk 5 saniyesinde gateway'in 10 s'lik proxy süresi doldu (5 istek 502);
   inventory JIT'siz ve 118 MB heap'le GC'de 32,7 s harcadı. Seçilen ayarlarla aynı yükte GC 0,36 s, 502 yok. Isınma ve AOT
   cache step-06.10'un konusu; bu sayılar oranın tabanı.
7. **Git Bash yol çevirisi `/api/...`'yi bozdu:** `kubectl get --raw /api/v1/nodes/...` `NotFound` döndü; `-v=6` isteğin
   `/Program Files/Git/api/v1/...`'ye gittiğini gösterdi. `MSYS_NO_PATHCONV=1`. Aynı şekilde kubectl çıktısındaki satır sonu
   `\r` cgroup yolunu bozdu (`burstable\r.slice`); `tr -d '\r'`.
8. **Sınır 512Mi:** hesaplayıcı 512 − 50 − 178 − 96 − 10 = 178 MB heap verdi (`-Xmx182655K`), açılış 33–41 s, Gatling p95 2,6 s, 502 yok; ama yükte inventory'nin çalışma kümesi 459 MiB'ye çıktı: sınıra 53 MiB kaldı. JVM havuzlarının toplamı (heap 63 + metaspace 143 + kod 20 + CCS 32 ≈ 260 MiB) ile çalışma kümesi arasındaki ~200 MiB yerel bellektir (thread yığınları, GC yapıları, JIT, Netty ve Lettuce tamponları, Pyroscope'un async-profiler'ı, zip/jar eşlemeleri). 512Mi çalışır, 768Mi'de pay var; dev tek kopya olsa da aynı sınır kalır.
$1
10. **`BPE_DEFAULT_BPL_JVM_THREAD_COUNT` imajda işe yaramadı:** yeniden alınan imajla kind'da hesaplayıcı satırı `Thread Count: 250`
    dedi; sınıf payı (21 223 = 17 686 × 1,2) ve kod önbelleği uygulanmıştı. İmaj dışa aktarılıp env dosyaları listelendi:
    `environment-variables/env.launch/BPL_JVM_THREAD_COUNT.default` bizimki, bir de
    `spring-boot/web-application-type/env.launch/BPL_JVM_THREAD_COUNT.default` Spring Boot buildpack'inin (servlet için 250,
    reaktif için 50); sonraki katman kazanır. `BPE_BPL_JVM_THREAD_COUNT` `.override` yazar ve Kubernetes'in verdiği değeri de
    ezerdi. Değer chart'ın `global.env` varsayılanına ve compose.apps'in ortak bloğuna (gateway'de yinelenerek, Kır ve gör
    step-06.6/5) taşındı; `terraform apply` sonrası hesaplayıcı 50 saydı.