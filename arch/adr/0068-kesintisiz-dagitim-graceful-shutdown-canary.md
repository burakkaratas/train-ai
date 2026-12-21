---
status: "accepted"
date: 2026-12-21
decision-makers: [proje ekibi]
---

# Kesintisiz dağıtım: graceful shutdown platformdan ve açık formülle, sürüm geçişi Gateway API HTTPRoute ağırlıklı canary ile, operatörsüz

## Bağlam ve Problem

Servisler Kubernetes'te ikişer kopya çalışır (ADR-0050), rolling update `maxUnavailable: 0` / `maxSurge: 1`, preStop 5 s,
`terminationGracePeriodSeconds` 45, PodDisruptionBudget `maxUnavailable: 1`; CI'daki kesinti testi (`disruption.sh`)
saniyede on istek sürerken kopya siler ve rollout restart yapar, tek bir hata düşürür. Yeni kopya readiness'ı ısınmadan sonra
verir (ADR-0051). Eksik olan iki şey: bu zincir gerçek yük altında (Gatling, gateway üzerinden) ölçülmedi ve sürüm geçişi
atomik değil: rolling update yeni sürümü kopya kopya alır, geri dönüş yeni bir rollout'tur, yeni sürüm trafiğin tamamını
almadan önce küçük bir payla denenemez.

Spring Boot 4.2'de `server.shutdown` varsayılanı `graceful` ve faz süresi (`spring.lifecycle.timeout-per-shutdown-phase`)
30 s'dir; context kapanırken `ReadinessState.REFUSING_TRAFFIC` yayınlanır (`ServletWebServerApplicationContext.doClose`,
bytecode'dan doğrulandı). Quartz işlerin bitmesini bekler (ADR-0044), OpenTelemetry exporter'ları bean kapanışında flush eder.
Yani kapanışın parçaları vardır; soru, hepsinin bir arada ve chart'ın sürelerinin doğru olup olmadığıdır.

Sorular: graceful shutdown bir varsayılana mı dayansın, platform açıkça mı yazsın; `terminationGracePeriodSeconds` formülü;
sürüm geçişi için canary mi blue/green mi, operatör (Argo Rollouts, Flagger) girsin mi; göç içeren sürümde göç ne zaman
koşsun; ölçüm nasıl yapılsın.

## Karar Etkenleri

