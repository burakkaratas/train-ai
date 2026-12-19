# step-05.10: Kubernetes ve Helm, yerelde kind ile

Karar: [ADR-0050](../adr/0050-kubernetes-helm-kind.md), ısınma [ADR-0051](../adr/0051-readiness-isinmadan-sonra.md) · El kitabı: [infra/k8s/README.md](../../infra/k8s/README.md) · İmaj ve Trivy: [ADR-0049](../adr/0049-konteyner-imaji-trivy-smoke.md) ·
Ortam profilleri: [ADR-0045](../adr/0045-ortam-profilleri.md) · Bağımsız build: [ADR-0005](../adr/0005-mikroservisler-monorepo-bagimsiz-build.md)

## Bu adımda ne yaptık?

Beş servis ve altyapı ilk kez Kubernetes'te çalışıyor. Cluster yerelde ve CI'da aynı dosyadan açılıyor; servisler
Helm chart'larıyla kuruluyor; smoke testi compose'dakiyle aynı adreslerden (`localhost:8080`, `localhost:8180`) geçiyor.

```text
infra/k8s/kind-cluster.yaml            cluster: bir kontrol, iki işçi düğümü; 8080 ve 8180 port eşlemesi
infra/k8s/gateway.yaml                 GatewayClass, EnvoyProxy (sabit NodePort'lar), Gateway (iki dinleyici)
infra/k8s/up.sh                        tek komut: cluster, imajlar, Envoy Gateway, sırlar, altyapı, servisler
infra/k8s/down.sh                      cluster'ı sil
infra/k8s/secrets.sh                   Secret'lar: compose'un yerel varsayılanları ya da infra/.env
infra/k8s/check-charts.sh              helm lint, helm template, kubeconform
infra/k8s/disruption.sh                pod silme ve rollout sırasında kesintisiz istek denetimi
infra/k8s/install-tools.sh             CI için kind, kubectl, helm (sha256 ile)
infra/helm/reservation-lib/            library chart: Deployment, Service, ConfigMap, PDB, HTTPRoute şablonları
<servis>/helm/                         servisin chart'ı: port, karşı servislerin adresleri
infra/helm/reservation/                umbrella chart: beş servis, ortam başına values
infra/helm/reservation-infra/          PostgreSQL, Redis, Keycloak (yalnızca dev ve test)
```

1. **Cluster: kind.** Bir kontrol, iki işçi düğümü; node imajı `kindest/node:v1.36.4` digest'iyle. Yerelde ve CI'da
   aynı dosya.
2. **Chart'lar: library + servis başına + umbrella.** Güvenlik ayarları, probe'lar, kapanış ve etiketler yalnızca
   `reservation-lib`'de; servis chart'ı yalnızca portunu ve karşı servislerin adreslerini yazar. Ortam farkı
   `values-dev|test|prod.yaml`'da: profil, adresler, kopya sayısı.
3. **Altyapı kendi chart'ında.** compose'un betikleri (`--set-file`) aynen: aynı roller, ACL, realm. Root değil, kök
   dosya sistemi salt okunur (Keycloak `start-dev` hariç, istisnası gerekçeli).
4. **Giriş: Gateway API + Envoy Gateway.** 8080 gateway'e, 8180 Keycloak'a; compose'la aynı adresler.
5. **Sırlar Secret'ta, dosya olarak.** `/run/secrets/spring.datasource.password` gibi; platform `configtree:` ile
   okur (ADR-0045). Değerleri `infra/k8s/secrets.sh` yaratır.
6. **Probe'lar ve kapanış.** startup, liveness (dış bağımlılık yok), readiness (veritabanı var, Redis yok);
   `preStop` 5 saniye bekler, sonra graceful shutdown. `maxUnavailable: 0`, iki kopya iki düğüme yayılır, PDB.
7. **Platformda iki değişiklik.** Probe'lar her serviste açık, readiness veritabanı olan serviste `db`'yi de bekler;
   Keycloak'un iç adresi tek ayardan (`reservation.keycloak.internal-uri`): anahtar ve token adresi ondan türer.
