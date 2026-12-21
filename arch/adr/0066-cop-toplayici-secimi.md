---
status: "accepted"
date: 2026-12-20
decision-makers: [proje ekibi]
---

# Çöp toplayıcı seçimi: bayrak Helm values'tan her servise, G1, Generational ZGC ve Generational Shenandoah kind'da aynı yük altında ölçülerek

## Bağlam ve Problem

Servisler Java 25 ve sanal thread'lerle çalışır (ADR-0003), imaj Paketo ile alınır (ADR-0049), Kubernetes'te her pod'un
bellek isteği sınıra eşit 768Mi'dir ve CPU sınırı yoktur (ADR-0064). Hiçbir GC bayrağı verilmemişti; issue #51 ve
ADR-0064 "servisler G1 ile çalışıyor" diye yazdı. Bu adımın ilk ölçümü bunun yanlış olduğunu gösterdi: HotSpot bir
makineyi ancak **2 ve daha çok işlemci ve 1792 MB ve daha çok bellek** görürse "server-class" sayar ve G1 seçer; yoksa
**Serial**. Pod 768Mi gördüğü için on JVM'in hepsi Serial ile açılmıştı (Prometheus `jvm_gc_name`: `Copy` ve
`MarkSweepCompact`; imajda `-Xlog:gc -version` 768M sınırla `Using Serial`, 2g ile `Using G1`). Dolayısıyla step-06.7'nin
ve step-06.8'in bütün ölçüm tabanı Serial GC'nin tabanıdır ve "GC seçimi" bir ayar değil, bir eksiğin kapatılmasıdır.

Seçenekler JDK 25'te: Serial (bugünkü, tek thread, duraklamada toplar), G1 (duraklama hedefi `MaxGCPauseMillis`, varsayılan
200 ms), **Generational ZGC** (JEP 439 JDK 21; JDK 23'te varsayılan mod JEP 474; kuşaksız mod JDK 24'te kaldırıldı JEP 490;
`-XX:+UseZGC` artık kuşaklı ZGC demektir), **Generational Shenandoah** (JEP 521, JDK 25'te ürün; varsayılan mod hâlâ tek
kuşaklı, `-XX:ShenandoahGCMode=generational` ile kuşaklı). İmajdaki JVM BellSoft Liberica 25.0.5.1'dir ve dördü de
açılır (ölçüldü: `-XX:+UseShenandoahGC -XX:ShenandoahGCMode=generational -version` hata vermez).

Sorular: bayrak nerede dursun (imaj mı, Helm values mı); hangi toplayıcı, tek mi servis başına mı; memory calculator'ın
`-Xmx`'i ZGC ile geçerli mi; ZGC'nin belleği geri vermesi (`ZUncommit`, `ZUncommitDelay`) ve RSS'in heap'ten büyük
görünmesi; CPU sınırı olmayan pod'da GC thread sayısı; bu projenin küçük heap'lerinde (434 MB) eşzamanlı toplayıcının
gecikme avantajı ölçülebilir mi.

## Karar Etkenleri