* Rollout, ölçek küçültme ve düğüm boşaltmada sıfır başarısız istek (Docker Desktop port eşlemesinin "connection refused"
  gürültüsü ADR-0064'teki gibi ayrı sayılır).
* Yeni sürüm trafiğin tamamını almadan önce küçük bir payla denenebilmeli; geri dönüş saniyeler içinde ve pod yenilemeden.
* kind'a sığmalı (test ortamı on pod × 768Mi ≈ 7 GiB; iki tam ortam sığmaz), EKS'te aynı yol (Gateway API).
* Öğreticiye bir operatör daha girmesin; Gateway API'nin kendi yeteneği yetiyorsa o kullanılsın.
* ADR-0057'nin genişlet-daralt deseniyle iki sürüm aynı anda çalışabilmeli.

## Değerlendirilen Seçenekler

* **Kapanış:** Boot'un varsayılanına güvenmek; platformdan açıkça `server.shutdown=graceful` ve faz süresi (seçilen).
* **Sürüm geçişi:** yalnızca rolling update; blue/green (iki tam Deployment, HTTPRoute ya da Service geçişi); **canary,
  HTTPRoute `backendRefs` ağırlıklarıyla, operatörsüz** (seçilen); Argo Rollouts; Flagger.
* **Göç zamanı:** yeni sürümün ilk pod'u açılırken (bugünkü, seçilen); Helm pre-upgrade hook Job'ı ya da init container.
* **Ölçüm:** kind'da Gatling altında, yerel imajlarla (seçilen); yalnızca CI'daki curl yüklü kesinti testini genişletmek.

## Karar

Kullanıcıyla (üç soru, önerilenler seçildi):

* **Graceful shutdown platformdan, açıkça** (`ServerDefaultsEnvironmentPostProcessor`: `server.shutdown=graceful`,
  `spring.lifecycle.timeout-per-shutdown-phase=30s`, en düşük öncelik). Boot'un varsayılanı aynı; chart'ın formülü bir
  varsayılana değil bu satıra dayanır. `GracefulShutdownIT`: context kapanırken yoldaki 1,5 saniyelik istek 200 ile biter,
  readiness `ACCEPTING_TRAFFIC → REFUSING_TRAFFIC` olur, sonra port kapanır.
* **Kapanış zaman çizelgesi ve formül** (`_deployment.tpl`): pod silinir → Endpoints'ten çıkar (readiness'tan bağımsız) →
  preStop `sleep` 5 s (Envoy'un ve kube-proxy'nin uç listesini yenilemesi; bu sırada gelen istekler karşılanır) → SIGTERM →
  Spring Boot graceful fazı en çok 30 s (yeni bağlantı yok, eldeki istekler ve Quartz işi biter, exporter'lar flush) →
  `terminationGracePeriodSeconds` 45 = 5 + 30 + 10 pay; dolarsa SIGKILL (exit 137).
* **Canary, Gateway API ile, operatörsüz.** Her pod `reservation.io/track: stable|canary` etiketi taşır; Deployment'ın
  seçicisinde de var (seçici değişmez; var olan Deployment'lar bir kez silinip yeniden yaratıldı: Doğrulama). `canary.enabled`
  ikinci bir Deployment (`<servis>-canary`, `canary.replicaCount`, `canary.image.tag`; boşsa kararlı sürümün imajı: geçişin
  mekaniği aynı imajla denenir) ve Service kurar. Üç Service: `<servis>` iki izi de kapsar (servisler birbirini bununla
  çağırır; iç trafikte canary kopya sayısı oranında pay alır), `<servis>-stable`, `<servis>-canary`. Gateway'in HTTPRoute'u
  `backendRefs` ağırlıklarıyla böler: stable `100 - weight`, canary `weight`. Akış: canary aç (10) → gözle → 50 → kararlı
  sürümün tag'ini yükselt (rolling update) → canary kapat. Geri dönüş: `weight: 0` (yalnızca rota değişir, pod yenilenmez).
  kind'da Terraform `-var canary`; ağırlık değişikliği `kubectl patch httproute` ile de (sonraki apply chart'a döner).
* **Blue/green değil:** iki tam ortam kind'a sığmaz, EKS'te iki kat maliyet; canary aynı garantiyi (yeni sürüm trafiğin
  azıyla doğrulanır, geri dönüş anlık) bir pod'la verir. **Operatör değil:** Argo Rollouts ve Flagger bu ağırlık değişimini
  otomatikleştirir ve analizle bağlar; öğreticide adımlar elle görülür, otomasyon ihtiyaç olunca eklenir (AWS'de aynı:
  EKS + Gateway API; Argo Rollouts "Gateway API plugin"iyle aynı HTTPRoute'u yönetir).
* **Göç yeni sürümün ilk pod'u açılırken** (bugünkü yol, ADR-0050 madde 8): ADR-0057'nin genişlet-daralt deseni eski
  sürümü çalışır tutar, daraltma bir sonraki sürümde; canary'nin ilk pod'u göçü koşar, Flyway kilidi (ADR-0052) iki kopyayı
  sıraya sokar. Ayrı Job bir bileşen ve bir yetki modeli daha isterdi.
* **PDB kalır:** `maxUnavailable: 1`, seçici iki izi de kapsar; `minAvailable: 1` tek kopyalı ortamda drain'i kilitlerdi.
* **Ölçüm** `infra/k8s/rollout-measure.sh`: Gatling `SteadyTrafficSimulation` (gateway üzerinden okuma + tutma, sabit hız)
  ve saniyede on curl birlikte; evreler rolling (inventory, gateway), canary 90/10, 50/50, geri dönüş 100/0, canary kapat;
  evre başına süre ve KO. CI'daki `disruption.sh`'e canary evresi eklendi (kur, ağırlık, kapat; istekler sürerken).

### Ölçüm

kind (Docker Desktop, Windows), test ortamı: her servisten iki kopya, 768Mi, ZGC, AOT cache'li yerel imajlar (ADR-0067).
`rollout-measure.sh`: saniyede on curl (gateway, `/api/v1/events`) ve Gatling `SteadyTrafficSimulation` (20 okuyucu/s +
2 tutucu/s, 600 s) birlikte; evreler inventory ve gateway rolling, canary aç, 90/10, 50/50, geri dön, canary kapat.

| Koşu | Fark | curl istek / KO | Not |
|---|---|---|---|
| 1 | canary tek adım: Deployment ve ağırlık 10 aynı `terraform apply`'da | 643 / **1** (503) | canary podu hazır olmadan HTTPRoute ona pay verdi: uç noktasız Service'e Envoy 503 döner |
| 2 | iki adım: ağırlık 0 ile kur, rollout bitince 90/10 | 654 / 0 | yalnızca curl; Gatling ana ağaçta başlayamadı |
| 4 | 2 + Gatling | 921 / 356 (401), Gatling 37 207 / 15 145 (401) | **ölçen bozuktu:** Keycloak erişim belirteci 300 s, prob ve simülasyon yenilemiyordu; ilk 401 beşinci dakikada. Rolling 161 s (yüksüz 73 s) |
| 5 | 4 + belirteç yenileme (prob 240 s'de bir, simülasyonda yenileyici senaryo) | 1021 / **0**, Gatling 37 213 / **0** | okuma p99 121 ms (etkinlikler 133, slotlar 116), ortalama 25 ms, en uzun 1,09 s; rolling 130 s |

Evre süreleri (koşu 2): inventory + gateway rolling 78 s, canary kurulumu 30 s, 90/10 ve 50/50 31'er s, geri dönüş 30 s,
canary kaldırma 14 s. Koşu 5'in evre tablosu ve Gatling yüzdelikleri step-06.12'de.

Chart'ta `default 10` ağırlık 0'ı "boş" sayıp 10 yapıyordu (Helm'de 0 boştur); `ternary … (hasKey $canary "weight")` ile
düzeltildi. İki adımlı canary `rollout-measure.sh`'e ve CI'daki `disruption.sh`'e girdi; adımlar step-06.12'de.

### Sonuçlar

* İyi, çünkü yeni sürüm trafiğin yüzde onuyla denenir, geri dönüş bir alan değişikliğidir; aynı chart ve aynı Gateway API
  EKS'te de çalışır.
* İyi, çünkü kapanış zinciri platformda tek satırla açık ve testli; chart'ın süreleri bir formüle bağlı.
* Kötü, çünkü iki iz etiketi Deployment seçicisine girince var olan cluster'da bir kez Deployment silinip yaratılmalı
  (kind için önemsiz; canlı ortamda bir bakım anı).
* Kötü, çünkü iç servislerde canary'nin payı ağırlıkla değil kopya sayısıyla belirlenir (2 kararlı + 1 canary → üçte bir);
  iç trafikte ağırlık için servis ağı ya da iç HTTPRoute gerekir.
* Kötü, çünkü canary için kararlı sürümün ve canary'nin ikisi de göç koşabilir; genişlet-daralt disiplinine bağlı.
* Nötr: Argo Rollouts gerekirse Deployment yerine Rollout CRD'si; HTTPRoute aynı kalır.

### Doğrulama

* Birim: `ServerDefaultsEnvironmentPostProcessorTest` (graceful, 30 s). Entegrasyon: `GracefulShutdownIT`.
* Chart: `check-charts.sh` (lint, render, kubeconform) canary açık ve kapalı; render'da iki Deployment, üç Service, iki uçlu
  HTTPRoute (80/20).
* CI kind işi: `disruption.sh` kesinti + canary evresi, tek başarısız istek düşürür.
* kind ölçümü: `rollout-measure.sh` (yukarıdaki tablo).
* CI (681b9c4) yeşil: build, config (chart canary açık/kapalı), kind (`disruption.sh` canary evresiyle, smoke), load-tests, sonar;
  config işi ilk koşuda GitHub'a bağlanamadı (araç indirme), yeniden koşuda geçti.

## Seçeneklerin Artı ve Eksileri

### Canary, HTTPRoute ağırlıkları (seçilen)

* İyi, çünkü Gateway API'nin çekirdeği; Envoy Gateway ağırlığı istek başına uygular; bir pod maliyeti.
* Kötü, çünkü otomasyon yok (ağırlık elle), iç servislerde ağırlık yok.

### Blue/green

* İyi, çünkü geçiş tek adım, yeşil ortam ısınmış.
* Kötü, çünkü iki kat kaynak; kind'a sığmaz; göç içeren sürümde iki tam ortam aynı şemada.

### Argo Rollouts / Flagger

* İyi, çünkü ağırlık adımları, analiz (Prometheus sorgusu) ve otomatik geri dönüş.
* Kötü, çünkü operatör ve CRD; öğreticide bir katman daha; Deployment yerine Rollout.

### Yalnızca rolling update

* İyi, çünkü hiçbir şey eklenmez.
* Kötü, çünkü sürüm trafiğin tamamını alır, geri dönüş yeni rollout'tur.

## Ek Bilgiler

* Kubernetes, pod'un sonlanması ve preStop: <https://kubernetes.io/docs/concepts/workloads/pods/pod-lifecycle/#pod-termination>
* Gateway API HTTPRoute `backendRefs.weight`: <https://gateway-api.sigs.k8s.io/api-types/httproute/#backendrefs-optional>
* Envoy Gateway, trafik bölme: <https://gateway.envoyproxy.io/docs/tasks/traffic/http-traffic-splitting/>
* Spring Boot graceful shutdown ve Kubernetes konteyner yaşam döngüsü:
  <https://docs.spring.io/spring-boot/reference/web/graceful-shutdown.html>,
  <https://docs.spring.io/spring-boot/how-to/deployment/cloud.html#howto.deployment.cloud.kubernetes.container-lifecycle>
* Argo Rollouts Gateway API plugin: <https://argo-rollouts.readthedocs.io/en/stable/features/traffic-management/plugins/>
* İlgili: ADR-0044 (Quartz kapanışta işi bitirir), ADR-0050 (chart, madde 7 ve 8), ADR-0051 (ısınma), ADR-0052 (Flyway
  kilidi), ADR-0057 (genişlet-daralt), ADR-0064 (kaynaklar); issue #59.
