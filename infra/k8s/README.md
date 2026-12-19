# Kubernetes el kitabı: yerel cluster (kind)

Bu el kitabı rezervasyon sistemini kendi bilgisayarında Kubernetes'te çalıştırmak, içine bakmak, değiştirmek ve
bozulduğunda onarmak için. Kararların gerekçesi ADR-0050'de; burada yalnızca "nasıl".

İçindekiler

1. [Hızlı başlangıç](#1-hızlı-başlangıç)
2. [Gereksinimler](#2-gereksinimler)
3. [Cluster'ın yapısı](#3-clusterın-yapısı)
4. [Kurulum adım adım](#4-kurulum-adım-adım)
5. [Günlük kullanım](#5-günlük-kullanım)
6. [Helm chart'ları](#6-helm-chartları)
7. [Denetimler](#7-denetimler)
8. [Sorun giderme](#8-sorun-giderme)
9. [Komut özeti](#9-komut-özeti)

---

## 1. Hızlı başlangıç

Depo kökünde, Git Bash'te (Windows) ya da bir kabukta (Linux, macOS):

```bash
# 1. Servislerin imajları (bir kez; servis kodu değişince yeniden)
for s in api-gateway inventory-service booking-service payment-service notification-service; do
  (cd $s && ./gradlew bootBuildImage)
done

# 2. compose açıksa durdur: aynı portları (8080, 8180) kullanır
docker compose -f infra/compose.yaml -f infra/compose.apps.yaml stop

# 3. Cluster ve bütün sistem
infra/k8s/up.sh

# 4. Çalışıyor mu?
infra/smoke/smoke.sh

# 5. İş bitince
infra/k8s/down.sh
```

Açıldıktan sonra:

| Adres | Ne |
|---|---|
| <http://localhost:8080> | API gateway (`/api/v1/...`) |
| <http://localhost:8180> | Keycloak; yönetim konsolu `admin` / `admin` |

Test kullanıcıları compose'dakiyle aynı: `orhan` (PROVIDER) ve `ayse` (CUSTOMER), parola `test`, istemci
`reservation-dev-cli`.

---

## 2. Gereksinimler

### Bellek

Test ortamı (beş servis ikişer kopya, PostgreSQL, Redis, Keycloak, Envoy) açıkken üç düğüm birlikte yaklaşık
**7 GiB** kullanır. Docker'a (Windows'ta WSL 2 sanal makinesine) en az 10 GiB verilmiş olmalı:

```bash
docker info -f '{{.MemTotal}}'          # bayt; 10737418240 = 10 GiB
```

Windows'ta sınır `%UserProfile%\.wslconfig`'deki `[wsl2]` altında `memory=12GB` gibi bir satırla değişir; değişiklikten
sonra `wsl --shutdown` ve Docker Desktop'ı yeniden başlat. Bellek dar gelirse `ENVIRONMENT=dev` ile her servis tek
kopya açılır (bkz. [Ortam seçimi](#ortam-seçimi)).

### cgroup v2 (Windows'ta önemli)

Kubernetes 1.35'ten beri kubelet cgroup v1'li bir makinede **açılmaz**. Önce bak:

```bash
docker info -f '{{.CgroupVersion}}'     # 2 olmalı
```

`1` diyorsa Docker Desktop'ın WSL çekirdeği eski. Düzeltme (PowerShell):

```powershell
wsl --update                            # WSL ve çekirdek güncellenir
wsl --version                           # çekirdek 6.x olmalı
```

`%UserProfile%\.wslconfig` dosyasına (yoksa yarat):

```ini
[wsl2]
kernelCommandLine = cgroup_no_v1=all
```

Sonra `wsl --shutdown`, Docker Desktop'ı yeniden başlat ve `docker info -f '{{.CgroupVersion}}'` ile yeniden bak. İmajlar
ve volume'ler bu işlemde silinmez.

### Araçlar

| Araç | Sürüm | Neden |
|---|---|---|
| Docker (Docker Desktop ya da Engine) | 29.x | düğümler container olarak çalışır |
| [kind](https://github.com/kubernetes-sigs/kind/releases/tag/v0.33.0) | v0.33.0 | cluster'ı açar ve siler |
| [kubectl](https://kubernetes.io/releases/download/) | 1.36.x | cluster'la konuşur (cluster 1.36.4) |
| [Helm](https://github.com/helm/helm/releases/tag/v4.3.3) | 4.3.x | chart'ları kurar |
| `curl`, `jq` | | smoke ve kesinti testi |

kubeconform ve Trivy kurulmaz: denetim betikleri onları sürümü ve digest'i sabit Docker imajlarından çalıştırır.

**Linux'ta** (CI'daki gibi) üç araç tek komutla, sağlama toplamı denetlenerek kurulur:

```bash
infra/k8s/install-tools.sh "$HOME/.local/bin"
```

**Windows'ta** ikili dosyaları elle indir ve PATH'teki bir klasöre (ör. `~/bin`) koy. İndirdiğinin yayıncınınki
olduğunu doğrula: kind için yayın sayfasındaki `kind-windows-amd64.sha256sum`,
`certutil -hashfile kind.exe SHA256` ile karşılaştırılır. Sonra:

```bash
kind version && kubectl version --client && helm version
```

---

## 3. Cluster'ın yapısı

### Düğümler

Kubernetes bilgisayarının içinde, Docker'da çalışır. kind her düğümü bir Docker container'ı olarak açar; pod'lar o
container'ın içinde, onun containerd'si ile çalışır.

```text
Bilgisayar
└── Docker (Windows'ta WSL 2 sanal makinesi)
    ├── reservation-control-plane   API server, etcd, scheduler; dışarıya açılan portlar burada
    │     127.0.0.1:8080 -> 30080 (Envoy, gateway dinleyicisi)
    │     127.0.0.1:8180 -> 30180 (Envoy, Keycloak dinleyicisi)
    ├── reservation-worker          pod'lar
    └── reservation-worker2         pod'lar
```

```bash
docker ps --filter name=reservation-            # üç container
kubectl config current-context                  # kind-reservation
kubectl get nodes -o wide
```

Portlar yalnızca `127.0.0.1`'de açılır: ağdaki başka bir makine erişemez.

### Namespace'ler ve bileşenler

| Namespace | Bileşen | Kopya (test) | Nereden |
|---|---|---|---|
| `envoy-gateway-system` | Envoy Gateway denetleyicisi, Envoy proxy | 1 + 1 | Envoy Gateway chart'ı (`up.sh`) |
| `reservation` | `api-gateway` (8080) | 2 | `infra/helm/reservation` |
| `reservation` | `inventory-service` (8081), `booking-service` (8082), `payment-service` (8083), `notification-service` (8084) | 2'şer | `infra/helm/reservation` |
| `reservation` | `postgres-0`, `keycloak-db-0` (StatefulSet), `redis`, `keycloak` | 1'er | `infra/helm/reservation-infra` |

Aynı servisin iki kopyası iki ayrı işçi düğümüne yerleşir (`topologySpreadConstraints`):

```bash
kubectl get pods -n reservation -o wide         # NODE sütunu
```

### Bir isteğin yolu

```text
curl localhost:8080/api/v1/events
  -> Docker'ın port eşlemesi            127.0.0.1:8080 -> kontrol düğümü :30080
  -> Envoy'un NodePort Service'i        kube-proxy, externalTrafficPolicy: Cluster
  -> Envoy proxy pod'u                  Gateway "reservation", dinleyici "api"
  -> HTTPRoute "api-gateway"            Service api-gateway:8080
  -> api-gateway pod'u                  token doğrulama, yönlendirme
  -> Service inventory-service:8081     cluster içi DNS adı
  -> inventory-service pod'u            -> postgres:5432, redis:6379, keycloak:8080 (anahtarlar)
```

Keycloak için aynı yol `8180` → `30180` → dinleyici `keycloak` → HTTPRoute `keycloak` ile.

Token'ın `iss` değeri dış adres: `http://localhost:8180/realms/reservation`. Servisler Keycloak'a cluster içinden
(`http://keycloak:8080/realms/reservation`) ulaşır; bu adres `RESERVATION_KEYCLOAK_INTERNALURI` ile verilir, platform
anahtar ve token adreslerini ondan türetir.

### Veri

PostgreSQL'in ve Keycloak veritabanının diskleri (PVC) kind'ın `local-path` sağlayıcısıyla işçi düğümü container'ının
içindeki bir klasörde. `down.sh` cluster'la birlikte veriyi de siler; compose'un volume'leri etkilenmez. Her yeni
cluster boş veritabanıyla açılır, şemayı Flyway kurar, realm'i Keycloak içe aktarır.

### İmajlar

Registry yok. `up.sh` imajları host'un Docker'ından düğümlere `kind load docker-image` ile kopyalar:

* **Servis imajları** `reservation/<servis>:latest`'ten `reservation/<servis>:local-<imaj kimliğinin ilk 12 hanesi>`
  etiketiyle. İmaj değişince etiket değişir, Helm yalnızca o servisin pod'larını yeniler.
* **Dış imajlar** (Envoy Gateway ve proxy'si, PostgreSQL, Redis, Keycloak) host'ta yoksa bir kez çekilir, sonra
  yüklenir. Düğüm Docker Hub'dan kendisi çekmez; düğümde zaten olan imajı kind atlar.

```bash
docker exec reservation-worker crictl images | grep -E 'reservation|envoy|postgres|redis|keycloak'
```

---

## 4. Kurulum adım adım

`infra/k8s/up.sh` tekrar çalıştırmaya güvenlidir: var olan cluster kullanılır, release'ler güncellenir.

| Adım | Ne yapar |
|---|---|
| Cluster | `reservation` yoksa `infra/k8s/kind-cluster.yaml` ile açar; önce 8080 ve 8180 boş mu bakar |
| Dış imajlar | Envoy, PostgreSQL, Redis, Keycloak imajlarını düğümlere yükler; altyapı imajlarının listesi altyapı chart'ının render çıktısından |
| Envoy Gateway | `oci://docker.io/envoyproxy/gateway-helm` v1.10.1 (Gateway API CRD'leri dahil), sonra `infra/k8s/gateway.yaml`: GatewayClass, EnvoyProxy (sabit NodePort'lar), Gateway |
| Sırlar | `infra/k8s/secrets.sh`: altyapının ve servislerin Secret'ları |
| Altyapı | `reservation-infra` release'i; compose'un betikleri `--set-file` ile (`infra/postgres/init`, `infra/redis/start.sh`, `infra/keycloak/reservation-realm.json`); hazır olması beklenir |
| Servis imajları | etiketleme ve `kind load` |
| Servisler | chart bağımlılıkları (`helm dependency build`), sonra `reservation` release'i `values-<ortam>.yaml` ile; bütün pod'lar hazır olana kadar beklenir |

İlk kurulum bu makinede (dış imajların düğümlere yüklenmesi dahil) 11 dakika sürdü. Envoy'un ve altyapının hazır
olması, servislerin açılışı (on JVM aynı anda) sürenin çoğu.

### Ortam seçimi

```bash
infra/k8s/up.sh                       # test: her servis iki kopya (varsayılan)
ENVIRONMENT=dev infra/k8s/up.sh       # dev: tek kopya, daha az bellek
```

`prod` değerleri (`values-prod.yaml`) örnek dış adresler taşır; kind'da kurulmaz, yalnızca render edilip denetlenir.

### Parolalar

`secrets.sh` compose'un yerel varsayılanlarını kullanır (`inventory` / `inventory_owner`, Keycloak `admin`, ...).
`infra/.env` varsa (compose'un okuduğu, git'e girmeyen dosya) oradaki değerler geçer. Secret'lar dosya olarak bağlanır:
servisin pod'unda `/run/secrets/spring.datasource.password` gibi; anahtar, ayarın adı.

---

## 5. Günlük kullanım

### Durum

```bash
kubectl get pods -n reservation                         # READY 1/1, RESTARTS 0 beklenir
kubectl get pods -A                                     # bütün namespace'ler
kubectl get gateway,httproute -n reservation            # PROGRAMMED True
helm list -n reservation                                # reservation, reservation-infra
kubectl get events -n reservation --sort-by=.lastTimestamp | tail
```

### Bir servisi değiştirdikten sonra

```bash
(cd inventory-service && ./gradlew bootBuildImage)
infra/k8s/up.sh
```

Yalnızca imajı değişen servisin pod'ları yenilenir, kesintisiz (`maxUnavailable: 0`):

```bash
kubectl rollout status deployment/inventory-service -n reservation
```

### Loglar

Loglar JSON (ECS biçimi). Bir servisin bütün kopyaları:

```bash
kubectl logs -n reservation -l app.kubernetes.io/name=inventory-service --prefix --tail=50
kubectl logs -n reservation -l app.kubernetes.io/name=inventory-service -f            # izle
kubectl logs -n reservation <pod> --previous                                          # yeniden başlayan kopyanın önceki logu
kubectl logs -n reservation <pod> | jq -r '"\(.["@timestamp"]) \(.log.level) \(.message)"'
```

### Bir servise doğrudan erişim

Servisler cluster'ın dışına açık değil; geçici bir tünel:

```bash
kubectl port-forward -n reservation svc/inventory-service 18081:8081
curl localhost:18081/actuator/health/readiness          # probe uçları token istemez
```

### Veritabanı ve Redis

```bash
kubectl exec -it -n reservation postgres-0 -- psql -U postgres -d reservation
#   \dn                                     servis şemaları
#   select * from inventory.flyway_schema_history;
kubectl exec -it -n reservation deploy/redis -- sh -c 'redis-cli --user admin --pass "$REDIS_ADMIN_PASSWORD"'
```

### Token ve istek

```bash
TOKEN=$(curl -s -d grant_type=password -d client_id=reservation-dev-cli -d username=ayse -d password=test \
  http://localhost:8180/realms/reservation/protocol/openid-connect/token | jq -r .access_token)
curl -H "Authorization: Bearer $TOKEN" http://localhost:8080/api/v1/events
```

### Kopya sayısı

```bash
helm upgrade reservation infra/helm/reservation -n reservation --reuse-values \
  --set inventory-service.replicaCount=3 --wait
```

Kalıcı değişiklik `values-<ortam>.yaml`'a yazılır. `kubectl scale` da çalışır, ama bir sonraki `up.sh` chart'taki
değere geri döner.

### Parola değiştirmek

```bash
# infra/.env'de değeri değiştir, sonra:
infra/k8s/secrets.sh
kubectl rollout restart deployment -n reservation        # servisler yeni dosyaları okusun
```

PostgreSQL'in rolleri yalnızca ilk açılışta yaratılır; veritabanı parolasını değiştirmenin en kısa yolu
`down.sh` + `up.sh`.

### Testler

```bash
infra/smoke/smoke.sh          # token -> kaynak -> etkinlik -> tutma -> rezervasyon -> ödeme -> tekrar
infra/k8s/disruption.sh       # istekler sürerken pod silme ve rollout; tek hata bile düşürür
```

Servislerin entegrasyon testlerini (Testcontainers) çalıştırmadan önce cluster'ı kapat: ikisi birlikte belleği aşar.

### Kapatmak

```bash
infra/k8s/down.sh             # cluster ve içindeki veri silinir; host'taki imajlar kalır
docker compose -f infra/compose.yaml start                 # compose'a dönmek için
```

---

## 6. Helm chart'ları

### Yapı

```text
infra/helm/reservation-lib/        library chart: şablonlar, tek başına kurulmaz
  templates/_deployment.tpl        Deployment: güvenlik ayarları, probe'lar, preStop, yayılma
  templates/_service.tpl           Service, PodDisruptionBudget (kopya > 1), HTTPRoute
  templates/_configmap.tpl         profil, Keycloak adresleri, veritabanı ve Redis adresi, env
  templates/_helpers.tpl           ad, etiketler, imaj, varsayılan kaynaklar
<servis>/helm/                     servisin chart'ı: lib'e bağımlı, yalnızca servise özgü değerler
infra/helm/reservation/            umbrella: beş servis chart'ı, ortam başına values
infra/helm/reservation-infra/      PostgreSQL, Redis, Keycloak (yalnızca dev ve test)
infra/k8s/gateway.yaml             GatewayClass, EnvoyProxy, Gateway (kind'a özgü, chart değil)
```

### Değerlerin sırası

Sonraki öncekini ezer:

1. Library chart'taki varsayılanlar (`default` ile şablonda)
2. `<servis>/helm/values.yaml` (port, imaj adı, `database`, `redis`, karşı servislerin adresleri)
3. `infra/helm/reservation/values.yaml` (`global`: profil, imaj etiketi, Keycloak, veritabanı, Redis, Gateway adı)
4. `infra/helm/reservation/values-<ortam>.yaml`
5. Komut satırı: `--set inventory-service.image.tag=...`

Umbrella'da bir servisin değeri servis adının altına yazılır (`inventory-service.replicaCount: 2`).

### Servis chart'ının değerleri

| Anahtar | Varsayılan | Ne |
|---|---|---|
| `image.repository` | | `reservation/<servis>` |
| `image.tag` | `global.image.tag`, yoksa `appVersion` | `up.sh` `local-...` verir |
| `image.pullPolicy` | `global.image.pullPolicy` | `IfNotPresent` |
| `port` | | servisin HTTP portu |
| `replicaCount` | `1` | kopya sayısı; 1'den büyükse PDB da yaratılır |
| `database`, `redis` | | `true` ise `SPRING_DATASOURCE_URL`, `SPRING_DATA_REDIS_HOST` global'den |
| `env` | | ek ortam değişkenleri (`tpl` ile işlenir) |
| `resources` | istek 100m CPU, 768Mi; sınır 768Mi, CPU sınırı yok | JVM yığını bellek sınırından hesaplanır |
| `secret` | `<servis>-secrets` | `/run/secrets`'a bağlanan Secret |
| `startupFailureThreshold` | `36` | 5 saniye aralıkla: açılışa 3 dakika |
| `preStopSeconds` | `5` | kopya Service'ten çıkarılırken bekleme |
| `terminationGracePeriodSeconds` | `45` | preStop + graceful shutdown'dan uzun |
| `route.enabled`, `route.listener` | kapalı | yalnızca gateway: `api` dinleyicisine HTTPRoute |

### Render edip bakmak

Kurmadan önce ne kurulacağını görmek:

```bash
helm dependency build inventory-service/helm && helm dependency build infra/helm/reservation
helm template reservation infra/helm/reservation -n reservation -f infra/helm/reservation/values-test.yaml \
  --show-only charts/inventory-service/templates/service.yaml
helm get values reservation -n reservation              # kurulu release'in değerleri
```

### Yeni bir servis eklemek

1. `<yeni-servis>/helm/Chart.yaml`: `reservation-lib`'e bağımlılık (`file://../../infra/helm/reservation-lib`),
   mevcut bir servisin chart'ından kopyala.
2. `<yeni-servis>/helm/templates/service.yaml`: tek satır, `{{ include "reservation-lib.service" . }}`.
3. `<yeni-servis>/helm/values.yaml`: `image.repository`, `port`, gerekiyorsa `database`, `redis`, `env`.
4. `infra/helm/reservation/Chart.yaml`'a bağımlılık; ortam values dosyalarına kopya sayısı.
5. Secret: `infra/k8s/secrets.sh`'a `<yeni-servis>-secrets`.
6. `up.sh`, `check-charts.sh` ve `disruption.sh`'taki `SERVICES` listeleri.
7. `infra/k8s/check-charts.sh` ve `infra/k8s/up.sh` ile dene.

---

## 7. Denetimler

```bash
infra/k8s/check-charts.sh
```

* `helm lint --strict`: library, altyapı, umbrella (üç ortam), her servis chart'ı tek başına.
* Render: `build/k8s/env-dev`, `env-test`, `env-prod`, `infra`.
* kubeconform: render çıktısı Kubernetes 1.36.4 şemasına ve Gateway API / Envoy CRD şemalarına karşı. Şemalar
  `build/kubeconform-cache`'te önbelleğe alınır.

Trivy (CI'daki kurallarla, `check-charts.sh`'tan sonra):

```bash
# Git Bash'te yolu Windows biçimiyle ver ve yol dönüştürmeyi kapat
MSYS_NO_PATHCONV=1 docker run --rm -v "$(pwd -W 2>/dev/null || pwd):/src:ro" -v trivy-cache:/root/.cache -w /src \
  aquasec/trivy:0.77.0 config --config infra/trivy/config.yaml build/k8s
```

Kapı HIGH ve CRITICAL bulguda düşer. İstisnalar `infra/trivy/trivyignore.yaml`'da, gerekçeli ve süreli. Geçen bir
taramanın her dosyayı taradığını raporun dosya listesinden doğrula (bkz. [Sorun giderme](#8-sorun-giderme)).

CI'da (`.github/workflows/image.yml`): `config` işi chart denetimini ve iki Trivy taramasını, `kubernetes (kind)` işi
`up.sh`, smoke ve kesinti testini çalıştırır. Düşerse pod'ların durumu ve logları `kubernetes-logs` artifact'ında.

---

## 8. Sorun giderme

### Genel yol

```bash
kubectl get pods -n reservation                         # hangi pod, hangi durumda
kubectl describe pod -n reservation <pod>               # en alttaki Events: neden
kubectl logs -n reservation <pod> [--previous]          # uygulamanın söylediği
kubectl get events -A --sort-by=.lastTimestamp | tail -20
```

Ağ sorunlarında halka halka dene: önce cluster'ın içinden, sonra dışından.

```bash
docker exec reservation-control-plane curl -s -o /dev/null -w '%{http_code}\n' http://localhost:30180/realms/reservation
curl -s -o /dev/null -w '%{http_code}\n' http://localhost:8180/realms/reservation
```

### Belirtiler

| Belirti | Neden | Çözüm |
|---|---|---|
| `kind create cluster` düşer; `--retain` ile bakınca kubelet günlüğünde "kubelet is configured to not run on a host using cgroup v1" | Docker cgroup v1'de | [cgroup v2](#cgroup-v2-windowsta-önemli) |
| `HATA: localhost:8080 kullanımda` | compose'daki gateway ya da Keycloak açık | `docker compose -f infra/compose.yaml -f infra/compose.apps.yaml stop` |
| Envoy kurulumu `failed pre-install: … certgen not ready` ile düşer | imaj düğümün içinden zamanında inmedi (yavaş ağ) | `up.sh` dış imajları zaten önceden yükler; yine olursa `docker pull` ile host'a çek, `up.sh`'ı yeniden çalıştır |
| Her şey hazır ama `localhost:8080` / `:8180` yanıt vermiyor, düğümün içinden NodePort 200 | Envoy Service'i `externalTrafficPolicy: Local`: trafik kontrol düğümüne gelir, Envoy pod'u işçi düğümünde | `infra/k8s/gateway.yaml`'daki `externalTrafficPolicy: Cluster` uygulanmış mı: `kubectl get svc -n envoy-gateway-system -o wide` |
| Pod `Pending`, olaylarda `Insufficient memory` | Docker'ın belleği az | [Bellek](#bellek); ya da `ENVIRONMENT=dev` |
| Pod `ContainerCreating`, olaylarda `FailedMount … secret "…" not found` | Secret yok | `infra/k8s/secrets.sh`; rollout kendiliğinden tamamlanır, eski kopyalar bu arada hizmet verir |
| Pod `ErrImagePull` / `ImagePullBackOff`, imaj `reservation/...` | imaj düğüme yüklenmemiş (registry yok) | `up.sh`; ya da `kind load docker-image reservation/<servis>:<etiket> --name reservation` |
| Pod `CrashLoopBackOff` | uygulama açılışta düşüyor (yanlış adres, parola, göç hatası) | `kubectl logs --previous`; en çok: veritabanı parolası Secret'la PostgreSQL'deki rol arasında farklı |
| Pod `Running` ama `0/1`, uzun süre | readiness düşük: veritabanına ulaşamıyor ya da açılış sürüyor | `kubectl port-forward` ile `/actuator/health/readiness`'a bak; açılış on JVM birlikteyken bir dakikayı bulabilir |
| Rollout'tan hemen sonra tek tük 502 (`PLT-API-0001`) ya da 500 (`PLT-SYS-0001`), servis logunda `Request cancelled` ya da `IOException: closed` | yeni kopya ısınmamış, servisler arası çağrının 2 saniyesi doldu | ısınma açık mı: pod logunda `Isınma bitti (… ms): token alındı, 3 istekten 3 yanıt` olmalı (ADR-0051); `RESERVATION_WARMUP_ENABLED=false` varsa kaldır. step-05.12'den beri 500 yerine 502 `PLT-API-0001` (ADR-0053); kalan JIT ısınması step-06.4'te (#40) |
| `check-charts.sh`'ta `failed downloading schema … lookup raw.githubusercontent.com … i/o timeout` | kubeconform'un ikili dosyası doğrudan bir DNS sunucusuna soruyor | betik kubeconform'u imajdan çalıştırır; Docker'ın DNS'i host'unkini kullanır |
| Trivy geçti ama bir ortamın dosyaları raporda yok | Trivy `dev` adlı klasörü `/dev` sanıp atlar | render klasörleri `env-<ortam>`; `--debug` çıktısında `Skipping path` ara |
| Trivy depo taramasında `WARN … chart …` ve kapı geçer | chart render edilemedi (zorunlu değer eksik), taranmadı | `infra/trivy/config.yaml`'daki `values` ve `set-file`; render edilmiş manifest taraması bunu yakalar |
| Docker Desktop yeniden başladı, cluster tuhaf | düğüm container'ları yeniden başladı | `infra/k8s/down.sh && infra/k8s/up.sh`: imajlar host'ta olduğu için indirme yok |

---

## 9. Komut özeti

```bash
infra/k8s/up.sh                                  # kur / güncelle (test ortamı)
ENVIRONMENT=dev infra/k8s/up.sh                  # tek kopya
infra/smoke/smoke.sh                             # uçtan uca
infra/k8s/disruption.sh                          # kesintisiz mi
infra/k8s/check-charts.sh                        # lint, render, kubeconform
infra/k8s/down.sh                                # sil

kubectl get pods -n reservation -o wide
kubectl describe pod -n reservation <pod>
kubectl logs -n reservation -l app.kubernetes.io/name=<servis> --prefix --tail=50
kubectl rollout restart deployment/<servis> -n reservation
kubectl rollout status deployment/<servis> -n reservation
kubectl port-forward -n reservation svc/<servis> 1808x:808x
kubectl exec -it -n reservation postgres-0 -- psql -U postgres -d reservation
helm list -n reservation
helm get values reservation -n reservation
```
