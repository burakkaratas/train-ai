---
status: "accepted"
date: 2026-12-19
decision-makers: [proje ekibi]
---

# Kubernetes: yerelde ve CI'da kind; servis başına Helm chart'ı ortak library chart'tan; altyapı kendi küçük chart'ında; giriş Gateway API ve Envoy Gateway

## Bağlam ve Problem

step-05.9'dan beri servislerin imajı var ve compose'da birlikte çalışıyorlar. Hedef ortam Kubernetes (issue #19);
step-05.13 kurulumu Terraform'la koda bağlayacak, step-06.4 JVM ayarlarını Kubernetes'te ölçecek. Bu adım beş servisi
bir cluster'da, birden fazla kopyayla, ortam profilleriyle (ADR-0045) çalıştırır. Sistem **yerelde de** tek komutla
kurulmalı: geliştirici kendi makinesinde CI'daki cluster'ın aynısını açabilmeli.

Beş soru var:

* **Cluster:** yerelde ve CI'da hangi Kubernetes?
* **Yapılandırma:** manifestler nasıl yazılır, ortam farkları (`dev`, `test`, `prod`) nerede durur?
* **Altyapı:** PostgreSQL, Redis ve Keycloak nerede çalışır?
* **Giriş:** cluster'ın dışından gateway'e nasıl gelinir?
* **Çalışma kuralları:** sırlar, probe'lar, kapanış, göçler ve birden fazla kopya.

## Karar Etkenleri

* Yerel ve CI aynı: aynı cluster tanımı, aynı chart, aynı values dosyası, aynı smoke testi (ADR-0049).
* Tanım kodda: cluster da (düğüm sayısı, port eşlemeleri) depoda bir dosya; arayüzden yapılan ayar yok.
* Servisler bağımsız build'ler (ADR-0005); bir servisin dağıtım tanımı da servisle birlikte durabilmeli.
* Ortam farkı yalnızca values dosyasında; imaj ve şablon aynı.
* Sır yok: values dosyalarında ve manifestlerde parola yok (ADR-0045'in "yapılandırmada sır yok" kuralı).
* Tek kaynak: compose'un hazırlık betikleri (PostgreSQL rolleri, Redis ACL, Keycloak realm'i) Kubernetes'te de aynı
  dosyalardan; kopyası yok.
* Bakımı süren, açık kaynak araçlar; sürümler sabit.
* Trivy'nin yapılandırma kapısı (ADR-0049) chart'ları da tarar: root, `privileged`, yazılabilir kök dosya sistemi
  build'i kırar.

## Değerlendirilen Seçenekler

Cluster:

* **kind** (Kubernetes in Docker, kubernetes-sigs)
* **Docker Desktop'ın Kubernetes'i** (içeride kubeadm ya da kind sağlayıcısı)
* **k3d** (k3s'i Docker'da çalıştırır)
* **minikube**

Yapılandırma:

* **Library chart ve servis başına chart** (ortak şablonlar library chart'ta; her servisin kendi chart'ı, servisin
  klasöründe; tek kurulum için bir umbrella chart)
* **Tek chart, servis haritası** (ortak şablonlar values'taki `services:` haritası üzerinde döner)
* **Kustomize** (taban manifestler, ortam başına overlay)
* **Düz YAML** (ortam başına ayrı manifestler)

Altyapı:

* **Cluster'da, kendi küçük chart'ımızla** (resmi imajlar, compose'un betikleri)
* **Operatörlerle** (PostgreSQL için CloudNativePG, Keycloak için Keycloak Operator)
* **Bitnami chart'ları**
* **Cluster dışında, compose ile**

Giriş:

* **Gateway API ve Envoy Gateway**
* **Gateway API ve Traefik**
* **Ingress ve ingress-nginx**
* **Denetleyicisiz, NodePort**

## Karar

1. **Cluster kind** (v0.33.0), node imajı `kindest/node:v1.36.4` digest'iyle sabit (kind'ın önerisi: digest olmadan
   aynı etiket farklı imaj olabilir). Cluster `infra/k8s/kind-cluster.yaml`'da: bir kontrol düğümü, iki işçi düğümü (iki
   kopya iki düğüme dağılsın, bir düğüm boşaltılınca istekler sürsün). İmajlar `kind load` ile yüklenir, registry
   gerekmez. CI'da aynı dosya.
   * 1.37 yerine 1.36: kind v0.33.0'ın varsayılanı 1.37.0, ama yerel kubectl 1.36, Envoy Gateway v1.10 1.34–1.37'yi
     sınıyor; şema doğrulaması (kubeconform) yeni sürüme geç yetişebiliyor. Yeni sürüme ayrı bir adımda geçilir.
   * Dış imajlar da (Envoy Gateway ve proxy'si, PostgreSQL, Redis, Keycloak) host'ta bir kez çekilip `kind load` ile
     işçi düğümlerine yüklenir; düğüm Docker Hub'dan kendisi çekmez. Altyapının imaj listesi altyapı chart'ının
     render çıktısından okunur, sürüm tek yerde kalır.
   * Docker'ın cgroup v2'de olması gerekir: Kubernetes 1.35'ten beri kubelet cgroup v1'de açılmaz.
2. **Library chart ve servis başına chart.**
   * `infra/helm/reservation-lib` (`type: library`): Deployment, Service, ConfigMap, PodDisruptionBudget, HTTPRoute
     şablonları ve ortak etiketler. Güvenlik ayarları (root değil, salt okunur kök dosya sistemi, yetenekler kapalı,
     seccomp) yalnızca burada.
   * `<servis>/helm`: servisin chart'ı, library chart'a bağımlı; yalnızca servise özgü değerler (port, karşı servislerin
     adresleri). Servisin build'i gibi chart'ı da kendi klasöründe (ADR-0005).
   * `infra/helm/reservation`: umbrella chart; beş servis chart'ını bağımlılık olarak alır, ortam başına values dosyası
     (`values-dev.yaml`, `values-test.yaml`, `values-prod.yaml`) burada. Tek `helm upgrade --install`.
3. **Altyapı cluster'da, kendi küçük chart'ında** (`infra/helm/reservation-infra`), ayrı bir release olarak: resmi
   imajlar (`postgres:18.7`, `redis:8.12.2`, `quay.io/keycloak/keycloak`), compose'un betikleri kurulumda `--set-file`
   ile aynı dosyalardan. Yalnızca `dev` ve `test` içindir; `prod` values'u harici adresleri alır (yönetilen veritabanı,
   Redis, Keycloak). Altyapı önce kurulur ve hazır olması beklenir, servisler sonra; servisler açılışta veritabanını
   bulamayıp yeniden başlamaz.
4. **Giriş Gateway API ve Envoy Gateway** (v1.10.1, Gateway API v1.6.1 CRD'leri chart'la gelir). Gateway iki dinleyiciyle:
   8080 gateway servisine, 8180 Keycloak'a. kind'da Envoy'un Service'i sabit NodePort'larla ve
   `externalTrafficPolicy: Cluster` ile açılır (port eşlemesi kontrol düğümünde, Envoy'un pod'u işçi düğümünde;
   Envoy Gateway'in varsayılanı `Local` o trafiği düşürür), cluster dosyasındaki
   port eşlemesi onları `localhost:8080` ve `localhost:8180`'e bağlar: compose'daki adreslerin aynısı, smoke testi
   değişmeden çalışır, token'ın `iss` değeri (`http://localhost:8180/...`) aynı kalır. GatewayClass, EnvoyProxy ve
   Gateway kind'a özgü olduğu için `infra/k8s/`'de; chart'lar yalnızca HTTPRoute üretir (prod'un kendi Gateway'i olur).
5. **Sırlar** servis başına bir Kubernetes Secret'ta, chart'ta değil. Anahtar ayarın adı
   (`spring.datasource.password`), Secret `/run/secrets`'a dosya olarak bağlanır; platform onu okur (ADR-0045). Secret'ı
   yerelde ve CI'da kurulum betiği compose'un yerel varsayılanlarıyla yaratır; step-05.13'te Terraform yaratır.
   Keycloak'un realm dosyası da (istemci sırlarını içerir) ConfigMap'te değil, Secret'ta.
6. **Probe'lar** Spring Boot'un liveness ve readiness gruplarından; açılış için ayrı `startupProbe`. Readiness'ta
   veritabanı var, Redis yok: veritabanı olmadan servis iş yapamaz; Redis kapalıyken servis Redis'siz yolla çalışır
   (ADR-0032). Liveness'ta dış bağımlılık yok: veritabanı düşünce kopyalar yeniden başlatılmaz.
7. **Kapanış:** `preStop` Kubernetes'in kendi `sleep` eylemiyle (imajda kabuk yok, `sh -c sleep` çalışmaz); kopya
   Service'ten çıkarılana kadar istek almaya devam eder, sonra Spring Boot'un graceful shutdown'u (ADR-0044'te Quartz
   işlerin bitmesini bekler). `terminationGracePeriodSeconds` ikisinin toplamından büyük.
8. **Göçler servis açılırken** (bugünkü gibi, Flyway); ayrı bir Job yok. İki kopya aynı anda açılınca Flyway'in
   veritabanı kilidi göçü tek kopyaya yaptırır (Doğrulama).
9. **Chart'ın kalitesi:** `helm lint --strict`, `helm template` çıktısı kubeconform'la Kubernetes 1.36 şemasına karşı,
   Trivy yapılandırma taraması (ADR-0049'daki kapı). CI'da ayrıca kind'da kurulum ve smoke. kubeconform (v0.8.0)
   Trivy gibi digest'i sabit imajından çalışır: yerelde ve CI'da aynı sürüm, ayrıca kurulmaz. Windows'ta ikili dosya
   şemaları indiremedi: Go'nun DNS istemcisi bağdaştırıcıların bütün sunucularını dener, erişilemeyen biri isteği düşürür.
   Trivy'nin depo taraması render edemediği chart'ı yalnızca uyarıyla atladığı için CI ayrıca `check-charts.sh`'ın
   render ettiği manifestleri tarar (orada render hatası betiği düşürür); ortam klasörleri `env-<ortam>`, çünkü Trivy
   `dev` adlı klasörü `/dev` sanıp atlar. Altyapı chart'ının iki bulgusu (KSV-0014 Keycloak `start-dev`, KSV-0109
   betiklerdeki parola değişkeni adları) gerekçeli ve süreli istisna (`infra/trivy/trivyignore.yaml`, 2027-06-30).
10. **Keycloak'un iç adresi platformda:** token'ın `iss` değeri dış adres (`http://localhost:8180/...`), servisler
   Keycloak'a cluster içinden ulaşır. Platform tek ayardan (`reservation.keycloak.internal-uri`) anahtar adresini
   (`jwk-set-uri`) ve istemcinin token adresini türetir; verilmezse ikisi de issuer'dan. compose da aynı ayarı kullanır.
   ConfigMap'te ayrı `..._TOKEN_URI` anahtarı kalmaz (Trivy KSV-0109 onu sır sanıyordu).

### Neden

* **kind:** cluster bir YAML dosyası; yerelde ve CI'da aynı. Kubernetes projesinin kendi testlerinde kullandığı araç,
  standart Kubernetes (k3s gibi ayrılan bileşen yok). Docker Desktop'ın Kubernetes'i de içeride kind kullanabiliyor,
  ama ayarı arayüzden yapılıyor, depoda durmuyor ve CI'da yok. minikube'ün sanal makine sürücüleri bu projede gereksiz.
* **Dış imajları önceden yüklemek:** Helm'in beklemesi imajın inmesini de kapsar. İlk kurulumda Envoy'un imajı düğümün
  içinden 5 dakikada inmedi, `helm --wait` düştü. Host'un Docker'ı imajı bir kez tutar; cluster yeniden açılınca indirme
  tekrarlanmaz, kurulumun süresi ağdan bağımsız olur.
* **Library chart:** servisin dağıtım tanımı servisle birlikte durur; servis ayrı bir depoya taşınsa chart'ı da gider.
  Servisler ayrı ayrı sürülebilir ve kurulabilir (bir servisin chart'ı tek başına `helm install`). Ortak kurallar
  (güvenlik ayarları, probe'lar, etiketler) tek yerde; bir servis onları atlayamaz. Bedeli dosya sayısı ve umbrella'nın
  `helm dependency build` adımı.
* **Kendi altyapı chart'ımız:** compose'daki betiklerin aynısı çalışır; testler (Testcontainers), compose ve cluster
  aynı rolleri, ACL'yi ve realm'i görür. Bitnami Ağustos 2025'ten beri ücretsiz imaj ve chart yayınlamıyor. Operatörler
  üretime en yakın yol, ama yedekleme ve failover bu adımın konusu değil; yönetilen servis kullanan bir prod'da hiç
  kurulmaz.
* **Gateway API ve Envoy Gateway:** ingress-nginx Mart 2026'da emekliye ayrıldı (yeni sürüm ve güvenlik yaması yok);
  Kubernetes projesi Gateway API'yi öneriyor. Envoy Gateway CNCF'nin Envoy projesinin parçası, Gateway API'nin standart
  kaynaklarıyla çalışır; denetleyici değişse chart'taki HTTPRoute değişmez. NodePort üretimdeki giriş katmanının provası
  olmazdı.

## Sonuçlar

* İyi: `infra/k8s/up.sh` tek komutla cluster'ı, girişi, altyapıyı ve servisleri kurar; aynı komut CI'da çalışır.
* İyi: ortam değiştirmek values dosyası değiştirmek; farkı `helm template` çıktısında görülür.
* İyi: güvenlik ayarları library chart'ta; Trivy'nin kapısı chart'ı her push'ta tarar.
* Kötü: yerel makinede bellek: beş servis, ikişer kopya, altyapı ve Envoy birlikte birkaç GB ister.
* Kötü: chart sayısı yedi (library, beş servis, umbrella) artı altyapı; umbrella'yı kurmadan önce
  `helm dependency build` gerekir.
* Kötü: eski bir WSL çekirdeğiyle Docker Desktop cgroup v1'de kalır ve cluster açılmaz; WSL güncellenip
  `~/.wslconfig`'e `kernelCommandLine = cgroup_no_v1=all` yazılmalı (ilk kurulumda bu makinede yaşandı).
* Kötü: altyapı chart'ı üretim için değil; prod'da harici servisler gerekir (step-05.13'te Terraform).

### Doğrulama

Yerelde (Docker Desktop, WSL 2, cgroup v2), test ortamı: beş servis ikişer kopya. Ayrıntı ve kır ve gör:
[step-05.10](../steps/step-05.10.md).

| Denetim | Sonuç |
|---|---|
| `infra/k8s/up.sh` (ilk kurulum) | 670 s; 14 pod hazır, yeniden başlama yok, her servisin kopyaları iki ayrı işçi düğümünde |
| `infra/smoke/smoke.sh` cluster'a karşı | geçti, 15 s (compose'la aynı adresler) |
| `infra/k8s/disruption.sh` | 127 s, 338 istek, 0 hata (iki pod silme, iki rollout) |
| Probe'lar olmadan aynı test | 136 isteğin 126'sı başarısız |
| `infra/k8s/check-charts.sh` | lint temiz; 74 kaynak Kubernetes 1.36.4 ve CRD şemalarına göre geçerli |
| Trivy, render edilmiş manifestler | 19 dosya, HIGH/CRITICAL yok; istisnasız çalıştırınca tam istisnadaki üç bulgu |
| Flyway, iki kopya aynı anda | göçü biri yaptı, diğeri şemayı güncel buldu |
| Quartz, iki kopya | JDBC deposu clustered, iki kopya `qrtz_scheduler_state`'te |
| Her proje tek başına `./gradlew build` | hepsi geçti: platform 206 + 85; inventory 245 + 12 + 216; booking 85 + 11 + 114; payment 69 + 6 + 106; notification 29 + 86; gateway 29 + 49 (unit + sözleşme + entegrasyon); yeni `probesNeedNoToken`, `probesStayUpWithoutRedis` beş serviste |
| `./gradlew buildAll` (paralel) | bu makinede düştü: beş servisin Testcontainers Keycloak'u aynı anda açılırken `/health/ready` zaman aşımı; tek tek hepsi geçiyor |

Uygulamada bulunanlar: Envoy Gateway'in `externalTrafficPolicy: Local` varsayılanı kind'da dış trafiği düşürüyordu
(karar 4); Envoy'un imajı düğümün içinden 5 dakikada inmedi (karar 1, dış imajlar); Trivy render edilemeyen chart'ı
ve `dev` adlı klasörü sessizce atlıyordu (karar 9); token ve anahtar adresi Keycloak'un iç adresinden
(`reservation.keycloak.internal-uri`) türetildi, ConfigMap'te `…_TOKEN_URI` anahtarı kalmadı (KSV-0109); realm
ConfigMap yerine Secret'ta. Açık kalan: rollout'tan hemen sonra ısınmamış kopyaya giden servisler arası çağrı
2 saniyeyi aşabiliyor (step-06.4, #40).

## Seçeneklerin Artıları ve Eksileri

### Docker Desktop'ın Kubernetes'i

* İyi: kurulum yok; kind sağlayıcısıyla çok düğümlü cluster ve sürüm seçimi.
* Kötü: ayarı arayüzden yapılıyor, depoda yok; CI'da yok, orada yine kind gerekir.

### k3d

* İyi: hızlı açılır, yerel registry ve Traefik dahil.
* Kötü: k3s standart Kubernetes'ten ayrılır (gömülü veritabanı, kendi bileşenleri); üretimdeki cluster'a daha uzak.

### Tek chart, servis haritası

* İyi: en az dosya; tek chart, tek values.
* Kötü: servislerin dağıtım tanımı tek yerde, servisle birlikte durmaz; servisler ayrı sürülemez.

### Kustomize

* İyi: kubectl'de yerleşik, şablon dili yok.
* Kötü: beş servisin ortak kalıbı her overlay'de yamalarla tekrarlanır; sürümlenmiş paket ve bağımlılık kavramı yok.

### Operatörler

* İyi: üretime en yakın yol (yedekleme, failover, yükseltme).
* Kötü: CRD'ler, operatörün kendisi ve onun sürüm uyumu; Redis için yine kendi manifestimiz gerekir.

### Bitnami chart'ları

* Kötü: Ağustos 2025'ten beri ücretsiz katalog güncellenmiyor; eski imajlar bakımsız `bitnamilegacy`'de.

### Cluster dışında, compose ile

* İyi: en az iş.
* Kötü: Kubernetes'in ağı ve sırları yarım kalır; CI'da iki ortamın birlikte kurulması gerekir.

### Traefik

* İyi: hafif, Gateway API destekli.
* Kötü: Envoy Gateway kadar Gateway API odaklı değil; kendi CRD'leri ön planda.

### ingress-nginx

* Kötü: Mart 2026'da emekliye ayrıldı.

## Daha Fazla Bilgi

* kind sürümleri ve node imajları: <https://github.com/kubernetes-sigs/kind/releases>
* Docker Desktop, Kubernetes: <https://docs.docker.com/desktop/features/kubernetes/>
* k3d: <https://github.com/k3d-io/k3d/releases>
* Helm, library chart'lar: <https://helm.sh/docs/topics/library_charts/>
* Kustomize: <https://kubectl.docs.kubernetes.io/references/kustomize/>
* Ingress NGINX'in emekliliği: <https://kubernetes.io/blog/2025/11/11/ingress-nginx-retirement/>
* Envoy Gateway uyum tablosu: <https://gateway.envoyproxy.io/news/releases/matrix/>
* Envoy Gateway, Helm ile kurulum: <https://gateway.envoyproxy.io/docs/install/install-helm/>
* Bitnami'deki değişiklik: <https://community.broadcom.com/blogs/beltran-rueda-borrego/2025/08/18/how-to-prepare-for-the-bitnami-changes-coming-soon>
* CloudNativePG: <https://github.com/cloudnative-pg/cloudnative-pg/releases>
* Spring Boot, Kubernetes probe'ları:
  <https://docs.spring.io/spring-boot/reference/actuator/endpoints.html#actuator.endpoints.kubernetes-probes>
* Kubernetes, konteyner yaşam döngüsü kancaları (`sleep`):
  <https://kubernetes.io/docs/concepts/containers/container-lifecycle-hooks/>
* kubeconform: <https://github.com/yannh/kubeconform>
* **Güncelleme (2026-12-20, [ADR-0064](0064-kubernetes-kaynaklari-jvm-bellek-dagilimi.md)):** kaynaklar ve açılış eşiği
  ortamın values dosyasından (`global.resources`, `global.startupFailureThreshold`; varsayılan eşik 36 → 60: on JVM birlikte
  açılırken 170 s ölçüldü), JVM'in çalışma zamanı değişkenleri `global.env` ile bütün servislere. CPU sınırı konmaz (500m'de açılış
  1,5 kat, yük altında liveness probe'u zaman aşımına düşüp kopya yeniden başladı). Rolling update'te (maxSurge 1) geçici üçüncü
  kopyalar PostgreSQL'in 100 bağlantısını doldurdu; `max_connections=200` ve bağlantı bütçesi formülü ADR-0064'te.
* **Güncelleme (2026-12-21, [ADR-0068](0068-kesintisiz-dagitim-graceful-shutdown-canary.md)):** madde 7'nin kapanış zinciri
  yük altında ölçüldü ve formüle bağlandı (grace 45 = preStop 5 + Boot fazı 30 + pay 10; graceful ve faz süresi platformdan
  açıkça). Chart'a canary izi geldi: `reservation.io/track` etiketi Deployment seçicisinde (var olan Deployment'lar bir kez
  yeniden yaratılır), `canary.*` değerleriyle ikinci Deployment ve Service, HTTPRoute `backendRefs` ağırlıkları, üç Service.
  Madde 8 (göç servis açılırken) canary'de de geçerli: ilk yeni pod göçü koşar, ADR-0057 genişlet-daralt.
* **Güncelleme (2026-12-21, [ADR-0072](0072-kafka-avro-olaylar-bildirim.md)):** `reservation-infra` chart'ına Kafka (tek düğüm KRaft, Deployment `Recreate`,
  emptyDir), Apicurio Registry ve Mailpit geldi; servislerin chart'ı `kafka: true` ve `mail: true` ile
  `SPRING_KAFKA_BOOTSTRAP_SERVERS`, `SPRING_KAFKA_PROPERTIES_APICURIO_REGISTRY_URL`, `SPRING_MAIL_HOST/PORT`'u
  `global.kafka.*` ve `global.mail.*`'dan yazar. Terraform'da `registry-secrets` (dokuz Secret) ve imaj listesinde üç imaj.
* **Güncelleme (2026-12-23, [ADR-0086](0086-clickhouse-ve-raporlama-kubernetes.md)):** umbrella'da yedinci servis
  (reporting-service, test'te tek kopya); library chart'a `clickhouse: true` (`RESERVATION_CLICKHOUSE_URL`,
  `global.clickhouse.url`). `reservation-infra`'ya ClickHouseInstallation (Altinity operatörü, ayrı release).
