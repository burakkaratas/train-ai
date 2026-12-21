# step-06.9: Çöp toplayıcı seçimi: Serial'dan Generational ZGC'ye, ölçerek

**Konu:** Servislerin çöp toplayıcısı. Adım "G1 mi ZGC mi" sorusuyla başladı, ilk ölçüm pod'ların hiç G1 koşmadığını
gösterdi: 768Mi'lik konteynerde JVM kendini "server-class machine" saymaz ve Serial seçer. Karar Generational ZGC,
Helm values'tan, hesaplayıcıya yüzde 20 head room ile. **ADR:** [ADR-0066](../adr/0066-cop-toplayici-secimi.md). **Issue:** #51.
**Önceki:** [step-06.7](step-06.7.md) (kaynaklar ve ölçüm tabanı), [step-06.8](step-06.8.md). **Sonraki:** step-06.10 (Leyden
AOT cache; eğitim koşusu bu GC bayrağıyla yapılmak zorunda), step-06.11 (native image, CRaC).

## Bu adımda ne yaptık?

Önce tarama: chart'ta ve imajda GC bayrağı yoktu; issue ve ADR-0064 "servisler G1 ile çalışıyor" diye yazıyordu. Prometheus
`jvm_gc_name` etiketi `Copy` ve `MarkSweepCompact` gösterdi: Serial. İmajın JVM'iyle doğrulandı: `-Xlog:gc -version` 768M
sınırda `Using Serial`, 2g sınırda `Using G1`. HotSpot "server-class" için en az 2 işlemci ve 1792 MB ister; pod 16 işlemci
görür ama 768Mi görür. Dolayısıyla step-06.7 ve step-06.8'in bütün sayıları Serial GC'nin sayılarıdır (ADR-0064 ve
ADR-0065'e not).

Kararlar (kullanıcıyla; ADR-0066):

* **Bayrak Helm values'ta**, imajda değil: `global.env.JAVA_TOOL_OPTIONS: "-XX:+UseZGC"` ve `BPL_JVM_HEAD_ROOM: "20"`; lib
  chart her servisin ConfigMap'ine yazar, servis kendi `env`'iyle ezebilir; compose aynı iki satır. Aynı imaj bayraksız
  Serial, bayrakla ZGC açar; iki GC'yi karşılaştırmak `kubectl set env` ile 15 dakikadır.
* **Tek GC** bütün servislere; servis başına fark için yer var, gerekçe yok.
* **Toplayıcı Generational ZGC** (JEP 439; JDK 25'te `-XX:+UseZGC` kuşaklı ZGC demektir, kuşaksız mod JEP 490 ile kalktı).
  İlk tur dört toplayıcıyı hesaplayıcının 434 MB heap'iyle denedi: G1 geçti, ZGC ve Shenandoah bellekten düştü. Karar ZGC
  olunca karşılaştırma turları iptal edildi, ZGC'nin eksiği (bellek payı) ikinci turda head room ile kapatıldı ve doğrulandı.
* **Head room yüzde 20:** hesaplayıcı GC'yi bilmez; ZGC'nin heap'i shmem'de durur ve heap dışı yapılarıyla birlikte
  kubelet'in çalışma kümesine girer. 434 MB heap + ~350 MB anon 768Mi'yi aşıyordu; yüzde 20 head room heap'i 281 MB yapar,
  yükte inventory 657 MiB'de kalır ve `memory.events` sıfırdır.
* **Varsayılanlar kalır:** `ZUncommit` (300 s), GC thread sayısı (ergonomi, `ConcGCThreads` dinamik). JFR, NMT ve `-Xlog:gc*`
  yalnızca ölçümde, `kubectl set env` ile.

| Dosya | Değişiklik |
|---|---|
| `infra/helm/reservation/values.yaml` | `global.env.JAVA_TOOL_OPTIONS`, `global.env.BPL_JVM_HEAD_ROOM` ve gerekçe |
| `infra/compose.apps.yaml` | `x-env` ve gateway bloğunda aynı iki değişken |
| ADR-0066 (yeni); ADR-0064, ADR-0065 güncelleme notu; `arch/adr/0000`; roadmap; `arch/testing.md`; `infra/k8s/README.md` | dokümanlar ve el kitabına GC ölçümü |

## Öğrenilecekler

### Ergonomi konteyneri değil, makineyi görür

JVM'in varsayılan toplayıcısı bir kuraldır: 2 ve daha çok işlemci **ve** 1792 MB ve daha çok bellek görürse G1, yoksa Serial.
Konteynerde "bellek" cgroup sınırıdır: 768Mi'lik pod on altı işlemcili düğümde de Serial alır. Bu, "varsayılan G1'dir"
cümlesinin konteynerde yanlış olduğu anlamına gelir; GC'yi açıkça yazmayan bir chart, küçük pod'larda tek thread'li,
duraklamada toplayan bir toplayıcıyla koşar. Bunu metrikten görmek kolaydır: `jvm_gc_name`.

### ZGC'nin heap'i çalışma kümesinde iki kez görünür gibi durur

ZGC heap'i Linux'ta `memfd`/shmem ile destekler: cgroup `memory.stat`'ta `anon` değil `shmem` satırındadır, kubelet'in
çalışma kümesi (`working_set`) ikisini de sayar, `/proc/<pid>/status` `VmRSS`'i de (RssShmem). İlk turda kubelet ws 762 MiB,
"rss" 348 MiB gösterdi; fark shmem'deki heap'ti. Hesaplayıcı heap'i "sınır − heap dışı" diye kurar; ZGC'nin kendi yapıları
(işaretleme bitmap'leri, yönlendirme tabloları, `remembered set`) ve ısrarla büyük tuttuğu kapasite bu hesabın dışındadır.
Sonuç: ZGC'ye heap'i hesaplayıcının verdiğinden küçük vermek gerekir; `BPL_JVM_HEAD_ROOM` bunun Paketo'daki adı.

### Eşzamanlı toplayıcı zamanı belleğe çevirir

ZGC duraklamayı heap boyutundan koparır (ölçülen en uzun 9,3 ms, medyan 0,04 ms) ama bunu uygulamayla aynı anda çalışarak
yapar: işlemci paylaşır ve heap dolmadan çok önce toplamaya başlar; dolarsa thread'ler bekler (`allocation stall`, ölçümde
sıfır). Bedeli bellektir: aynı yükte G1 boşta 440 MiB'de kalırken ZGC 600 MiB'dedir ve heap'i yüzde 35 küçüktür. Küçük
pod'da bu bedel ödenebilir mi, sorusu ancak ölçülerek yanıtlanır; burada yanıt evet (p99 2,04 s, 502 yok) ama "ZGC daha
iyidir" değil, "bu yükte ZGC bu bedelle çalışır" yazılır.

### Duraklama ile döngü aynı metrik değildir

Prometheus'taki `jvm.gc.duration` ZGC için iki ad taşır: `ZGC Major/Minor Pauses` ve `ZGC Major/Minor Cycles`. Panoda
ikisini toplayan bir histogram "GC p99 4,96 s" gösterir; bu döngünün süresidir (eşzamanlı, uygulama durmaz). Duraklama JFR
`jdk.GCPhasePause` olayından ya da gc.log'un `Pause` satırlarından okunur (13,6 ms toplam, 82 duraklama). Metrik adı
okunmadan panodaki sayı yanlış yorumlanır.

### Bellek iadesi her zaman görünmez

`ZUncommit` açık ve gecikmesi 300 s; yükten 7 dakika sonra JMX committed 184 → 162 MiB düştü ama shmem 240 → 236 MiB
kaldı. ZGC yalnızca kullanılmayan kapasiteyi geri verir, `Proactive` döngülerle kapasiteyi büyük tutar ve istek = sınır olan
bir pod'da iade zamanlamayı değiştirmez. "Boşta pod belleği geri verir" beklentisi bu projede ölçülmeden yazılmamalı.

### Java özellikleri

* Generational ZGC (JEP 439; varsayılan mod JEP 474; kuşaksız mod kaldırıldı JEP 490): `-XX:+UseZGC`, `ZUncommit`,
  `ZUncommitDelay`, `Proactive` döngüler, `allocation stall`.
* Generational Shenandoah (JEP 521, JDK 25'te ürün): `-XX:+UseShenandoahGC -XX:ShenandoahGCMode=generational`; ölçüldü, seçilmedi.
* HotSpot ergonomisi: server-class machine eşiği, `-Xlog:gc -version` ile toplayıcı adı.
* Compact Object Headers (JEP 519) ZGC ile birlikte açık; AOT cache (step-06.10) için eğitim ve çalışma bayrakları aynı kalır.
* JDK Flight Recorder: `-XX:StartFlightRecording`, `jfr summary`, `jfr view gc-pauses`, `jdk.ZAllocationStall`.
* `-Xlog:gc*:file=`, `-XX:NativeMemoryTracking=summary -XX:+UnlockDiagnosticVMOptions -XX:+PrintNMTStatistics`.

## Kendin dene

```bash
# 1. İmajın JVM'i bellek sınırına göre hangi GC'yi seçiyor? (imajda kabuk yok; JVM'i doğrudan çağır)
docker run --rm -m 768m --entrypoint /layers/paketo-buildpacks_bellsoft-liberica/jre/bin/java reservation/inventory-service:latest -Xlog:gc -version | grep Using
docker run --rm -m 2g   --entrypoint /layers/paketo-buildpacks_bellsoft-liberica/jre/bin/java reservation/inventory-service:latest -Xlog:gc -version | grep Using

# 2. kind'da çalışan pod'un GC'si ve hesaplayıcı satırı
kubectl -n reservation logs deploy/inventory-service | grep -oE "Picked up JAVA_TOOL_OPTIONS:.*|Calculated JVM Memory Configuration:.*"

# 3. Başka bir GC'yi denemek (chart'ı değiştirmeden; geri almak için JAVA_TOOL_OPTIONS- ve BPL_JVM_HEAD_ROOM-)
kubectl -n reservation set env deployment/inventory-service JAVA_TOOL_OPTIONS="-XX:+UseG1GC -Xlog:gc*:file=/tmp/gc.log"
kubectl -n reservation rollout status deployment/inventory-service
# gc.log'u okumak: ephemeral konteyner, aynı PID alanı
POD=$(kubectl -n reservation get pod -l app.kubernetes.io/name=inventory-service --sort-by=.metadata.creationTimestamp -o jsonpath='{.items[-1:].metadata.name}')
kubectl -n reservation debug "$POD" -q --image=busybox:1.37 --target=inventory-service -c dbg -- sh -c 'grep -m1 Using /proc/1/root/tmp/gc.log; grep Pause /proc/1/root/tmp/gc.log | tail -5'

# 4. Çalışma kümesinin içi: cgroup v2 memory.stat (anon, shmem, file) ve memory.events; düğüm kind konteyneridir
UID=$(kubectl -n reservation get pod "$POD" -o jsonpath='{.metadata.uid}' | tr - _); NODE=$(kubectl -n reservation get pod "$POD" -o jsonpath='{.spec.nodeName}')
docker exec "$NODE" sh -c "cd /sys/fs/cgroup/kubelet.slice/kubelet-kubepods.slice/kubelet-kubepods-burstable.slice/kubelet-kubepods-burstable-pod$UID.slice && grep -E '^(anon|file|shmem) ' memory.stat && cat memory.events"

# 5. Prometheus'ta GC adı ve duraklama/döngü ayrımı (port-forward 9090)
curl -sG --data-urlencode 'query=sum by (service_name, jvm_gc_name) (increase(jvm_gc_duration_seconds_count[5m]))' localhost:9090/api/v1/query | jq '.data.result[] | [.metric.service_name, .metric.jvm_gc_name, .value[1]]'

# 6. JFR: kayıt JAVA_TOOL_OPTIONS'ta (-XX:StartFlightRecording=duration=480s,filename=/tmp/gc.jfr), dosya ephemeral konteynerle kopyalanır
kubectl -n reservation cp "$POD:/proc/1/root/tmp/gc.jfr" ./gc.jfr -c dbg
jfr view gc-pauses gc.jfr; jfr summary gc.jfr | grep -E "ZAllocationStall|GCPhasePause"
```

## Ölçüm

Kod değişmedi (chart ve compose değerleri, dokümanlar); test sayıları step-06.8 ile aynı. Kubernetes ölçümü ADR-0066'nın
tablosunda; özet (kind, her servisten iki kopya, 768Mi, CPU sınırı yok, `SameSlotHoldSimulation` gateway üzerinden):

| Toplayıcı | Heap | Gatling OK p50 / p95 / p99 | 502 / yeniden başlama | Boşta inventory ws | Not |
|---|---|---|---|---|---|
| Serial (bayraksız taban) | 434 MB | 0,41 / 2,3 / 2,5 s | yok | 438–504 MiB | 06.7 ve 06.8'in tabanı |
| G1 | 434 MB | 1,08 / 3,16 / 3,32 s | yok | 440–456 MiB | heap en çok 69 MiB |
| ZGC, head room yok | 434 MB | 9,6 / 12,8 / 13,4 s | 502 ×236, 504 ×20; 1 033 KO | 614–762 MiB | çalışma kümesi sınırda, thrash |
| Shenandoah (generational) | 434 MB | 0,30 / 0,99 / 1,24 s (264 OK) | 502 ×562; inventory OOMKilled ×2 | 676–710 MiB | anon 672 MB |
| **ZGC + head room %20 (seçilen)** | **281 MB** | **0,14 / 1,94 / 2,04 s** | **yok** | 586–626 MiB | duraklama en uzun 9,3 ms, stall 0, `memory.events` 0 |

CI (836b615) yeşil: kind işi ZGC ve head room ile açıldı, smoke geçti.

Bütün koşularda 230–295 "connection refused" var: Docker Desktop port eşlemesinin 500 eşzamanlı bağlantıdaki gürültüsü
(ADR-0064'te de), sunucu hatası değil.

## Kır ve gör

1. **ZGC'ye hesaplayıcının heap'i.** `-XX:+UseZGC` tek başına (434 MB heap): boşta inventory ws 614–762 MiB, yükte 1 057
   isteğin 1 033'ü düştü (502 ×236, 504 ×20, premature close 54), p50 15 s. cgroup sınırda: shmem'deki heap + anon heap dışı
   768Mi'yi doldurdu, dosya sayfaları (jar, libjvm) atılıp yeniden okundu. Düzeltme head room (ADR-0066).
2. **Shenandoah aynı heap'le.** inventory boşta anon 672 MB (heap committed 237 MiB görünürken); yükte iki kopya OOMKilled
   (exit 137, `memory.events oom_kill 2`), 502 ×562. Seçilmedi; nedeni (bitmap ve bölge tabloları mı, kapasite mi) NMT ile
   ölçülmedi çünkü karşılaştırma turu iptal edildi; ADR'de açık soru.
3. **Bayraksız JVM.** `-Xlog:gc -version` 768M ile `Using Serial`, 2g ile `Using G1`; Prometheus'ta `Copy` / `MarkSweepCompact`.
   Issue'nun "bugün G1" varsayımı yanlıştı; 06.7/06.8 tabanı Serial.
4. **Tanısal bayrak kilidi.** `-XX:+PrintNMTStatistics` tek başına: `VM option 'PrintNMTStatistics' is diagnostic and must be
   enabled via -XX:+UnlockDiagnosticVMOptions`, `Could not create the Java Virtual Machine`; yeni pod'lar CrashLoopBackOff,
   eski kopyalar trafiği taşıdı (rolling update ilerlemedi: `maxUnavailable` korudu). Bayrak sırası: önce `Unlock`.
5. **Ölçüm aracının iki hatası.** İlk turda `kubectl cp pod:/tmp/gc.jfr C:/...` Windows yolunu "pod:yol" sandı ("one of src or
   dest must be a local file specification"): JFR dört turda da alınamadı; ve `get pod -o jsonpath='{.items[0]}'` eski
   ReplicaSet'in sonlanan pod'unu seçti: RSS satırları boş. Düzeltme: göreli yol, `--field-selector=status.phase=Running
   --sort-by=.metadata.creationTimestamp` ile en yeni pod. Ölçüm aracı da test edilir.
6. **Döngü duraklama sanıldı.** Prometheus `jvm_gc_duration_seconds` p99 inventory için 4,96 s gösterdi; JFR en uzun duraklama
   9,3 ms. Metrik ZGC'nin eşzamanlı döngülerini (`ZGC Major Cycles`) de sayıyor. Panoda eylem adına göre ayrılmalı.
7. **Bellek iadesi beklentisi.** 7 dakika boşta: committed 184 → 162 MiB (JMX), shmem 240 → 236 MiB. ZGC kapasiteyi büyük
   tutar; "boşta küçülür" varsayımı bu yükte doğrulanmadı.
