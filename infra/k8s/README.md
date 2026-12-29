# Kubernetes el kitabı: yerel cluster (kind)

Bu el kitabı rezervasyon sistemini kendi bilgisayarında Kubernetes'te çalıştırmak, içine bakmak, değiştirmek ve
bozulduğunda onarmak için. Kararların gerekçesi ADR-0050'de (Kubernetes, Helm, kind) ve ADR-0054'te (kurulumun
Terraform'la kod olması); burada yalnızca "nasıl". Kurulumun kodu `infra/terraform/kind`'da.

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
for s in api-gateway inventory-service booking-service payment-service notification-service saga-service membership-service reporting-service backoffice-service; do
  (cd $s && ./gradlew bootBuildImage)
done

# 2. compose açıksa durdur: aynı portları (8080, 8088, 8180) kullanır
docker compose -f infra/compose.yaml -f infra/compose.apps.yaml stop

# 3. Chart bağımlılıkları (chart'lar değişince yeniden; zararsız, her seferinde de olur)
infra/helm/build-dependencies.sh

# 4. Cluster ve bütün sistem
cd infra/terraform/kind
terraform init                 # bir kez: sağlayıcılar, kilit dosyasındaki sağlama toplamlarıyla
terraform apply                # planı gösterir, onay ister
cd ../../..

# 5. Çalışıyor mu?
infra/smoke/smoke.sh

# 6. İş bitince
(cd infra/terraform/kind && terraform destroy)
```

Açıldıktan sonra:

| Adres | Ne |
|---|---|
| <http://localhost:8080> | API gateway (`/api/v1/...`) |
| <http://localhost:8088> | Web uygulamaları: `/` müşteri, `/provider/` sağlayıcı (web-bff) |
| <http://localhost:8180> | Keycloak; yönetim konsolu `admin` / `admin` |

Test kullanıcıları compose'dakiyle aynı: `orhan` (PROVIDER) ve `ayse` (CUSTOMER), parola `test`, istemci
`reservation-dev-cli`.

---

## 2. Gereksinimler

### Bellek

Test ortamı (altı servis ikişer kopya, reporting-service, PostgreSQL, Redis, Keycloak, Kafka, ClickHouse, Envoy) açıkken üç düğüm birlikte yaklaşık
**7 GiB** kullanır. Docker'a (Windows'ta WSL 2 sanal makinesine) en az 10 GiB verilmiş olmalı:

```bash
docker info -f '{{.MemTotal}}'          # bayt; 10737418240 = 10 GiB
```

Windows'ta sınır `%UserProfile%\.wslconfig`'deki `[wsl2]` altında `memory=12GB` gibi bir satırla değişir; değişiklikten
sonra `wsl --shutdown` ve Docker Desktop'ı yeniden başlat. Bellek dar gelirse `-var environment=dev` ile her servis tek
kopya açılır (bkz. [Ortam seçimi](#ortam-seçimi)).

Yük ölçümünde (Gatling, ör. saniyede 15 rezervasyon) bu yetmez. On iki JVM yaklaşık 7,3 GiB tutar, LGTM gelen metrik,
iz ve logla 3 GiB sınırına kadar büyür. 16 GiB'lık VM'de boş bellek bitince PostgreSQL ve Keycloak-db'nin yoklamaları
zaman aşımına düşer, ikisi de yeniden başlar ve ölçüm hatalarla dolar (step-11, #65). Ölçümden önce LGTM'i yeniden
başlat (`kubectl -n reservation rollout restart deployment/lgtm`), VM'e en az 20 GiB ver ya da `-var environment=dev`
ile ölç. LGTM'in sınırını düşürmek onu yalnızca daha erken OOMKilled yapar ([ADR-0092](../../arch/adr/0092-sure-asimi-tarama-isi.md)).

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
| [Terraform](https://developer.hashicorp.com/terraform/install) | 1.17.3 | cluster'ı açar, imajları yükler, release'leri kurar, siler |
| [tflint](https://github.com/terraform-linters/tflint/releases/tag/v0.66.0) | v0.66.0 | Terraform kodunun denetimi (isteğe bağlı) |
| [kubectl](https://kubernetes.io/releases/download/) | 1.36.x | cluster'la konuşur (cluster 1.36.4) |
| [Helm](https://github.com/helm/helm/releases/tag/v4.3.3) | 4.3.x | servis chart'larının bağımlılıkları, denetimler |
| `curl`, `jq` | | smoke ve kesinti testi |

kind CLI gerekmez: cluster'ı Terraform'un kind sağlayıcısı açar. kubeconform ve Trivy de kurulmaz: denetim betikleri
onları sürümü ve digest'i sabit Docker imajlarından çalıştırır.

**Linux'ta** (CI'daki gibi) araçlar tek komutla, sağlama toplamı denetlenerek kurulur:

```bash
infra/k8s/install-tools.sh "$HOME/.local/bin"
```

**Windows'ta** ikili dosyaları elle indir ve PATH'teki bir klasöre (ör. `~/bin`) koy. İndirdiğinin yayıncınınki
olduğunu doğrula: Terraform için `terraform_1.17.3_SHA256SUMS` dosyasındaki `windows_amd64.zip` satırı,
`certutil -hashfile terraform_1.17.3_windows_amd64.zip SHA256` ile karşılaştırılır. Sonra:

```bash
terraform version && kubectl version --client && helm version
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
    │     127.0.0.1:8088 -> 30088 (Envoy, web dinleyicisi)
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
| `envoy-gateway-system` | Envoy Gateway denetleyicisi, Envoy proxy | 1 + 1 | Envoy Gateway chart'ı ve `infra/helm/reservation-kind-gateway` |
| `reservation` | `api-gateway` (8080) | 2 | `infra/helm/reservation` |
| `reservation` | `inventory-service` (8081), `booking-service` (8082), `payment-service` (8083), `notification-service` (8084), `saga-service` (8085) | 2'şer | `infra/helm/reservation` |
| `reservation` | `reporting-service` (8086) | 1 | `infra/helm/reservation` |
| `reservation` | `membership-service` (8089) | 1 (bağlantı bütçesi, ADR-0103) | `infra/helm/reservation` |
| `reservation` | `backoffice-service` (8087; tarayıcıdan `http://localhost:8080/backoffice/`, Envoy'un api dinleyicisi, ADR-0089) | 1 (oturum sunucuda) | `infra/helm/reservation` |
| `reservation` | `chi-reservation-reporting-0-0-0` (ClickHouse, Service `clickhouse:8123`; ADR-0086) | 1 | `infra/helm/reservation-infra` (ClickHouseInstallation), pod'u operatör kurar |
| `clickhouse-operator` | Altinity clickhouse-operator 0.28 (yalnızca `reservation`'ı izler) | 1 | Altinity'nin chart'ı, `infra/terraform/kind/releases.tf` |
| `reservation` | `postgres-0`, `keycloak-db-0` (StatefulSet), `redis`, `keycloak`, `otel-collector`, `lgtm` (izler, ADR-0056) | 1'er | `infra/helm/reservation-infra` |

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

Keycloak için aynı yol `8180` → `30180` → dinleyici `keycloak` → HTTPRoute `keycloak` ile; web uygulamaları için `8088` →
`30088` → dinleyici `web` → HTTPRoute `web-bff` ile. Web'in dinleyicisi ayrı, çünkü sayfanın `/api` isteği web-bff'e gitmeli:
`8080`'de `/api` api-gateway'indir ve oturum çerezini tanımaz (ADR-0100).

Token'ın `iss` değeri dış adres: `http://localhost:8180/realms/reservation`. Servisler Keycloak'a cluster içinden
(`http://keycloak:8080/realms/reservation`) ulaşır; bu adres `RESERVATION_KEYCLOAK_INTERNALURI` ile verilir, platform
anahtar ve token adreslerini ondan türetir.

### Veri

PostgreSQL'in ve Keycloak veritabanının diskleri (PVC) kind'ın `local-path` sağlayıcısıyla işçi düğümü container'ının
içindeki bir klasörde. `terraform destroy` cluster'la birlikte veriyi de siler; compose'un volume'leri etkilenmez. Her yeni
cluster boş veritabanıyla açılır, şemayı Flyway kurar, realm'i Keycloak içe aktarır.

ClickHouse'un diski yok (`emptyDir`, ADR-0086): pod yenilenince okuma modeli boşalır, reporting-service göçleri yeniden
koşar ve tablolar yeni olaylarla dolar (Kafka'nın kalıcılığı da yok). Kullanıcılar ve ayar compose'un dosyaları
(`infra/clickhouse/users.xml`, `config.xml`):

```bash
kubectl get chi -n reservation                                   # durum: Completed
kubectl exec -n reservation chi-reservation-reporting-0-0-0 -- \
  clickhouse-client --user admin --password admin -q "SELECT name FROM system.users"
```

### İmajlar

Registry yok. Terraform imajları host'un Docker'ından düğümlere `kind_load` kaynağıyla kopyalar (`images.tf`):

* **Servis imajları** `reservation/<servis>:latest`'ten `reservation/<servis>:local-<imaj kimliğinin ilk 12 hanesi>`
  etiketiyle. İmajın kimliğini `docker image inspect` okur (`external` veri kaynağı). İmaj değişince etiket değişir,
  Terraform yalnızca o imajı yeniden yükler, Helm yalnızca o servisin pod'larını yeniler.
* **Dış imajlar** (Envoy Gateway ve proxy'si, PostgreSQL, Redis, Keycloak) host'ta yoksa bir kez çekilir, sonra
  yüklenir. Düğüm Docker Hub'dan kendisi çekmez. Dış imajlar servis imajlarından önce yüklenir: her yükleme host'ta
  geçici bir tar dosyası açar, hepsi birden diski doldurabilir.

```bash
docker exec reservation-worker crictl images | grep -E 'reservation|envoy|postgres|redis|keycloak'
```

---

## 4. Kurulum adım adım

`terraform apply` tekrar çalıştırmaya güvenlidir: Terraform state'teki kaynaklarla istenen durumu karşılaştırır, yalnızca
farkı uygular. Hiçbir şey değişmediyse plan `No changes` der. Sırayı kaynaklar arasındaki bağımlılıklar belirler:

| Kaynak | Dosya | Ne yapar |
|---|---|---|
| `kind_cluster.this` | `main.tf` | bir kontrol, iki işçi düğümü; 8080, 8088 ve 8180 yalnızca `127.0.0.1`'de; node imajı digest'iyle sabit |
| `kind_load.external` | `images.tf` | Envoy, PostgreSQL, Redis, Keycloak, Collector ve LGTM imajları; altyapınınkiler `reservation-infra/values.yaml`'dan okunur |
| `helm_release.envoy_gateway`, `kind_gateway` | `releases.tf` | `oci://docker.io/envoyproxy/gateway-helm` v1.10.1 (Gateway API CRD'leri dahil), sonra `infra/helm/reservation-kind-gateway`: GatewayClass, EnvoyProxy (sabit NodePort'lar), Gateway; Gateway `Programmed` olana kadar beklenir |
| `kubernetes_secret_v1.this` | `secrets.tf` | `reservation` namespace'i, altyapının ve servislerin sekiz Secret'ı |
| `helm_release.infra` | `releases.tf` | `reservation-infra`; compose'un betikleri değer olarak (`infra/postgres/init`, `infra/redis/start.sh`, `infra/keycloak/reservation-realm.json`, `infra/otel/collector.yaml`); hazır olması beklenir |
| `kind_load.service` | `images.tf` | servis imajlarının `local-...` etiketi ve yüklenmesi |
| `helm_release.services` | `releases.tf` | `reservation` release'i `values-<ortam>.yaml` ile; bütün pod'lar hazır olana kadar beklenir |

Chart bağımlılıklarını (`charts/*.tgz`) Terraform değil `infra/helm/build-dependencies.sh` paketler, imajlar gibi
Terraform'dan önce. Helm sağlayıcısı umbrella'nın paketlerini plan anında okur; Terraform'un apply'da çalıştırdığı bir
komut ona yetişmez. Yerel chart'ların değişikliğini Terraform kaynaklarının özetinden görür (`chartDigest` değeri):
şablon değişince sürüm aynı kalsa da release yükseltilir.

Ne kurulacağını kurmadan görmek: `terraform plan`. Bağımlılık grafiği: `terraform graph | dot -Tsvg > graph.svg`.
Sürenin çoğu imajların düğümlere yüklenmesi (her imaj üç düğüme), Envoy'un ve altyapının hazır olması ve servislerin
açılışı (on JVM aynı anda). Ölçümler step-05.13 belgesinde.

State (`terraform.tfstate`) yerelde, git'e girmez: cluster'ın istemci anahtarını ve kubeconfig'i tutar. Kind sağlayıcısı
aynı kubeconfig'i `infra/terraform/kind/reservation-config`'e de yazar ve `~/.kube/config`'e `kind-reservation`
bağlamını ekler.

### Ortam seçimi

```bash
terraform apply                          # test: her servis iki kopya (varsayılan)
terraform apply -var environment=dev     # dev: tek kopya, daha az bellek
```

`-var` yalnızca o komut için geçerli; bir sonraki düz `terraform apply` test'e döner. Kalıcı yapmak için
`infra/terraform/kind/local.auto.tfvars` dosyasına `environment = "dev"` yaz (git'e girmez, Terraform kendiliğinden okur).

`prod` değerleri (`values-prod.yaml`) örnek dış adresler taşır; kind'da kurulmaz (değişkenin doğrulaması reddeder),
yalnızca render edilip denetlenir.

### Parolalar

`secrets.tf` compose'un yerel varsayılanlarını kullanır (`inventory` / `inventory_owner`, Keycloak `admin`, ...).
`infra/.env` varsa (compose'un okuduğu, git'e girmeyen dosya) oradaki değerler geçer; başka bir dosya için
`-var env_file=<yol>`. Secret'lar dosya olarak bağlanır: servisin pod'unda `/run/secrets/spring.datasource.password`
gibi; anahtar, ayarın adı.

Parolalar state'e yazılmaz: Secret'lar **write-only** alanla (`data_wo`) gönderilir, Terraform değeri cluster'a iletir
ama saklamaz. Bedeli: Terraform değerin değiştiğini göremez; yeniden göndermesi için `secrets_revision` artırılır
(bkz. [Parola değiştirmek](#parola-değiştirmek)).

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
(cd infra/terraform/kind && terraform apply)
```

Chart'ı değiştirdiysen önce `infra/helm/build-dependencies.sh`. Plan yalnızca o servisin etiketini, yüklemesini ve
release'in değerini değiştirir. Yalnızca imajı değişen servisin
pod'ları yenilenir, kesintisiz (`maxUnavailable: 0`):

```bash
kubectl rollout status deployment/inventory-service -n reservation
```

### Kapanış ve kesintisiz dağıtım (ADR-0068)

Bir pod'un kapanışı: **silme → Endpoints'ten çıkış → preStop `sleep` 5 s → SIGTERM → Spring Boot graceful fazı (en çok
30 s: yeni bağlantı yok, eldeki istekler ve Quartz işi biter, exporter'lar flush) → SIGKILL** (grace period 45 s dolarsa).
Readiness SIGTERM'de `REFUSING_TRAFFIC` olur; preStop'ta Envoy ve kube-proxy uç listesini yeniler, bu sırada gelen istekler
karşılanır. Graceful ve faz süresi platform-starter'dan (`server.shutdown`, `spring.lifecycle.timeout-per-shutdown-phase`).

**Canary:** yeni sürüm önce trafiğin bir payıyla. Her pod `reservation.io/track=stable|canary` taşır; `canary.*` ikinci bir
Deployment (`<servis>-canary`) ve Service kurar, gateway'in HTTPRoute'u `<servis>-stable` ve `<servis>-canary` uçlarına
ağırlıkla böler. İç servisler `<servis>` Service'ini çağırır (iki iz birden: canary kopya sayısı oranında pay alır).

```bash
# 1. Canary aç: gateway'e bir canary kopyası, aynı imaj (tag boş) ya da yeni imaj (tag=...), rota 90/10
(cd infra/terraform/kind && terraform apply -var='canary={"api-gateway"={weight=10}}')
kubectl get httproute -n reservation api-gateway -o jsonpath='{.spec.rules[0].backendRefs[*].weight}'   # 90 10
# 2. Payı büyüt (yalnızca rota değişir, pod yenilenmez); geri dönüş: 100 ve 0
kubectl patch httproute -n reservation api-gateway --type=json -p='[{"op":"replace","path":"/spec/rules/0/backendRefs/0/weight","value":50},{"op":"replace","path":"/spec/rules/0/backendRefs/1/weight","value":50}]'
# 3. Kararlı sürümü yükselt (rolling update), sonra canary'yi kaldır (terraform apply, -var yok)
(cd infra/terraform/kind && terraform apply)
# Doğrudan canary'ye bakmak
kubectl port-forward -n reservation svc/api-gateway-canary 18080:8080
```

Ölçüm (Gatling sürekli yükü + saniyede on curl altında rolling, canary 90/10 → 50/50 → 100/0 → kapat; evre başına KO):

```bash
infra/k8s/rollout-measure.sh          # rapor build/rollout-measure ve infra/load-tests/build/reports/gatling
```

Seçici etiketi (`reservation.io/track`) chart'a girince var olan Deployment `helm upgrade` ile değiştirilemez ("field is
immutable"): Deployment'lar bir kez silinip yeniden yaratılır (`kubectl delete deploy -n reservation -l
app.kubernetes.io/part-of=reservation,app.kubernetes.io/component!=infrastructure`, sonra `terraform apply`).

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

### İzler (Grafana, Tempo)

İzler Collector'dan LGTM'e gider (ADR-0056); arayüz ve Tempo'nun API'si cluster dışına açık değil:

```bash
kubectl port-forward -n reservation svc/lgtm 3000:3000 3200:3200
# Grafana: http://localhost:3000 (yerel yönetici admin / admin; anonim erişim kapalı, ADR-0059). Reservation klasöründe
# compose'un panoları, yönetim panosu dahil (okuma modeli ve ClickHouse, ADR-0090). Explore -> Tempo; ya da bir izin kimliğiyle (hata yanıtındaki traceId):
curl -s -H 'Accept: application/json' localhost:3200/api/traces/<traceId> | jq '[.. | objects | select(.key? == "service.name") | .value.stringValue] | unique'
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

Kalıcı değişiklik `values-<ortam>.yaml`'a yazılır. Elle `helm upgrade` ya da `kubectl scale` da çalışır, ama bir
sonraki `terraform apply` chart'taki değere geri döner.

### Kaynaklar ve JVM belleği

Servislerin istek ve sınırları ortamın values dosyasından gelir (`global.resources`; ADR-0064). Bellek isteği sınıra eşit,
CPU sınırı yok. JVM'in bölgelerini imajdaki Paketo memory calculator konteynerin bellek sınırından hesaplar; girdilerinden sınıf payı
(`BPL_JVM_CLASS_ADJUSTMENT`) ve kod önbelleği (`JAVA_TOOL_OPTIONS`) imajda varsayılan (build-logic), thread sayısı
(`BPL_JVM_THREAD_COUNT=50`) chart'ın `global.env`'inde (Spring Boot buildpack'inin kendi varsayılanı imajdakini ezer); ortam
hepsini `global.env` ile ezer. Ölçüm komutları (Windows'ta Git Bash `/api/...` yolunu çevirir: `MSYS_NO_PATHCONV=1`):

```bash
# Hesaplayıcının bölüşümü: pod logunun ilk satırları
kubectl logs -n reservation deploy/inventory-service | grep -m1 "Calculated JVM Memory"
# Çalışma kümesi (working set) ve CPU: metrics-server yok, kubelet'in özeti API sunucusu üzerinden
MSYS_NO_PATHCONV=1 kubectl get --raw /api/v1/nodes/reservation-worker/proxy/stats/summary \
  | jq -r '.pods[] | select(.podRef.namespace=="reservation") | "\(.podRef.name) \((.memory.workingSetBytes/1048576)|floor)Mi \((.cpu.usageNanoCores/1e6)|floor)m"'
# CPU kısılması (throttling): kubelet 1.36'nın cAdvisor'ı cfs metriği vermiyor; cgroup'un kendisi düğümde okunur
uid=$(kubectl get pod -n reservation <pod> -o jsonpath='{.metadata.uid}' | tr - _)
docker exec reservation-worker cat /sys/fs/cgroup/kubelet.slice/kubelet-kubepods.slice/kubelet-kubepods-burstable.slice/kubelet-kubepods-burstable-pod$uid.slice/cpu.stat
# JVM'in gördüğü işlemci ve heap sınırı: Grafana "Reservation: JVM" ya da Prometheus
curl -sG --data-urlencode 'query=jvm_cpu_count' localhost:9090/api/v1/query | jq '.data.result[] | [.metric.service_instance_id, .value[1]]'
```

Deneme için değer elle verilir, kalıcısı values dosyasına yazılır:

```bash
kubectl set env -n reservation deployment/inventory-service BPL_JVM_THREAD_COUNT=50     # rollout başlar
kubectl set env -n reservation deployment/inventory-service BPL_JVM_THREAD_COUNT-       # geri al
```

**Çöp toplayıcı (ADR-0066).** Bayraksız 768Mi pod'da JVM Serial seçer ("server-class" eşiği 2 işlemci ve 1792 MB); chart
`global.env.JAVA_TOOL_OPTIONS: "-XX:+UseZGC"` ve `BPL_JVM_HEAD_ROOM: "20"` verir (ZGC'nin heap'i shmem'de, heap dışı
yapılarıyla birlikte çalışma kümesine girer; hesaplayıcının heap'iyle sınır doldu). Hangi GC'nin koştuğu ve ölçüm:

```bash
# GC adı: Prometheus etiketi (Copy/MarkSweepCompact = Serial, G1 ..., ZGC Minor/Major Pauses ve Cycles)
curl -sG --data-urlencode 'query=sum by (service_name, jvm_gc_name) (increase(jvm_gc_duration_seconds_count[5m]))' localhost:9090/api/v1/query | jq -r '.data.result[] | "\(.metric.service_name) \(.metric.jvm_gc_name)"'
# Başka GC'yi denemek: gc.log ve JFR /tmp'ye; dosyalar ephemeral konteynerle (imajda kabuk yok) okunur ve kopyalanır
kubectl set env -n reservation deployment/inventory-service JAVA_TOOL_OPTIONS="-XX:+UseG1GC -Xlog:gc*:file=/tmp/gc.log -XX:StartFlightRecording=duration=480s,filename=/tmp/gc.jfr"
pod=$(kubectl get pod -n reservation -l app.kubernetes.io/name=inventory-service --field-selector=status.phase=Running --sort-by=.metadata.creationTimestamp -o jsonpath='{.items[-1:].metadata.name}')
kubectl debug -n reservation "$pod" -q --image=busybox:1.37 --target=inventory-service -c dbg -- sleep 1800 &
kubectl exec -n reservation "$pod" -c dbg -- sh -c 'grep -m1 Using /proc/1/root/tmp/gc.log; grep Pause /proc/1/root/tmp/gc.log | tail -3'
kubectl cp -n reservation "$pod:/proc/1/root/tmp/gc.jfr" ./gc.jfr -c dbg      # Windows'ta göreli yol: C:/... pod adı sanılır
jfr view gc-pauses gc.jfr; jfr summary gc.jfr | grep -E "GCPhasePause|ZAllocationStall"
# Çalışma kümesinin içi: cgroup v2 (anon = heap dışı + G1/Serial heap'i; shmem = ZGC heap'i; file = jar ve kütüphaneler)
docker exec reservation-worker sh -c "cd /sys/fs/cgroup/kubelet.slice/kubelet-kubepods.slice/kubelet-kubepods-burstable.slice/kubelet-kubepods-burstable-pod$uid.slice && grep -E '^(anon|file|shmem) ' memory.stat && cat memory.events"
kubectl set env -n reservation deployment/inventory-service JAVA_TOOL_OPTIONS- BPL_JVM_HEAD_ROOM-   # chart'ın değeri geri gelsin diye Helm/Terraform apply
```

Prometheus'un `jvm_gc_duration_seconds` histogramı ZGC'nin eşzamanlı döngülerini de sayar; duraklama için JFR ya da gc.log.

**AOT cache (ADR-0067).** İmaj alınırken buildpack uygulamayı bir kez `training` profiliyle açar ve Project Leyden AOT
cache'ini imaja koyar; çalışma zamanında `-XX:AOTCache` ile yüklenir (`BPL_JVM_AOTCACHE`). Cache yalnızca eğitimdeki JVM
bayraklarıyla yüklenir: `JAVA_TOOL_OPTIONS`'a yeni bir `-XX` bayrağı eklemek cache'i sessizce düşürebilir; açılıştaki durum
satırı ve `-Xlog:aot` bunun için.

```bash
# Cache kullanılıyor mu: platformun açılış satırı (WARN ise bayrak ya da sınıf yolu eğitimden farklı)
kubectl logs -n reservation deploy/inventory-service | grep -E "AOT cache|Started .* in"
# Ret nedeni ve cache'siz karşılaştırma (her ikisi rollout başlatır; geri almak için değişkeni sil)
kubectl set env -n reservation deployment/inventory-service JAVA_TOOL_OPTIONS="-XX:+UseZGC -Xlog:aot"
kubectl set env -n reservation deployment/inventory-service BPL_JVM_AOTCACHE=     # cache yüklenmez, açılış cache'siz ölçülür
# İmajdaki cache ve eğitim koşusunun izi
docker run --rm --entrypoint /layers/paketo-buildpacks_bellsoft-liberica/jre/bin/java reservation/inventory-service:latest -XX:AOTCache=/workspace/aot-cache/application.aot -XX:AOTMode=on -Xlog:aot -version | head -5
```

### Parola değiştirmek

```bash
# infra/.env'de değeri değiştir, sonra sürümü bir artır:
(cd infra/terraform/kind && terraform apply -var secrets_revision=2)
kubectl rollout restart deployment -n reservation        # servisler yeni dosyaları okusun
```

Sürüm artmadıkça Terraform parolayı yeniden göndermez (değeri bilmez). Sonraki `apply`'larda da aynı sürümü ver ya da
`local.auto.tfvars`'a `secrets_revision = 2` yaz; düz `apply` 1'e dönünce Secret'lar bir kez daha yazılır.

PostgreSQL'in rolleri yalnızca ilk açılışta yaratılır; veritabanı parolasını değiştirmenin en kısa yolu
`terraform destroy` + `terraform apply`.

### Testler

```bash
infra/smoke/smoke.sh          # token -> kaynak -> etkinlik -> tutma -> rezervasyon -> ödeme -> tekrar
infra/k8s/disruption.sh       # istekler sürerken pod silme ve rollout; tek hata bile düşürür
```

Servislerin entegrasyon testlerini (Testcontainers) çalıştırmadan önce cluster'ı kapat: ikisi birlikte belleği aşar.

### Kapatmak

```bash
(cd infra/terraform/kind && terraform destroy)   # cluster ve içindeki veri silinir; host'taki imajlar kalır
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
infra/helm/reservation/            umbrella: yedi servis chart'ı, ortam başına values
infra/helm/reservation-infra/      PostgreSQL, Redis, Keycloak, Kafka, ClickHouse (CHI), Collector, LGTM (yalnızca dev ve test)
infra/helm/reservation-kind-gateway/  GatewayClass, EnvoyProxy, Gateway (yalnızca kind)
infra/terraform/kind/              cluster'ı ve bu chart'ları kuran Terraform kodu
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
| `image.tag` | `global.image.tag`, yoksa `appVersion` | Terraform `local-...` verir |
| `image.pullPolicy` | `global.image.pullPolicy` | `IfNotPresent` |
| `port` | | servisin HTTP portu |
| `replicaCount` | `1` | kopya sayısı; 1'den büyükse PDB da yaratılır |
| `database`, `redis` | | `true` ise `SPRING_DATASOURCE_URL`, `SPRING_DATA_REDIS_HOST` global'den |
| `env` | | ek ortam değişkenleri (`tpl` ile işlenir); `global.env` bütün servislere (JVM: `BPL_*`, `JAVA_TOOL_OPTIONS`, ADR-0064), servisinki aynı adı ezer |
| `resources` | `global.resources`, yoksa istek 250m CPU ve 768Mi, sınır 768Mi, CPU sınırı yok | ortam başına `values-<ortam>.yaml`'da; CPU sınırı konmaz, JVM yığını bellek sınırından hesaplanır (ADR-0064) |
| `secret` | `<servis>-secrets` | `/run/secrets`'a bağlanan Secret |
| `startupFailureThreshold` | `global.startupFailureThreshold`, yoksa `60` | 5 saniye aralıkla: açılışa 5 dakika (ölçüm: on JVM birlikte açılırken 170 s, ADR-0064) |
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
5. Secret: `infra/terraform/kind/secrets.tf`'in `secret_data`'sına `<yeni-servis>-secrets` (veritabanı varsa
   `db_services`'e), `tests/plan.tftest.hcl`'deki Secret listesine.
6. `infra/terraform/kind/images.tf`'teki `services`, `infra/helm/build-dependencies.sh`, `check-charts.sh` ve `disruption.sh`'taki `SERVICES` listeleri.
7. `terraform test`, `infra/k8s/check-charts.sh` ve `terraform apply` ile dene.

---

## 7. Denetimler

```bash
infra/k8s/check-charts.sh
```

* `helm lint --strict`: library, altyapı, umbrella (üç ortam), her servis chart'ı tek başına.
* Render: `build/k8s/env-dev`, `env-test`, `env-prod`, `infra`.
* Bağlantı bütçesi (ADR-0073): her ortam için Σ (kopya + maxSurge) × havuz + kayıt servisi + 3 + 10 ≤
  `global.datasource.maxConnections`; dev ve test'te bu değer reservation-infra'nın `max_connections`'ı ile aynı olmalı.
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

Terraform kodu (`infra/terraform/kind` içinde):

```bash
terraform fmt -check -recursive        # biçim
terraform validate                     # sözdizimi ve tipler
tflint --init && tflint                # adlandırma, kullanılmayan değişken, sürüm kısıtı
terraform test                         # tests/plan.tftest.hcl: sahte sağlayıcılarla plan, cluster açılmaz
```

`terraform init -lockfile=readonly` kilit dosyasını değiştirmez: indirilen sağlayıcının sağlama toplamı
`.terraform.lock.hcl`'dekilerle tutmazsa durur. Sağlayıcı sürümünü Dependabot yükseltir, kilit dosyasıyla birlikte.

CI'da (`.github/workflows/ci.yml`): `config` işi chart denetimini ve iki Trivy taramasını, `terraform` işi yukarıdaki
dört Terraform denetimini, `kubernetes (kind)` işi `terraform plan` (özeti işin sayfasında), `apply`, smoke, kesinti
testini ve her durumda `destroy`'u çalıştırır. Düşerse pod'ların durumu ve logları `kubernetes-logs` artifact'ında.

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
| `kind_cluster.this` oluşturulurken düşer; kubelet günlüğünde "kubelet is configured to not run on a host using cgroup v1" | Docker cgroup v1'de | [cgroup v2](#cgroup-v2-windowsta-önemli) |
| `kind_cluster.this` düşer: `address already in use` / `port is already allocated` (8080, 8088, 8180) | compose'daki gateway, web-bff ya da Keycloak açık | `docker compose -f infra/compose.yaml -f infra/compose.apps.yaml stop` |
| Envoy kurulumu `failed pre-install: … certgen not ready` ile düşer | imaj düğümün içinden zamanında inmedi (yavaş ağ) | Terraform dış imajları zaten önceden yükler; yine olursa `docker pull` ile host'a çek, `terraform apply`'ı yeniden çalıştır |
| `helm_release.services` düşer: `error calling include: template: no template "reservation-lib.service"` | umbrella'nın paketlerinde library chart yok (servislerin bağımlılıkları umbrella'dan önce paketlenmemiş) | `infra/helm/build-dependencies.sh`, sonra `terraform apply` |
| `terraform plan`: `Found in Chart.yaml, but missing in charts/ directory` | chart bağımlılıkları paketlenmemiş | `infra/helm/build-dependencies.sh` |
| `kind_load` düşer: `failed to save image … docker save … exit status 1` | host'un diski doldu (her yükleme geçici bir tar açar) | `docker system df`; yer aç, `terraform apply`'ı yeniden çalıştır: yüklenmiş imajlar atlanır |
| `helm_release.infra` düşer: `no matches for kind "HTTPRoute" … ensure CRDs are installed first` | Gateway API CRD'leri henüz kurulmamış (bağımlılık eksik) | `releases.tf`'te release'in `depends_on`'unda `terraform_data.gateway_programmed` olmalı |
| Her şey hazır ama `localhost:8080` / `:8180` yanıt vermiyor, düğümün içinden NodePort 200 | Envoy Service'i `externalTrafficPolicy: Local`: trafik kontrol düğümüne gelir, Envoy pod'u işçi düğümünde | `reservation-kind-gateway` chart'ındaki `externalTrafficPolicy: Cluster` uygulanmış mı: `kubectl get svc -n envoy-gateway-system -o wide` |
| Pod `Pending`, olaylarda `Insufficient memory` | Docker'ın belleği az | [Bellek](#bellek); ya da `-var environment=dev` |
| Pod `ContainerCreating`, olaylarda `FailedMount … secret "…" not found` | Secret yok (elle silindi) | `terraform apply -var secrets_revision=<bir fazlası>`; rollout kendiliğinden tamamlanır, eski kopyalar bu arada hizmet verir |
| Pod `ErrImagePull` / `ImagePullBackOff`, imaj `reservation/...` | imaj düğüme yüklenmemiş (registry yok) | `terraform apply`; yükleme state'te var ama düğümde yoksa `terraform apply -replace='kind_load.service["<servis>"]'` |
| Pod `CrashLoopBackOff` | uygulama açılışta düşüyor (yanlış adres, parola, göç hatası) | `kubectl logs --previous`; en çok: veritabanı parolası Secret'la PostgreSQL'deki rol arasında farklı |
| Pod `Running` ama `0/1`, uzun süre | readiness düşük: veritabanına ulaşamıyor ya da açılış sürüyor | `kubectl port-forward` ile `/actuator/health/readiness`'a bak; açılış on JVM birlikteyken bir dakikayı bulabilir |
| Rollout'tan hemen sonra tek tük 502 (`PLT-API-0001`) ya da 500 (`PLT-SYS-0001`), servis logunda `Request cancelled` ya da `IOException: closed` | yeni kopya ısınmamış, servisler arası çağrının 2 saniyesi doldu | ısınma açık mı: pod logunda `Isınma bitti (… ms): token alındı, 3 istekten 3 yanıt` olmalı (ADR-0051); `RESERVATION_WARMUP_ENABLED=false` varsa kaldır. step-05.12'den beri 500 yerine 502 `PLT-API-0001` (ADR-0053); kalan JIT ısınması step-06.9'da (Leyden AOT cache) |
| `check-charts.sh`'ta `failed downloading schema … lookup raw.githubusercontent.com … i/o timeout` | kubeconform'un ikili dosyası doğrudan bir DNS sunucusuna soruyor | betik kubeconform'u imajdan çalıştırır; Docker'ın DNS'i host'unkini kullanır |
| Trivy geçti ama bir ortamın dosyaları raporda yok | Trivy `dev` adlı klasörü `/dev` sanıp atlar | render klasörleri `env-<ortam>`; `--debug` çıktısında `Skipping path` ara |
| Trivy depo taramasında `WARN … chart …` ve kapı geçer | chart render edilemedi (zorunlu değer eksik), taranmadı | `infra/trivy/config.yaml`'daki `values` ve `set-file`; render edilmiş manifest taraması bunu yakalar |
| Docker Desktop yeniden başladı, cluster tuhaf | düğüm container'ları yeniden başladı | `terraform destroy && terraform apply`: imajlar host'ta olduğu için indirme yok |
| `terraform plan` her seferinde Secret'ları değiştirmek istiyor | `secrets_revision` bir komutta verildi, sonrakinde verilmedi | aynı sürümü hep ver ya da `local.auto.tfvars`'a yaz |
| `Error acquiring the state lock` | başka bir `terraform` komutu sürüyor ya da yarıda kesildi | öbürü bitsin; kesildiyse `terraform force-unlock <kimlik>` |

---

## 9. Komut özeti

```bash
infra/helm/build-dependencies.sh                 # chart bağımlılıkları (apply'dan önce)
cd infra/terraform/kind
terraform init                                   # bir kez
terraform plan                                   # ne değişecek
terraform apply                                  # kur / güncelle (test ortamı)
terraform apply -var environment=dev             # tek kopya
terraform apply -var='canary={"api-gateway"={weight=10}}'   # gateway'e canary, rota 90/10 (ADR-0068)
terraform output                                 # adresler, kubectl bağlamı, imajlar
terraform destroy                                # sil
cd ../../..

infra/smoke/smoke.sh                             # uçtan uca
infra/k8s/disruption.sh                          # kesintisiz mi (kopya silme, rollout restart, canary evresi)
infra/k8s/rollout-measure.sh                     # Gatling yükü altında rolling ve canary geçişi ölçümü (ADR-0068)
infra/k8s/check-charts.sh                        # lint, render, kubeconform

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