8. **Kalite.** `check-charts.sh`: lint, render, kubeconform; Trivy depoyu ve render edilmiş manifestleri tarar; CI'da
   kind'da kurulum, smoke ve kesinti testi.
9. **Isınma readiness'tan önce (ADR-0051).** Platformun `ReadinessWarmup`'ı servisin token'ını alır, kendi readiness
   ucunu üç kez çağırır; kopya ancak sonra trafik alır. CI'daki ilk kırmızının (soğuk kopya, 502) düzeltmesi.

## Cluster nerede çalışıyor?

Kubernetes bilgisayarın kendisinde, **Docker Desktop'ın içinde** çalışıyor. kind ("Kubernetes in Docker") her
Kubernetes düğümünü bir Docker container'ı olarak açar; container'ın içinde kubelet ve containerd çalışır, pod'lar o
container'ın içinde birer container olur.

```text
Windows
└── Docker Desktop (WSL 2 sanal makinesi, cgroup v2)
    ├── reservation-control-plane   kindest/node:v1.36.4   API server, etcd, scheduler
    │                                                       127.0.0.1:8080 -> 30080, 127.0.0.1:8180 -> 30180
    ├── reservation-worker          kindest/node:v1.36.4   pod'lar
    └── reservation-worker2         kindest/node:v1.36.4   pod'lar
```

```bash
docker ps --filter name=reservation-        # üç düğüm, üç container
kubectl config current-context              # kind-reservation (~/.kube/config)
kubectl get nodes -o wide
kubectl get pods -n reservation -o wide     # hangi pod hangi düğümde
```

* **İstek nasıl içeri giriyor?** `localhost:8080` → kontrol düğümü container'ının 30080 portu (kind'ın port
  eşlemesi) → Envoy'un NodePort Service'i → Envoy proxy pod'u → HTTPRoute → `api-gateway` Service'i → gateway pod'u.
  Keycloak için aynı yol 8180 ve 30180 ile.
* **Veri nerede?** PostgreSQL'in ve Keycloak veritabanının diskleri (PVC) kind'ın `local-path` sağlayıcısıyla işçi
  düğümü container'ının içindeki bir klasörde. `infra/k8s/down.sh` cluster'ı silince veri de gider; compose'un volume'ları
  etkilenmez.
* **İmajlar nereden geliyor?** Registry yok. `up.sh` imajları host'un Docker'ından `kind load docker-image` ile işçi
  düğümlerine kopyalar. Bizim beş imajımız da, dış imajlar da (Envoy, PostgreSQL, Redis, Keycloak) böyle yüklenir;
  düğüm Docker Hub'dan kendisi çekmez.
* **Araçlar:** `kind`, `kubectl`, `helm` yerelde PATH'te olmalı (sürümler ADR-0050'de); kubeconform Docker imajından çalışır.
  `install-tools.sh` yalnızca CI'daki Linux makinesi için; yerel makineye bir şey kurmaz.

## Öğrenilecekler

* **Düğüm bir container olabilir.** Kubernetes için düğüm, kubelet'in çalıştığı bir makinedir; kind'da o makine bir
  container. Cluster'ı silmek üç container'ı silmek: saniyeler sürer, iz bırakmaz.