* Sıcak yol gecikmesi (p95, p99, en yüksek) ve 502 yok: rezervasyon yarışı 500 eşzamanlı istek (ADR-0033).
* Çalışma kümesi 768Mi'nin altında kalır; boşta pod belleği işletim sistemine geri verir (düğüm paylaşılır).
* Açılış süresi (startupProbe 5 dk; on JVM birlikte 170 s ölçülmüştü).
* Aynı imaj her ortamda; bayrak ortam ve servis başına ezilebilmeli (dev tek kopya, prod daha büyük düğüm, AWS'de aynı chart).
* Gözlenebilirlik: GC adı, duraklama ve heap Grafana'da (ADR-0062 `jvm.gc.*`); JFR olayları ölçümde.
* Öğretici: fark ölçülerek gösterilir; "ZGC daha iyidir" denmez, bu yükte ne olduğu yazılır.

## Değerlendirilen Seçenekler

Bayrağın yeri:

1. **Helm values** (`global.env.JAVA_TOOL_OPTIONS`; servis kendi `env`'iyle ezer; compose'a aynı satır) (seçildi).
2. İmajın varsayılanı build-logic'te (`BPE_APPEND_JAVA_TOOL_OPTIONS`), Helm yalnızca ezer.
3. İkisi birden.

Toplayıcı: Serial (bugünkü) / G1 / Generational ZGC / Generational Shenandoah; her biri kind'da aynı yükle ölçüldü.

Uygulama: tek GC bütün servislere (seçildi) / servis başına (gateway ve booking ZGC, notification G1) / ölçüme göre karışık.
Toplayıcı: Generational ZGC (seçildi: kullanıcı kararı, "doğrudan ZGC"; karşılaştırma turları iptal, ilk turun sayıları
tabloda) / G1 / Serial / Generational Shenandoah.

JFR: yalnızca ölçüm sırasında `-XX:StartFlightRecording` (seçildi) / kalıcı açık / yalnızca Prometheus metrikleri.

Heap payı: hesaplayıcının `-Xmx`'i (434 MB) ZGC'de de aynı (ilk tercih; ölçümde düştü: ZGC'nin heap'i ve heap dışı
belleği sınırı doldurdu) / ZGC'ye `BPL_JVM_HEAD_ROOM=20` ile daha küçük heap (ikinci tur, seçildi) / `-XX:SoftMaxHeapSize`.

Bellek iadesi: her GC'nin varsayılanı (ZGC `ZUncommit` açık ve `ZUncommitDelay` 300 s, G1 `G1PeriodicGCInterval=0`,
Shenandoah `ShenandoahUncommitDelay` 300 s) ve yükten 7 dk sonra çalışma kümesi ölçülür (seçildi) / hepsinde açık ve 60 s /
kapalı. İstek = sınır olduğundan iade zamanlamayı değiştirmez, düğümün sayfa önbelleğine yer açar.

GC thread'leri: ergonomiye bırakılır (JVM 16 işlemci görür: G1 `ParallelGCThreads` 13, ZGC `ConcGCThreads` dinamik),
GC'nin işlemci payı JFR `jdk.GCCPUTime` ve cgroup `cpu.stat` ile ölçülür (seçildi) / yalnızca GC thread'leri
(`ParallelGCThreads=4`, `ConcGCThreads=2`) / `-XX:ActiveProcessorCount=2` ile bütün JVM.

Serial tabanı: Serial tabloda dördüncü sütun, ADR-0064 ve ADR-0065'e "ölçümler Serial GC ile alındı" güncelleme notu
(seçildi) / step-06.7'nin ölçümleri seçilen GC ile yinelenir / bulgu yalnızca bu ADR'de.

## Karar

Seçilen: **Generational ZGC, bütün servislere, Helm values'tan; hesaplayıcıya yüzde 20 head room.**

