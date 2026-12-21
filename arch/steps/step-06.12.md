# step-06.12: Kesintisiz dağıtım: kapanış zinciri ölçülerek, sürüm geçişi canary ile

**Konu:** Rollout, ölçek küçültme ve düğüm boşaltmada hiçbir isteğin düşmemesi; yeni sürümün trafiğin tamamını almadan
önce küçük bir payla denenmesi ve anlık geri dönüş. Kapanış zinciri (preStop, graceful shutdown, grace period) yük altında
ölçüldü ve bir formüle bağlandı; sürüm geçişi Gateway API HTTPRoute ağırlıklarıyla canary, operatörsüz. **ADR:**
[ADR-0068](../adr/0068-kesintisiz-dagitim-graceful-shutdown-canary.md). **Issue:** #59. **Önceki:** [step-06.9](step-06.9.md)
(ZGC), [step-06.10](step-06.10.md) (AOT cache: yeni kopya daha çabuk hazır). **Sonraki:** step-06.11 (native image, CRaC).

## Bu adımda ne yaptık?

Önce tarama: chart'ta preStop `sleep` 5 s, `terminationGracePeriodSeconds` 45, `maxUnavailable: 0` / `maxSurge: 1`, PDB
`maxUnavailable: 1` ve CI'da `disruption.sh` (saniyede on curl sürerken kopya silme ve rollout restart) zaten vardı. Spring
Boot 4.2'nin `server.shutdown` varsayılanı `graceful`, faz süresi 30 s; context kapanırken `REFUSING_TRAFFIC` yayınlanıyor
(bytecode'dan doğrulandı). Eksik olan ölçüm ve sürüm geçişiydi.

Kararlar (kullanıcıyla, üç soru; ADR-0068):

* **Graceful shutdown platformdan, açıkça** (`ServerDefaultsEnvironmentPostProcessor`): `server.shutdown=graceful`,
  `spring.lifecycle.timeout-per-shutdown-phase=30s`. Chart'ın formülü (grace 45 = preStop 5 + faz 30 + pay 10) bir
  varsayılana değil bu satıra dayanır. `GracefulShutdownIT`: context kapanırken yoldaki 1,5 saniyelik istek 200 ile biter,
  readiness `ACCEPTING_TRAFFIC → REFUSING_TRAFFIC`, sonra port kapanır.
* **Canary, HTTPRoute ağırlıklarıyla, operatörsüz.** Her pod `reservation.io/track: stable|canary`; Deployment'ın seçicisinde
  de (seçici değişmez: var olan Deployment'lar bir kez silinip yeniden yaratılır). `canary.enabled` ikinci Deployment
  (`<servis>-canary`) ve Service; üç Service: `<servis>` (iki iz; iç çağrılar), `-stable`, `-canary`; gateway'in HTTPRoute'u
  `100 - weight` / `weight`. Geri dönüş `weight: 0`: pod yenilenmez. Terraform `-var canary`, ağırlık `kubectl patch` ile de.
* **Blue/green değil** (kind'a sığmaz, iki kat kaynak), **operatör değil** (Argo Rollouts / Flagger ağırlık adımlarını
  otomatikleştirir; öğreticide elle görülür, aynı HTTPRoute'u yönetirler).
* **Göç yeni sürümün ilk pod'unda** (ADR-0050 madde 8), ADR-0057 genişlet-daralt ile; ayrı Job yok.
* **Ölçüm kind'da Gatling altında:** `SteadyTrafficSimulation` (gateway üzerinden okuma + tutma, sabit hız) ve saniyede on
  curl; `rollout-measure.sh` evreleri: rolling (inventory, gateway), canary 90/10, 50/50, geri dönüş 100/0, kapat. CI'daki
  `disruption.sh`'e canary evresi eklendi.

| Dosya | Değişiklik |
|---|---|
| `platform-starter/.../server/ServerDefaultsEnvironmentPostProcessor.java` + test | `server.shutdown=graceful`, faz süresi 30 s, gerekçe |
| `platform-starter/src/integrationTest/.../server/GracefulShutdownIT.java` (yeni) | yoldaki istek biter, readiness düşer, port kapanır |
| `infra/helm/reservation-lib/templates/_deployment.tpl` | iz etiketi (seçicide), `deployment-track` şablonu, canary Deployment, kapanış açıklaması |
| `infra/helm/reservation-lib/templates/_service.tpl` | üç Service, HTTPRoute ağırlıkları, PDB açıklaması |
| `infra/helm/reservation/values.yaml` | `canary` bloğu örneği ve akış |
| `infra/terraform/kind/variables.tf`, `releases.tf` | `canary` değişkeni → chart değerleri |
| `infra/load-tests/.../rollout/SteadyTrafficSimulation.java` (yeni) | sürekli yük |
| `infra/k8s/rollout-measure.sh` (yeni), `infra/k8s/disruption.sh` | ölçüm betiği; CI'da canary evresi |
| ADR-0068 (yeni); ADR-0044, ADR-0050 notu; `arch/adr/0000`; roadmap; `arch/testing.md`; `infra/k8s/README.md` | dokümanlar ve el kitabı |

## Öğrenilecekler

### Kapanış bir zincirdir, her halkanın süresi var

Pod silinince Kubernetes aynı anda iki şey yapar: pod'u Endpoints'ten çıkarır (readiness'a bakmadan) ve kubelet'e kapanışı
söyler. Envoy ve kube-proxy uç listesini bir gecikmeyle öğrenir; preStop'taki bekleme bu gecikmeyi kapatır, bu sırada gelen
istekler karşılanır. Sonra SIGTERM: Spring Boot yeni bağlantı almaz, eldeki istekleri bitirir (faz süresi), Quartz işi
bitirir, exporter'lar son verileri yollar. Grace period dolarsa SIGKILL: yarım kalan her şey kaybolur. Formül bu yüzden:
grace = preStop + faz + pay.

### Readiness'ın düşmesi trafiği kesmez, Endpoints'ten çıkmak keser

Kapanışta `REFUSING_TRAFFIC` yayınlanır ama kubelet probe'u 5 saniyede bir sorar ve pod zaten Endpoints'ten çıkmıştır.
Readiness'ın asıl işi açılışta (ısınma bitmeden trafik yok, ADR-0051) ve çalışırken (veritabanı yoksa trafik yok).
Kapanışta belirleyici olan preStop süresi ve graceful fazdır.

### Canary bir Deployment ve bir ağırlıktır

Gateway API'de trafik bölmek `backendRefs` ağırlığıdır; Envoy bunu istek başına uygular. Canary için gereken tek şey ikinci
bir Deployment ve onu seçen bir Service'tir. Seçici etiketleri değişmez olduğundan iz etiketini sonradan eklemek
Deployment'ı yeniden yaratmayı gerektirir: etiket tasarımı ilk günden yapılmalıydı.

### İç trafikte ağırlık yok

Servisler birbirini Service adıyla çağırır; kube-proxy uçları eşit dağıtır. Canary'nin iç payı kopya sayısıdır (2 + 1 →
üçte bir). İç trafikte ağırlık istemek servis ağı (mesh) ya da iç HTTPRoute demektir; bu adımda gerekmedi.

### Java özellikleri

* Spring Boot graceful shutdown: `server.shutdown`, `spring.lifecycle.timeout-per-shutdown-phase`, `SmartLifecycle` fazları,
  `WebServerGracefulShutdownLifecycle`; `AvailabilityChangeEvent` ve `ReadinessState.REFUSING_TRAFFIC`.
* `java.net.http.HttpClient` ile test içinde eşzamanlı istek (`CompletableFuture.supplyAsync`); sağlık grubu
  (`management.endpoint.health.group.<ad>.include`) ile token'sız uzun istek.
* Quartz `waitForJobsToCompleteOnShutdown` (ADR-0044) ve OpenTelemetry `SdkTracerProvider.shutdown` flush'ı kapanış
  fazında.

## Kendin dene

```bash
# 1. Kapanış zinciri: bir pod sil, olayları ve süreyi izle (preStop 5 s + graceful)
POD=$(kubectl get pod -n reservation -l app.kubernetes.io/name=inventory-service -o jsonpath='{.items[0].metadata.name}')
kubectl delete pod -n reservation "$POD" --wait=false; kubectl get pod -n reservation "$POD" -w
kubectl logs -n reservation "$POD" --previous 2>/dev/null | grep -E "graceful|Graceful|REFUSING" || kubectl logs -n reservation "$POD" | grep -iE "graceful"

# 2. Canary aç, ağırlığı gör, payı değiştir, kapat (ADR-0068; README "Kapanış ve kesintisiz dağıtım")
(cd infra/terraform/kind && terraform apply -var='canary={"api-gateway"={weight=10}}')
kubectl get httproute -n reservation api-gateway -o jsonpath='{.spec.rules[0].backendRefs[*].weight}{"\n"}'
kubectl patch httproute -n reservation api-gateway --type=json -p='[{"op":"replace","path":"/spec/rules/0/backendRefs/0/weight","value":50},{"op":"replace","path":"/spec/rules/0/backendRefs/1/weight","value":50}]'
(cd infra/terraform/kind && terraform apply)

# 3. Yük altında ölçüm (10 dakika)
infra/k8s/rollout-measure.sh

# 4. CI'daki kesinti testi, canary evresiyle
infra/k8s/disruption.sh
```

## Ölçüm

Dört koşu, kind'da (iki kopya, 768Mi, ZGC, AOT cache'li imajlar), `infra/k8s/rollout-measure.sh` ile; tam tablo ADR-0068.

* **Koşu 1, tek adımlı canary: 1 KO.** Canary Deployment'ı ve HTTPRoute ağırlığı aynı `terraform apply`'da gitti; Envoy,
  henüz podu hazır olmayan canary Service'ine isteklerin onda birini yolladı ve uç nokta bulamayınca 503 döndü (643
  curl'de 1). Düzeltme: canary ağırlık 0 ile kurulur, `kubectl rollout status` bitince ağırlık 90/10'a çekilir. Chart'ta
  bir de `default 10` tuzağı vardı: Helm 0'ı boş sayar, ağırlık 0 yazınca 10 oluyordu; `hasKey` ile ayrıldı.
* **Koşu 2, iki adım: 654 curl, 0 KO.** Rolling 78 s, canary kurulumu 30 s, 90/10 ve 50/50 31'er s, geri dönüş 30 s,
  kaldırma 14 s. Gatling başlayamadı (ana ağaçta Gradle bozuk; ölçüm worktree'den koşulur).
* **Koşu 4, Gatling'le: ölçen bozuktu.** 921 curl'ün 356'sı ve 37 207 Gatling isteğinin 15 145'i 401: Keycloak erişim
  belirteci 300 s yaşar, on dakikalık koşuda ne prob ne simülasyon yeniliyordu; ilk 401 beşinci dakikada. Ders: uzun
  ölçümde kimlik de ölçümün parçası. Prob belirteci 240 s'de bir yenilenir, simülasyona dört dakikada bir çalışan
  "yenileyici" senaryo eklendi. Yan bulgu: yük altında inventory + gateway rolling 161 s (yüksüz 73 s); Gatling'de
  bir tek `Connection refused` (37 207'de 1, 35. saniye, gateway rolling başlarken).
* **Koşu 5, belirteç yenilemeli: 1021 curl ve 37 213 Gatling isteği, 0 KO.** Okuma p99 121 ms (etkinlik listesi 133,
  slot listesi 116), ortalama 25 ms, en uzun istek 1,09 s (37 213'te bir tane 800 ms'nin üstünde); tutucu 201/409 dışında
  yanıt almadı. Evreler:

| Evre | süre s | curl istek | KO |
|---|---|---|---|
| inventory + gateway rolling | 130 | 144 | 0 |
| canary kur (ağırlık 0), pod hazır | 56 | 65 | 0 |
| 90/10 | 31 | 57 | 0 |
| 50/50 | 31 | 57 | 0 |
| geri dönüş 100/0 | 31 | 44 | 0 |
| canary kaldır | 25 | 31 | 0 |

Sonuç: chart'ın kapanış zinciri (preStop 5 s + graceful 30 s + pay) ve iki adımlı canary ile on dakikalık yük altında
rolling, canary geçişleri ve geri dönüş kesintisiz; Gatling'in "sıfır başarısız istek" doğrulaması geçti.
CI (681b9c4) yeşil: config işi ilk koşuda GitHub'a bağlanamadı (araç indirme, curl 28), yeniden koşuda geçti; kind işi
canary evresiyle kesinti testini ve smoke'u geçti.

## Kır ve gör

kind'da, saniyede on prob (gateway `/api/v1/events`) ve 400 isteklik patlamalar (20 paralel curl, ~8 s) inventory'nin bir
podu silinirken; iki tur, ilk turun iki hatası ikincide düzeltildi.

1. **preStop 0 ile rollout: 1 KO.** `lifecycle.preStop.sleep` 0 yapılıp `rollout restart` verildi: 60 saniyelik probda bir
   502 (470 probda 1). Chart'ın 5 saniyesiyle dört ölçüm koşusunun hiçbirinde KO yok. Fark küçük görünür ama tam da
   bu: Endpoints'ten çıkma ile Envoy'un tablosunu yenilemesi arasındaki pencere birkaç yüz milisaniyedir ve ancak sürekli
   trafikte yakalanır.
2. **`server.shutdown=immediate`: bir turda 5 KO, diğerinde 0.** Patlama sürerken pod silindi: ilk turda 400 istekte 5
   tane 502, ikinci turda 0; graceful + preStop 0 ve graceful + preStop 5 de 0. Sekiz saniyelik patlama yarışı her seferinde
   yakalamıyor; süre + hız yeterli olmayınca "0 KO" bir kanıt değil, ölçüm penceresi dar demek (ölçüm bölümündeki on
   dakikalık koşular bunun için).
3. **preStop 5 > grace 3 reddedilir.** `terminationGracePeriodSeconds: 3` ile `sleep: 5` patch'i API sunucusundan döndü:
   `preStop.sleep: Invalid value: 5: must be non-negative and less than terminationGracePeriodSeconds (3)`. Kubernetes
   sleep eylemini grace'in içine sığmaya zorlar; `exec sleep` ile bu denetim yoktur. Grace 3 / sleep 2 ile pod SIGTERM'e
   143 ile 4,3 s'de çıktı: boşta kapanış hızlı, SIGKILL'e varmadı; zinciri taşıran şey uzun istekler ve faz süreleridir
   (chart formülü 5 + 30 + 10).
4. **Seçici değişmez.** `spec.selector`'a `reservation.io/track: blue` patch'i: "`selector` does not match template
   `labels`" ve "spec.selector: field is immutable". İz etiketini seçiciye ilk koyan sürüm Deployment'ı silip yeniden
   yaratmak zorundadır (ADR-0068'in eksisi).
5. **Helm sapmayı düzeltmez.** `kubectl patch` ile değişen preStop ve env, değişmeyen chart'a `terraform apply` ile geri
   gelmedi (Helm üç yönlü birleştirmede eski ve yeni manifest aynıysa canlıya dokunmaz); ilk tur "preStop 0 s" ile bitti,
   ikinci tur değerleri patch ile geri yazdı. Elle dokunulan cluster'a `helm upgrade --force` ya da aynı patch gerekir.
6. **Silinecek pod.** İlk turda `items[0]` henüz sonlanan eski podu verdi, `kubectl delete` "not found" dedi ve karşılaştırma
   geçersizdi; ikinci tur `deletionTimestamp` olmayan Running podu seçer. Ölçüm betiği kadar deney betiği de yanılır.