* **cgroup v2 zorunlu.** Kubernetes 1.35'ten beri kubelet cgroup v1'li bir makinede açılmaz ("kubelet is configured
  to not run on a host using cgroup v1"). Docker Desktop'ın WSL çekirdeği eskiyse v1'dedir: `docker info -f
  '{{.CgroupVersion}}'` `2` demeli. Çözüm WSL'i güncellemek (`wsl --update`) ve `~/.wslconfig`'e
  `kernelCommandLine = cgroup_no_v1=all` yazmak, sonra `wsl --shutdown` ve Docker Desktop'ı yeniden başlatmak.
* **Helm'in beklemesi indirmeyi de kapsar.** `helm --wait --timeout 5m` pod'un hazır olmasını bekler; imajı çekmek de
  bu sürenin içinde. Yavaş bir ağda Envoy'un imajı 5 dakikada inmedi ve kurulum düştü. Dış imajları host'ta bir kez
  çekip düğümlere yüklemek kurulumu ağdan ayırır; düğümde zaten olan imajı kind atlar.
* **`externalTrafficPolicy`: Local ya da Cluster.** İlk kurulumda her şey hazırdı ama `localhost:8180` yanıt
  vermedi. Halka halka denendi: düğümün içinden NodePort 200, kontrol düğümünün IP'sine dışarıdan zaman aşımı. Envoy
  Gateway Service'ini `Local` açar: düğüme gelen trafik yalnızca o düğümdeki pod'a gider. kind'ın port eşlemesi kontrol
  düğümünde, Envoy'un pod'u işçi düğümünde; kontrol düğümünde pod olmadığı için kube-proxy dış trafik için kural bile
  yazmaz (`iptables -t nat -S KUBE-EXT-…`). `Cluster` trafiği başka düğümdeki pod'a iletir, karşılığında istemcinin
  adresi maskelenir. Bulutta yük dengeleyici yalnızca pod'u olan düğümlere trafik gönderdiği için `Local` orada iyi bir
  varsayılan: istemci adresi korunur, fazladan bir atlama olmaz.
* **Altyapının imaj listesi chart'tan.** `up.sh` dış imajları elle yazmaz: altyapı chart'ını `helm template` ile
  render edip `image:` satırlarını okur. Sürüm tek yerde, `infra/helm/reservation-infra/values.yaml`'da.
* **Geçen bir tarama neyi taradı?** Trivy'nin kapısı iki kez sessizce eksik taradı. Depo taramasında render
  edilemeyen chart yalnızca bir uyarıyla atlanıyordu (zorunlu değerler `infra/trivy/config.yaml`'a bu yüzden yazıldı).
  Render edilmiş manifest taramasında `build/k8s/dev` hiç taranmadı: Trivy kök dosya sistemindeki `/dev`'i atlar,
  hedefin içindeki `dev` klasörünü de onunla karıştırır (`--debug`: `Skipping path path="dev"`). Klasörler artık
  `env-dev`, `env-test`, `env-prod`. "rc=0" yetmez; raporun dosya listesine bak.
* **İstisna da sınanır.** `--ignorefile /dev/null` ile aynı tarama düşmeli ve tam olarak istisnadaki bulguları
  göstermeli (KSV-0014, iki KSV-0109). Glob'un yolu tutmazsa istisna sessizce boşa düşer, kapı da düşer; tersi daha
  tehlikeli: fazla geniş bir glob başka bulguları da örter.
* **Aynı araç, aynı imaj.** kubeconform'un Windows ikili dosyası şemaları indiremedi: Go'nun DNS istemcisi
  bağdaştırıcıların bütün DNS sunucularını kullanır, Wi-Fi'daki ikinci sunucu (8.8.8.8) bu ağdan erişilemiyordu; curl
  Windows'un çözücüsüyle aynı adresi bulabiliyordu. kubeconform artık Trivy gibi digest'i sabit imajından çalışır:
  yerelde ve CI'da aynı sürüm, aynı çözücü.
* **İki kopya, tek göç.** Aynı anda açılan iki booking kopyasından biri Flyway geçmiş tablosunu yaratıp göçleri
  uyguladı, diğeri bir saniye sonra şemayı güncel buldu: Flyway veritabanı kilidiyle bekletir. Quartz'ın JDBC deposu
  "clustered": iki kopya da `booking.qrtz_scheduler_state`'e giriş yapar, bir tetiklemeyi satır kilidiyle yalnızca biri
  alır.
* **Kesinti yok, nasıl?** `maxUnavailable: 0` yeni kopya hazır olmadan eskisini kapatmaz; readiness yeni kopyaya
  ancak hazır olunca trafik verir; `preStop`'taki bekleme, kopya Service'ten çıkarılırken gelen istekleri karşılar;
  sonra graceful shutdown işlenen istekleri bitirir. Birini kaldır, `disruption.sh` hatayı sayar.

## Java özellikleri

| Özellik | Nerede | Neden |
|---|---|---|
| Sanal thread (Loom, [JEP 444](https://openjdk.org/jeps/444)) | `ReadinessWarmup`: ısınma `Thread.ofVirtual()` ile ayrı bir thread'de | açılış thread'i ısınmayı sınırlı süre bekler (`Thread.join(Duration)`); süre dolunca ısınma kesilir (`interrupt`), açılış sürer |
| Record ([JEP 395](https://openjdk.org/jeps/395)) | `ReadinessWarmup.Result` | ısınmanın sonucu değiştirilemez bir değer; testler `equals` ile karşılaştırır |

Bir sonraki biçim step-06.5'te: "bir işi süreyle çalıştır, süre dolunca iptal et" Structured Concurrency'nin
([JEP 505](https://openjdk.org/jeps/505), Java 25'te önizleme) `StructuredTaskScope`'u ve zaman aşımıyla doğrudan
yazılır; elle `join` ve `interrupt` gerekmez.

## Kendin dene

Önce imajlar (step-05.9), sonra cluster:

```bash
docker info -f '{{.CgroupVersion}}'                       # 2 olmalı
docker compose -f infra/compose.yaml -f infra/compose.apps.yaml stop   # 8080 ve 8180 boşalsın
infra/k8s/up.sh                                           # test ortamı, her servis iki kopya
infra/smoke/smoke.sh
infra/k8s/disruption.sh
infra/k8s/down.sh
```

Cluster'ın içine bak:

```bash
docker exec reservation-worker crictl images | grep -E 'reservation|envoy|postgres'   # düğümdeki imajlar
kubectl get gateway,httproute -n reservation
kubectl describe pod -n reservation -l app.kubernetes.io/name=inventory-service | grep -A3 -E 'Liveness|Readiness'
```

## Ölçüm

Bu makinede (Docker Desktop, WSL 2, 15,5 GiB), test ortamı: beş servis ikişer kopya, altyapı, Envoy.

| Ölçülen | Sonuç |
|---|---|
| `up.sh`, ilk kurulum (dış imajlar host'tan yüklenerek) | 670 s; ısınmalı imajlarla 668 s |
| Smoke testi | 15 s; ısınmalı imajlarla 8,6 s |
| Kesinti testi (iki pod silme, iki rollout) | 127 s, 338 istek, 0 hata; ısınmalı imajlarla 131 s, 362 istek, 0 hata |
| Düğümlerin belleği | kontrol 1,3 GiB, işçiler 2,5 ve 2,9 GiB |
| Açılış, on kopya aynı anda | gateway 7 s; booking, payment, notification 53–58 s |
| Açılış, tek kopya (rollout) | inventory 24 s |
| `check-charts.sh` | 11 s; 74 kaynak geçerli |

Açılışların uzunluğu CPU paylaşımından: istek 100m, sınır yok; on JVM aynı anda derleme yapar.

### Isınmamış kopya ve readiness (ADR-0051)

İlk commit'te CI'daki kind işi smoke'ta düştü: booking'in inventory'den tutma okuması 2 saniyelik istemci süresini
aştı (`Request cancelled`), 502. inventory 4 saniye önce açılmıştı. Yerelde de rollout'tan hemen sonra görüldü.
Readiness "istek alabilir" der, "hızlı yanıt verir" demez.

Düzeltme platformda: `ReadinessWarmup` bir `ApplicationRunner`. Spring Boot onu web sunucusu açıldıktan sonra,
readiness `ACCEPTING_TRAFFIC` olmadan önce çalıştırır. Servisin kendi token'ını alır, o token'la kendi readiness
ucuna üç istek atar. Bu istekler Tomcat'i, güvenlik zincirini, imza anahtarlarını (JWKS) ve veritabanı havuzunu
ısıtır. Isınma sırasında readiness 503 döner, Kubernetes kopyaya trafik göndermez. Süre sınırlı (30 saniye); Keycloak
kapalıysa token alınamaz, servis yine açılır.

Ölçüm, inventory'nin her rollout'undan hemen sonra (`kubectl set env ... RESERVATION_WARMUP_ENABLED=false|true`,
`rollout status`, ardından smoke ve gateway üzerinden dört `GET /api/v1/events`), üçer tur:

| Isınma | Smoke | İlk dört isteğin en uzunu |
|---|---|---|
| kapalı | 3 turda 1 geçti: bir 502 (`Request cancelled`), bir 500 | 2,6 s |
| açık | 3 turda 3 geçti | 0,96 s |

Isınma kopya başına 2,6–7,5 saniye sürdü (on kopya aynı anda açılırken). İlk kurulumda smoke 15 saniyeden 8,6
saniyeye indi.

**Yeni bulgu: 500.** Isınmasız turlardan biri 502 değil 500 `PLT-SYS-0001` döndü. Süre başlıklar geldikten sonra,
gövde okunurken doldu. Spring bunu `ResourceAccessException` olarak değil, gövdeyi çözemeyen bir
`RestClientException` olarak atar (altında `IOException: closed`); handler onu tanımaz. Doğru yer handler'a bir
yöntem daha eklemek değil: istemci hatası kaynağında açık tipe (`ApiCallException`) çevrilmeli (ADR-0016'nın dört
tipi). step-05.12'nin konusu (#43). Isınma bu yolu rollout'ta seyrekleştirir, kaldırmaz.

Kalan ısınma, JIT'in henüz derlemediği kod, step-06.4'te AOT önbelleğiyle ölçülecek (#40).

## Kır ve gör

| Bozma | Sonuç |
|---|---|
| inventory'den `readinessProbe` ve `startupProbe`'u kaldır (`kubectl patch`), `infra/k8s/disruption.sh` | 136 isteğin 126'sı başarısız (502, bağlantı hatası): yeni kopya açılmadan hazır sayılır, eskisi kapatılır |
| `payment-service-secrets`'ı sil, `kubectl rollout restart deployment/payment-service` | yeni kopya `ContainerCreating`'de kalır (`FailedMount: secret … not found`), eski iki kopya hizmete devam eder (`maxUnavailable: 0`); `secrets.sh` sonrası rollout kendiliğinden tamamlanır |
| Render edilmiş bir manifest'e `privileged: true` | Trivy kapısı düşer: KSV-0017 (HIGH) |
| Trivy'yi `--ignorefile /dev/null` ile | düşer: KSV-0014 (keycloak), KSV-0109 (postgres, redis), istisnaların tam karşılığı |
| `check-charts.sh`'ta klasör adını `env-dev` yerine `dev` yap | Trivy dev ortamını taramaz, kapı geçer (`--debug`: `Skipping path path="dev"`) |
| `gateway.yaml`'dan `externalTrafficPolicy: Cluster`'ı kaldır | `localhost:8080` ve `:8180` yanıt vermez; düğümün içinden NodePort 200 döner |
| Isınmayı kapat (`kubectl set env deployment/inventory-service RESERVATION_WARMUP_ENABLED=false`), rollout bitince smoke | 3 turda 2 kez düşer: 502 (`Request cancelled`) ve 500 (gövde okunurken süre doldu, #43); ısınma açıkken 3 turda 3 geçer |
| `infra/trivy/config.yaml`'dan `set-file` satırlarını kaldır, `trivy fs --config infra/trivy/config.yaml .` | altyapı chart'ı render edilemez, yalnızca WARN; kapı geçer (render edilmiş manifest taraması bu yüzden var) |
| Docker cgroup v1'deyken `infra/k8s/up.sh` | `kind create cluster` düşer; `--retain` ve düğümdeki kubelet günlüğü: "kubelet is configured to not run on a host using cgroup v1" |
| `up.sh`'tan "Dış imajlar" adımını çıkar, yavaş bir ağda (Envoy kurulumu `--timeout 5m` iken) | `failed pre-install: … eg-gateway-helm-certgen not ready`: imaj düğümün içinden 5 dakikada inmedi (ilk kurulumda yaşandı) |