1. **Bayrak Helm values'ta:** `global.env.JAVA_TOOL_OPTIONS: "-XX:+UseZGC"` ve `global.env.BPL_JVM_HEAD_ROOM: "20"`
   (`infra/helm/reservation/values.yaml`); lib chart her servisin ConfigMap'ine yazar, servis kendi `env`'iyle ezebilir
   (ADR-0064'ün mekanizması). compose aynı iki satırı taşır. İmaj değişmedi: aynı imaj bayraksız Serial, bayrakla ZGC açar.
2. **Tek GC:** beş servis aynı toplayıcıyla; servis başına fark gerekirse chart'ta yeri var, bugün gerekçesi yok.
3. **Head room:** ZGC hesaplayıcının 434 MB heap'iyle 768Mi'ye sığmadı (aşağıda). `BPL_JVM_HEAD_ROOM=20` hesaplayıcının
   payını yüzde 20 (154 MB) azaltır: heap `-Xmx287512K` (281 MB), metaspace ve kod aynı. Bu, "bellek isteği = sınır"
   (ADR-0064) kuralını bozmadan ZGC'nin heap dışı ihtiyacını ve shmem'deki heap'ini sınıra sığdırır.
4. **Bellek iadesi, GC thread'leri:** JVM varsayılanları (`ZUncommit` açık, 300 s; `ConcGCThreads` dinamik); bayrak yok.
5. **JFR, NMT, `-Xlog:gc*`:** yalnızca ölçüm sırasında `kubectl set env` ile; chart'ta yok.
6. **Serial tabanı:** ADR-0064 ve ADR-0065'e "ölçümler bayraksız pod'un Serial GC'siyle alındı" notu; sayılar yeniden
   üretilmedi, bu ADR'nin tablosunda Serial satırı o ölçümlerden.

Yol: ilk tur dört toplayıcıyı hesaplayıcının heap'iyle denedi (2026-12-20 gece): G1 geçti, ZGC ve Shenandoah bellekten
düştü, Serial zaten tabandı. Kullanıcı kararı ZGC olunca karşılaştırma turları (JFR'li yeniden ölçüm) iptal edildi ve ZGC
için eksik olan tek şey, bellek payı, ikinci turda head room ile düzeltilip doğrulandı. G1 bu yükte daha az bellekle
çalışır ve geçer; ZGC seçiminin karşılığı yüzde 20 daha küçük heap ve 150–250 MB daha büyük çalışma kümesidir; kazancı
duraklamanın heap'ten bağımsız kalmasıdır (en uzun 9,3 ms; G1'de duraklama hedefi 200 ms). Bu karşılık ADR'de açıkça durur.

### Ölçüm (kind, test ortamı: her servisten iki kopya, 768Mi, CPU sınırı yok, aynı imaj)

Yük: `SameSlotHoldSimulation` gateway üzerinden (10 s ısınma + 500 eşzamanlı tutma + 50 seyirci; ~1 060 istek).
Her tur: `kubectl set env` ile `JAVA_TOOL_OPTIONS`, rollout, açılış süreleri, boşta çalışma kümesi, yük, Prometheus GC
sayacı, JFR (`jdk.GarbageCollection`, `jdk.GCPhasePause`, `jdk.ZAllocationStall`, `jdk.GCCPUTime`; 600 s kayıt), yükten
7 dk sonra çalışma kümesi (ZGC `ZUncommitDelay` 300 s). 500'lük anlık yarışta p99.9 tek isteğe denk gelir: "en yüksek" sütunu odur.

| Toplayıcı | Heap (`-Xmx`) | Açılış (Spring `Started`, s) | Boşta inventory (kubelet ws / rss, MiB) | Gatling OK p50 / p95 / p99 | 502/504 ve yeniden başlama | GC ve bellek |
|---|---|---|---|---|---|---|
| Serial (bayraksız; ADR-0064 tabanı, step-06.8 koşusu) | 434 MB | gateway 24–28, servisler 39–49, inventory 41–54 | 438–504 / 430–448 | 0,41 / 2,3 / 2,5 s (06.7); 2,74 / 4,72 / 6,39 s (06.8) | yok; refused 253 ve 286 | inventory 10 duraklama / 0,36 s (90 s); 06.8 koşusunda rollout sırasında tam toplama p99 8,5 s |
| G1 (`-XX:+UseG1GC`, ilk tur) | 434 MB | inventory 54–81 | 440–456 / 435–445 | 1,08 / 3,16 / 3,32 s | yok; refused 295 | yük penceresinde inventory Young 12,6 + Concurrent 9,1, 1,28 s; heap en çok 51–69 MiB, committed 58–109 MiB |
| Generational ZGC (`-XX:+UseZGC`, ilk tur) | 434 MB | inventory 91–113, notification 224 (on JVM, bellek baskısı) | 614–762 / 343–348 | 9,6 / 12,8 / 13,4 s (24 OK) | **1 033 KO:** 502 ×236, 504 ×20, premature close 54, refused 269 | heap committed 270–376 MiB; çalışma kümesi sınırda (anon ~348 + shmem'deki heap); JFR ve RSS alınamadı (ölçüm aracı hatası) |
| Generational Shenandoah (`-XX:+UseShenandoahGC -XX:ShenandoahGCMode=generational`, ilk tur) | 434 MB | inventory 55–79 | 676–710 / 665–673 (cgroup anon 672) | 0,30 / 0,99 / 1,24 s (264 OK) | **793 KO:** 502 ×562, 500 ×2, refused 230; inventory iki kopya **OOMKilled** (exit 137) | heap committed 237 MiB ama anon 672 MB; heap en çok 246 MiB |
| **Generational ZGC + `BPL_JVM_HEAD_ROOM=20` (seçilen, ikinci tur)** | **281 MB** | gateway 21–22, servisler 31–35, inventory 27–41 (rollout 88 s) | 586–626 / 328–346; cgroup anon 328 + shmem 240 (heap) + dosya 25 = 596 | **0,14 / 1,94 / 2,04 s**, en yüksek 2,06 s | **yok**; refused 240; yeniden başlama yok; `memory.events` high 0, max 0, oom_kill 0 | 480 s JFR: inventory 20 döngü, 82 duraklama toplam 13,6 ms, medyan 0,04 ms, **en uzun 9,3 ms** (Mark Start, yükte); gateway 43 duraklama / 6,6 ms, en uzun 4,9 ms; allocation stall 0; heap kapasite 240M, kullanılan 98–124M, canlı 80M; yükte inventory ws 657 MiB, CPU 2,15 çekirdek (JVM toplam) |

Yükten 7 dakika sonra (seçilen): JMX heap committed 184 → 162 MiB, cgroup shmem 240 → 236 MiB, ws 626–642 MiB: ZGC yalnızca
kullanılmayan kapasiteyi geri verir, kapasiteyi `Proactive` döngülerle büyük tutar. NMT (inventory, SIGTERM'de): toplam
committed 569 MB; Java Heap 247, Class 38 (class space 34), Code 42, Thread 5,5, GC 9, Compiler 21, Internal 4 MB.

### Sonuçlar

* İyi: duraklamalar heap'ten bağımsız ve milisaniyenin altında (medyan 0,04 ms, en uzun 9,3 ms); allocation stall yok; p99
  2,04 s Serial tabanının (2,5 s) ve G1 turunun (3,32 s) altında; 502 yok.
* İyi: GC bir ayar değil, kapatılan bir eksik oldu: bayraksız pod Serial ile koşuyordu ve 06.7/06.8'in tabanı bu.
* İyi: aynı imaj, bayrak ortamdan; karşılaştırma `kubectl set env` ile 15 dakikada yapılır, chart'a tek satır girer.
* Kötü: ZGC'nin bedeli bellek: heap yüzde 35 küçüldü (434 → 281 MB) ve boşta çalışma kümesi 150–200 MiB büyüdü (G1 440–456,
  ZGC 586–626 MiB); ZGC heap'i shmem'de tutar ve `Proactive` döngülerle kapasiteyi büyük bırakır (240M, kullanılan 100–120M).
* Kötü: hesaplayıcı GC'yi bilmez; head room elle verilir ve sınır değişirse yeniden ölçülür (ADR-0064 formülüne yüzde 20
  eklenir). `SoftMaxHeapSize` denenmedi.
* Kötü: Prometheus `jvm.gc.duration` ZGC'nin eşzamanlı döngülerini de sayar (p99 4,96 s döngü süresidir, duraklama değil);
  duraklama JFR'dan ya da gc.log'dan okunur. Panoda eylem adı (`Pauses` / `Cycles`) ayrımı gerekir.
* Kötü: G1 ve Shenandoah için JFR'li yeniden ölçüm yapılmadı (karar gereği); tabloda ilk turun Prometheus ve kubelet sayıları.

### Doğrulama

Kubernetes 1.36.4 (kind, 2 işçi düğüm), Docker Desktop 16 vCPU / 15,5 GiB; her servisten iki kopya; 2026-12-20 (ilk tur) ve
2026-12-21 (seçilen). Ölçüm tablosu yukarıda. GC adı üç yerden doğrulandı: pod'un `gc.log`'u (`Using The Z Garbage
Collector`, `Max Capacity: 282M`), Prometheus `jvm_gc_name` (`ZGC Minor/Major Pauses`, `Cycles`), hesaplayıcı satırı
(`-Xmx287512K ... Headroom: 20%`). `helm template` üç ortamda `JAVA_TOOL_OPTIONS` ve `BPL_JVM_HEAD_ROOM` satırlarını
beş servise yazdı; `docker compose config` aynı iki değişkeni beş serviste gösterdi.

Kır ve gör (step-06.9): bayraksız 768M ile `-Xlog:gc -version` `Using Serial`, 2g ile `Using G1`; `-XX:+PrintNMTStatistics`
`-XX:+UnlockDiagnosticVMOptions` olmadan JVM'i açmadı (CrashLoopBackOff; eski kopyalar trafiği taşıdı, rollout ilerlemedi).
* CI (836b615) yeşil: build, imajlar, config (Helm, Trivy), kind (ZGC ve head room chart'tan; smoke geçti), load-tests, sonar.


## Seçeneklerin Artıları ve Eksileri

### Bayrak Helm values'ta (seçilen)

* İyi: aynı imaj iki GC ile ölçülür; ortam ve servis başına ezilir; AWS'de aynı chart.
* İyi: ADR-0064'ün kurduğu yer (`global.env`, Paketo imajın `JAVA_TOOL_OPTIONS`'ına ekler) kullanılır, yeni mekanizma yok.
* Kötü: yerel `bootRun` ve testler JVM'in ergonomisiyle (geliştirici makinesinde G1) koşar; GC'ye bağlı bir davranış
  yerelde görünmez. compose aynı satırı taşır, orada görünür.

### İmajın varsayılanı build-logic'te

* İyi: imaj nerede koşarsa koşsun aynı GC.
* Kötü: GC değiştirmek imaj yeniden almak demek; iki GC'yi karşılaştırmak için iki imaj gerekir. Ergonomi bulgusu
  (Serial) tam da "imaj bilmez, ortam bilir" dedi: bellek sınırını ortam verir, GC'yi de ortam vermeli.

### Serial (bugünkü)

* İyi: en az bellek ve thread; küçük heap'te genç kuşak toplamaları kısa.
* Kötü: tam toplama uygulamayı durdurur (tek thread, heap'in tamamı); CPU sınırı olmayan pod'da işlemciler kullanılmaz.

### G1

* İyi: dengeli, duraklama hedefi var, Java'nın varsayılanı; araç ve bilgi birikimi en geniş.
* Kötü: eşzamanlı işaretleme + duraklamalı kopyalama: p99 duraklamaya bağlı; küçük heap'te bölge boyutu 1 MB.

### Generational ZGC

* İyi: duraklama heap'ten bağımsız (yüz mikrosaniyeler); genç kuşak kısa ömürlü nesneleri ucuz toplar; `ZUncommit`.
* Kötü: eşzamanlı iş uygulamayla işlemci paylaşır; heap dolunca **allocation stall** (thread'ler GC'yi bekler);
  bellek üstü (yönlendirme tabloları, renkli işaretçiler için adres alanı 16×); 1 işlemcide tek GC thread.

### Generational Shenandoah

* İyi: ZGC'ye benzer eşzamanlı kopyalama; Red Hat'ın uzun süredir ürünü; JDK 25'te kuşaklı mod ürün.
* Kötü: Oracle JDK'da yok (Liberica ve Temurin'de var); kuşaklı mod yeni; ZGC'den farklı ayar seti.

## Ek Bilgiler

* ADR-0064 ve ADR-0065'e güncelleme notu: ölçümleri Serial GC ile alındı (bayraksız 768Mi pod'da JVM'in ergonomisi).
  ADR-0049 (imaj) ve ADR-0062 (JVM panosu, `jvm.gc.*`) değişmedi.
* Adım: [step-06.9](../steps/step-06.9.md). Issue #51.
* Kaynaklar:
  * [JEP 439: Generational ZGC](https://openjdk.org/jeps/439), [JEP 474: ZGC: Generational Mode by Default](https://openjdk.org/jeps/474),
    [JEP 490: ZGC: Remove the Non-Generational Mode](https://openjdk.org/jeps/490), [ZGC wiki](https://wiki.openjdk.org/display/zgc/Main)
  * [JEP 521: Generational Shenandoah](https://openjdk.org/jeps/521), [Shenandoah wiki](https://wiki.openjdk.org/display/shenandoah/Main)
  * [HotSpot GC Tuning Guide (JDK 25): Ergonomics, server-class machine ve varsayılan toplayıcı](https://docs.oracle.com/en/java/javase/25/gctuning/ergonomics.html),
    [G1 bölümü](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html),
    [ZGC bölümü](https://docs.oracle.com/en/java/javase/25/gctuning/z-garbage-collector.html)
  * [Paketo Java buildpack: memory calculator, `BPL_JVM_HEAD_ROOM`, `JAVA_TOOL_OPTIONS`](https://paketo.io/docs/reference/java-reference/)
  * [Kubernetes: konteyner bellek kaynakları ve çalışma kümesi](https://kubernetes.io/docs/concepts/configuration/manage-resources-containers/),
    [cgroup v2 `memory.stat`, `memory.events`](https://docs.kernel.org/admin-guide/cgroup-v2.html)
  * [JFR komut satırı: `jfr summary`, `view`, `print`](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jfr.html),
    [`java` komutu: `-Xlog`, `-XX:NativeMemoryTracking`, `-XX:+PrintNMTStatistics`](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html)
