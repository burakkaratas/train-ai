---
status: "accepted"
date: 2026-12-19
decision-makers: [proje ekibi]
---

# Konteyner imajı: bootBuildImage ve Paketo (sürümü sabit, kabuksuz); Trivy commit SHA'sıyla, kurallar depoda; smoke betiği gateway üzerinden

## Bağlam ve Problem

Servisler bugüne kadar yalnızca `bootRun` ile ve testlerde çalıştı. step-05.10 Kubernetes'e, step-05.11 Terraform'a
geçecek; ikisi de bir konteyner imajı ister. Üç soru var (issue #6):

* **İmaj nasıl üretilir?** Beş servis aynı yoldan; root olmayan kullanıcı, katmanlı, belleği konteynerin sınırından.
* **İmaj ve altyapı kodu nasıl taranır?** İşletim sistemi paketlerindeki açıklar, imaja sızmış sırlar ve ileride
  gelecek Kubernetes manifestleri, Helm chart'ı, Terraform dosyalarındaki yanlış yapılandırma. Mart 2026'da tarama
  aracının kendisi bir tedarik zinciri saldırısına uğradı: aracın nasıl çağrılacağı da bir karar.
* **İmaj gerçekten çalışıyor mu?** Testler jar'ı sınar; imajın ortam değişkenleriyle açılıp beş servisin birlikte bir
  rezervasyonu ödemeye kadar götürdüğünü bir smoke testi göstermeli.

## Karar Etkenleri

* Dockerfile bakımı olmadan beş servis aynı imajı alsın; özellik build-logic'ten gelsin (ADR-0007).
* Tekrarlanabilirlik: aynı kaynak aynı imajı üretsin (sürümler sabit).
* Saldırı yüzeyi küçük: kabuk, paket yöneticisi yok; root değil.
* Tarama yerelde ve CI'da aynı kurallarla; kurallar depoda, istisnalar gerekçeli ve süreli.
* Aracın kendisine güven: etiket değil commit SHA'sı, imzası doğrulanabilir sürüm.
* Var olan bağımlılık taramasıyla (ADR-0021, OWASP dependency-check) çakışma bilinçli olsun.
* Smoke testi kısa, okunur ve kurulum istemesin (CI runner'ında bash, curl, jq var).

## Değerlendirilen Seçenekler

İmaj:

* **bootBuildImage** (Spring Boot Gradle eklentisi, Cloud Native Buildpacks, Paketo)
* **Jib** (Gradle eklentisi, Docker'sız)
* **Dockerfile** (Spring Boot'un katmanlı jar'ı `jarmode=tools extract --layers`, isteğe bağlı AOT önbelleği)

Tarama:

* **Trivy**, trivy-action commit SHA'sıyla
* **Trivy**, ikili dosya elle kurulur (`curl | sh` ya da paket)
* **Grype** (Anchore)
* **Docker Scout**

Smoke:

* **Bash ve curl betiği**
* **Java tek dosya betiği** (`java SmokeTest.java`, ilk planda buydu)
* **Gatling senaryosu** (ADR-0033'teki yük testinin tek kullanıcılı hali)

## Karar

**bootBuildImage + Paketo; Trivy 0.77.0, trivy-action v0.36.0'ın commit SHA'sıyla; smoke bash ve curl betiği.**

### İmaj

1. **Build-logic'te `reservation.container-image`**, `reservation.spring-boot-service` uygular. `./gradlew
   bootBuildImage` → `reservation/<servis>:<sürüm>` ve `:latest`, yerel Docker'a.
2. **Builder ve run image sabit** (katalogda): `paketobuildpacks/ubuntu-resolute-builder:0.1.89` (Ubuntu 26.04,
   Spring Boot 4.2'nin varsayılanı) ve `paketobuildpacks/ubuntu-resolute-run-tiny:0.0.66`. Paketo bunları her hafta
   yeniden yayımlar; `latest` aynı kaynaktan başka imaj üretirdi. Dependabot bu sürümleri görmez: Trivy düzeltmesi
   olan bir açık bulunca elle yükseltilir.
3. **Run image "tiny":** kabuk ve paket yöneticisi yok, 11 işletim sistemi paketi. Kullanıcı `cnb` (1002:1001).
4. **Buildpack listesi açık:** önce builder'daki Java grubu (`urn:cnb:builder:paketo-buildpacks/java`), sonra
   `paketobuildpacks/health-checker:2.14.6`. Kabuksuz imajda `curl` olmadığı için sağlık denetimini bu buildpack'in
   küçük HTTP istemcisi (Tiny Health Checker) yapar: `THC_PORT`, `THC_PATH`.
5. **Ayarlar:** `BP_SPRING_CLOUD_BINDINGS_DISABLED=true` (Spring Boot 4.2 ile Spring Cloud Bindings açılışı düşürür;
   ayarlar ortamdan ve `/run/secrets`'tan gelir, ADR-0045). `-XX:+UseCompactObjectHeaders` `bootRun`'daki gibi.
6. **İmajda sır yok.** Profil `test` (ADR-0045): parolalar ve servis istemcisinin gizli anahtarı ortamdan, zorunlu.

### Tarama

7. **İki iş, kurallar depoda** (`infra/trivy/`):
   * `image.yaml`: imaj, `vuln` + `secret`; **düzeltmesi yayımlanmış CRITICAL açık** işi düşürür
     (`ignore-unfixed`). HIGH ve altı düşürmeden iş özetinde listelenir.
   * `config.yaml`: depo, `misconfig` + `secret`; HIGH ve CRITICAL düşürür. Kubernetes manifesti, Helm chart'ı
     (Trivy render eder), Terraform ve Dockerfile'ı kapsar; bugün depoda bunların hiçbiri yok, step-05.10 ve
     step-05.11'le gelir. Sır taraması her dosyada çalışır.
   * `trivyignore.yaml`: istisna yalnızca kimlik, yol, gerekçe (`statement`) ve bitiş tarihi (`expired_at`) ile.
8. **trivy-action commit SHA'sıyla** (`ed142fd…`, v0.36.0; commit imzalı, sürüm değiştirilemez). Mart 2026'da
   (GHSA-69fq-xp46-6x23, CVE-2026-33634) trivy-action'ın 77 etiketinden 76'sı zararlı commit'lere taşındı; Trivy
   v0.69.4 ikili dosyası ve Docker Hub'daki 0.69.5, 0.69.6 imajları zararlıydı. Etiket bir işaretçi, SHA değil.
   Action'ın içindeki `setup-trivy` ve `actions/cache` da SHA'yla. Trivy'nin sürümü (0.77.0) action'ın varsayılanına
   (0.70.0) bırakılmaz.
9. **Yerelde aynı kurallar:** `trivy image --config infra/trivy/image.yaml reservation/<servis>:latest`, `trivy fs
   --config infra/trivy/config.yaml .`. İmajı kullanmadan önce digest'i ve cosign imzası doğrulanır (step belgesi).

### Smoke

10. **`infra/compose.apps.yaml`** altyapının (`compose.yaml`) üstüne beş servisi ekler: `test` profili, iç ağdan
    Keycloak (`jwk-set-uri`, `token-uri`; `iss` yine `localhost:8180`), sınır `mem_limit: 768m`, sağlık denetimi
    `/actuator/health`, `--wait` ile hazır olana kadar beklenir. Dışarıya yalnızca gateway (8080) açılır.
11. **`infra/smoke/smoke.sh`**: Keycloak'tan iki kullanıcı token'ı → gateway üzerinden kaynak ve etkinlik → yayınla →
    adet tutması → rezervasyon (`PENDING_PAYMENT`, 600 TRY) → reddedilen kart (422 `BKG-BUS-0005`) → ödeme
    (`CONFIRMED`) → aynı `Idempotency-Key` ile tekrar (`Idempotent-Replayed: true`, aynı ödeme) → müsaitlik 8.
    Beş servis, Redis, PostgreSQL ve Keycloak aynı akışta.
12. **Gateway'in proxy'si 10 saniye bekler** (`reservation.gateway.proxy.read-timeout`, `ProxyTimeoutConfiguration`).
    Platformun 2 saniyesi (ADR-0041) servisten servise tek çağrı içindi ve `spring.http.clients.*` ile bütün
    istemcilere, gateway'in proxy'sine de uygulanıyordu. Gateway'in arkasında bir zincir var (ödeme: booking → payment →
    inventory, her biri 2 saniyeye kadar); gateway zincirden önce keserse istemci 502 alır, işlem arkada tamamlanır.
    Smoke bunu ilk açılışta gösterdi. Süre yalnızca proxy'de değişir: gateway kendi `ProxyExchange`'ini tanımlar (Spring
    Cloud Gateway'inki `@ConditionalOnMissingBean`); servis istemcileri 2 saniyede kalır.
13. **CI'da `image` iş akışı:** beş imaj paralel (tarama dahil), imajlar artifact olarak `smoke` işine; `config`
    işi depoyu tarar.

### Neden

* *Jib* Docker'sız ve hızlı; ama run image'ı ve JVM ayarlarını kendimiz seçeriz: bellek hesabı, root olmayan
  kullanıcı, CA sertifikaları, SBOM elle. Buildpacks bunları hazır verir, Spring Boot eklentisinin parçası.
* *Dockerfile* en esnek yol ve AOT önbelleğiyle (JEP 483/514) açılış hızlanır; ama beş Dockerfile'ın bakımı, temel
  imajın güncellenmesi ve root olmayan kullanıcı elle. AOT eğitim koşusu da veritabanı ister. İleride gerekirse
  aynı katmanlı jar'dan geçilir.
* *Trivy'yi elle kurmak* action'dan kaçmak gibi görünür ama `curl | sh` aynı tedarik zincirini daha az doğrulamayla
  çağırır. SHA'lı action, içindeki adımları da sabitler.
* *Grype* iyi bir tarayıcı; ama yalnızca açık arar. Kubernetes, Helm, Terraform ve sırlar için ikinci bir araç
  gerekirdi. Trivy hepsini tek kural dosyası biçimiyle yapar.
* *Docker Scout* Docker hesabı ister ve kuralları depoda değil hizmette tutar.
* *Java betiği* derleyici ve JDK ister; HTTP gövdeleri ve JSON okuma uzar. Bash, curl ve jq runner'da hazır ve akış
  okunur. *Gatling* yük içindir; smoke'un sorusu "ayakta mı?".

## Sonuçlar

* İyi: beş servis Dockerfile'sız aynı imajı alır; build-logic'teki bir satır hepsini değiştirir.
* İyi: imajlar küçük yüzeyli (11 OS paketi, kabuksuz, root değil); düzeltmesi yayımlanmış açık yok.
* İyi: K8s, Helm ve Terraform adımları geldiğinde tarama zaten hazır; ilk manifest CI'da denetlenir.
* İyi: smoke testi imajı, ortam değişkenlerini, Keycloak'un iç ağ adresini ve beş servisin birlikte çalışmasını
  gerçek HTTP ile sınar.
* Kötü: imaj üretimi Docker ister ve ilk seferde yavaştır: builder (3,2 GB) ve JRE indirilir.
* Kötü: Trivy'nin Java taraması jar'lardaki açıkları dependency-check (ADR-0021) ile ikinci kez bulur. Kapı yalnızca
  CRITICAL'da kırdığı için iki araç aynı açık için iki kez kırmaz; HIGH bulgular Trivy'nin raporunda görünür, kırma
  kararı dependency-check'te (CVSS 7+) kalır.
* Kötü: memory calculator 768 MB'lık sınırda yığına yalnızca ~124 MB bırakır: 250 iş parçacığının yığını, 240 MB kod
  önbelleği, ~147 MB metaspace ayrılır. Servisler sanal iş parçacığı kullandığı için `BPL_JVM_THREAD_COUNT=50` yığını
  ~324 MB'a çıkarır; ölçümde açılışı ve smoke'u değiştirmedi, bu yüzden eklenmedi. Sınır step-05.10'da yük altında
  ölçülerek belirlenir.
* Kötü: ısınmamış servisin ilk isteği, makine yüklüyken servisten servise çağrının 2 saniyelik süresini (ADR-0041)
  aşabiliyor: payment ödemeyi tamamladı, booking 502 döndü. Tekrar `Idempotency-Key` ile güvenli; yeniden deneme
  step-07'de, ısınma (readiness) step-05.10'da.
* Kötü: gateway üzerinden dönen `Location` servisin iç adresini taşıyor (`http://booking-service:8082/...`); bilinen
  sorun (step-01.14), `X-Forwarded-*` ile step-12'de.
* Kötü: builder'ın sürümünü Dependabot yükseltmez; Trivy raporu tetikleyicidir.
* Kötü: health-checker 2.x süreç tipi eklemez; denetim komutu katman yolunu bilir
  (`/layers/paketo-buildpacks_health-checker/thc/bin/thc`). Yol değişirse compose'daki denetim düşer, smoke yakalar.

## Doğrulama

Ölçüldü (2026-12-19, Spring Boot 4.2.0, builder 0.1.89, run-tiny 0.0.66, Trivy 0.77.0, Docker 29.9.3, Windows 11):

| Ne | Sonuç |
|---|---|
| İmaj boyutu | inventory, booking, payment, notification 393–394 MB; api-gateway 356 MB; 19 katman |
| İmajın kullanıcısı | `1002:1001` (cnb), kabuk yok |
| İlk imaj üretimi (inventory) | 42 dk 38 s: builder (3,2 GB), run image, JRE ve syft indirildi (yerel ağ ~200 KB/s) |
| Sonraki imajlar | 160–582 s (derleme dahil; önbellek doluyken kısalır) |
| Açılış (`test` profili, 768 MB, makine boşken) | inventory 23,4–27,4 s, payment 15,8–16,8 s, notification 15,2–16,6 s, booking 9,8–10,6 s, gateway 4,9–5,2 s; beş servis altyapı açıkken 56–57 s'de sağlıklı |
| Açılış (makine yüklüyken: imaj build'i, Trivy) | inventory 80,4–87,8 s, payment 57,3 s, booking 36,8 s; sistem 268 s'de sağlıklı |
| JVM bellek hesabı | `-Xmx126765K`, metaspace 147666K, kod önbelleği 240M, 250 iş parçacığı; gateway `-Xmx166600K`. `BPL_JVM_THREAD_COUNT=50` ile `-Xmx331565K`; açılış ve smoke değişmedi (A/B) |
| Trivy imaj (OS) | Ubuntu 26.04, 11 paket; düzeltmesi yayımlanmış açık 0; düzeltmesi olmayan 31 MEDIUM (gcc kütüphaneleri, glibc) |
| Trivy imaj (Java ve ikili dosyalar) | uygulamanın jar'larında açık 0 (ör. `jackson-databind-3.2.3`); HIGH yalnızca Paketo'nun Go yardımcılarında: `ca-certificates/helper` 6, `jvm-vendors/helper` 2 (Go stdlib, `golang.org/x/net`, CVE-2026-97044; builder yükseltilince). Kapı inventory, booking ve gateway'de geçti |
| Trivy'nin DB'leri (yerel ağ) | zafiyet DB'si 149 MB, 614 s (ikinci denemede); Java DB'si 3825 s (dördüncü denemede; ghcr'dan üçü HTTP/2 hatasıyla kesildi, mirror.gcr.io'dan indi) |
| Trivy depo taraması | yapılandırma dosyası yüklendi; misconfig: desteklenen dosya yok (beklenen), sır: 0 |
| Trivy imajı | `ghcr.io/aquasecurity/trivy:0.77.0` ve `docker.io/aquasec/trivy:0.77.0` aynı digest (`sha256:6c905f47…`); cosign imzası GitHub Actions OIDC kimliğiyle doğrulandı |
| trivy-action | v0.36.0 etiketi → `ed142fd…` (imzalı commit); varsayılan girdileri ortam değişkenine yazmaz, `trivy-config` dosyası geçerli kalır |
| Smoke | 10 adım, 10 s: iki token, kaynak, etkinlik ve yayın, 2 adet tutma, rezervasyon (600 TRY), reddedilen kart (422 `BKG-BUS-0005`), ödeme (`CONFIRMED`), aynı anahtarla tekrar (`Idempotent-Replayed: true`, aynı `paymentId`), müsaitlik 8; shellcheck temiz |

Geliştirme sırasında bulunanlar:

| Sorun | Düzeltme |
|---|---|
| Builder'ın Java grubunda health-checker yok: `BP_HEALTH_CHECKER_ENABLED` sessizce hiçbir şey yapmadı, servisler `unhealthy` | buildpack listesi açık; `paketobuildpacks/health-checker:2.14.6` eklendi |
| `/cnb/process/health-check` yok (health-checker 2.x süreç tipi eklemiyor) | denetim `/layers/paketo-buildpacks_health-checker/thc/bin/thc` |
| Trivy DB'si yerel ağda yarıda kesildi (`unexpected EOF`, HTTP/2 `PROTOCOL_ERROR`) | `--db-repository ghcr.io/…,mirror.gcr.io/…` (sırayla dener), uzun `--timeout`, yeniden deneme |
| Gateway platformun okuma süresini (2 s, ADR-0041) aldı; ilk yayınlama isteği 2 saniyeyi geçti, istemci 502 aldı, etkinlik ise yayınlanmıştı | gateway'in proxy'si 10 saniye bekler: arkasındaki zincirden (booking → payment → inventory) uzun; rota başına süre step-12'de |
| İlk düzeltme gateway'de `spring.http.clients.read-timeout: 10s` idi: `ServiceCallIT.aSlowServiceIsNotWaitedFor` düştü, gateway'in servis istemcileri de 10 saniye bekledi | süre yalnızca proxy'nin istemcisinde: `ProxyTimeoutConfiguration` kendi `RestClientProxyExchange`'ini Boot'un `HttpClientSettings`'inden kurar, okuma süresini değiştirir |
| Betik tutarı metin olarak karşılaştırdı: jq 1.7 sayının yazımını korur (`600.00` ≠ `600`) | `expect ".price.amount == 600" true` |
| `uuidgen` ve `/proc/sys/kernel/random/uuid` Windows'taki Git Bash'te yok; anahtar boş gitti (400 `PLT-VAL-0011`) | `new_key`: `/dev/urandom` ve `od` ile UUID v4 |

Kır ve gör:

| Bozma | Sonuç |
|---|---|
| `privileged: true` olan Deployment, `hostNetwork: true` olan Helm chart'ı, 22. portu dünyaya açan Terraform güvenlik grubu | depo taraması rc=1: K8s 3 (KSV-0017 privileged, KSV-0014, KSV-0118), Helm 4 (render edilip KSV-0009 hostNetwork), Terraform 1 (AWS-0107) bulgu |
| Bir YAML dosyasına sahte GitHub token'ı (`ghp_…`) | depo taraması rc=1: CRITICAL `github-pat` |
| inventory'ye `log4j-core:2.14.1` (Log4Shell) | imaja 2.26.1 girdi: BOM `platform()` ile bir öneri, Gradle çakışmada en yüksek sürümü seçer (ADR-0004). Açıklı sürüm ancak `strictly` ile girer |
| Maven Central'dan sağlama toplamıyla doğrulanmış `log4j-core-2.14.1.jar` imaja bir katmanla eklendi | imaj kapısı rc=1: CVE-2021-44228 ve CVE-2021-45046, CRITICAL, düzeltmesi var |
| booking'e yanlış payment adresi (`SPRING_HTTP_SERVICECLIENT_PAYMENT_BASE_URL=http://payment-service:9999`) | smoke ödeme adımında düştü: 502 `PLT-API-0001`, beklenen 422; geri alınınca geçti |
| `ProxyTimeoutConfiguration` silindi | `TokenRelayIT.theGatewayWaitsLongerThanOneServiceCall` düştü: 3 saniyede yanıt veren servis için 502, beklenen 200 |
| health-checker buildpack'i olmadan imaj | beş servis `unhealthy` (`/cnb/process/health-check` yok), `compose up --wait` düştü |

## Seçeneklerin Artı ve Eksileri

### bootBuildImage (Paketo)

* İyi: Dockerfile yok; root olmayan kullanıcı, bellek hesabı, CA sertifikaları, SBOM hazır.
* İyi: Spring Boot eklentisinin parçası; ayarlar Gradle'da.
* Kötü: Docker ister; builder büyük; buildpack'lerin davranışı (ör. health-checker) sürümle değişebilir.

### Jib

* İyi: Docker'sız, hızlı, katmanlı; doğrudan kayda iter.
* Kötü: JVM ayarları, kullanıcı, temel imaj elle; bellek hesabı yok.

### Dockerfile

* İyi: tam denetim; AOT önbelleği ile hızlı açılış.
* Kötü: beş dosyanın ve temel imajın bakımı; tekrarlanabilirlik elle.

### Trivy (SHA'lı action)

* İyi: tek araç: açık, sır, yanlış yapılandırma (K8s, Helm, Terraform, Dockerfile); kurallar YAML.
* Kötü: aracın tedarik zinciri saldırıya uğradı; SHA ve sürüm sabitlemesi şart, güncelleme elle doğrulanır.

### Grype

* İyi: hızlı, SBOM'la çalışır.
* Kötü: yalnızca açık; altyapı kodu için ikinci araç.

### Docker Scout

* İyi: Docker Desktop'ta hazır.
* Kötü: hesap ve hizmet bağımlılığı; kurallar depoda değil.

### Bash ve curl betiği

* İyi: kurulum yok, okunur; shellcheck temiz.
* Kötü: karmaşık doğrulamalarda bash zorlaşır; o zaman step-13'ün E2E'si devralır.

## Daha Fazla Bilgi

* Spring Boot, OCI imajı: <https://docs.spring.io/spring-boot/gradle-plugin/packaging-oci-image.html>
* Spring Boot, konteyner imajları ve Dockerfile: <https://docs.spring.io/spring-boot/reference/packaging/container-images/index.html>
* Paketo, Java: <https://paketo.io/docs/howto/java/>; builder'lar: <https://paketo.io/docs/reference/builders-reference/>
* Paketo health-checker: <https://github.com/paketo-buildpacks/health-checker>; Tiny Health Checker:
  <https://github.com/dmikusa/tiny-health-checker>
* Jib: <https://github.com/GoogleContainerTools/jib>
* Trivy: <https://trivy.dev/docs/v0.77/>; yapılandırma dosyası:
  <https://trivy.dev/docs/v0.77/references/configuration/config-file/>
* trivy-action: <https://github.com/aquasecurity/trivy-action>
* Trivy tedarik zinciri olayı: <https://github.com/aquasecurity/trivy/security/advisories/GHSA-69fq-xp46-6x23>
* Sigstore cosign, imza doğrulama: <https://docs.sigstore.dev/cosign/verifying/verify/>
* Grype: <https://github.com/anchore/grype>; Docker Scout: <https://docs.docker.com/scout/>
* İlgili: ADR-0007 (build-logic), ADR-0021 (bağımlılık güvenliği), ADR-0033 (Gatling), ADR-0045 (ortam profilleri);
  issue #6.
* **Güncelleme (2026-12-20, [ADR-0064](0064-kubernetes-kaynaklari-jvm-bellek-dagilimi.md)):** memory calculator'ın girdileri
  Kubernetes'te yük altında ölçüldü: platform thread sayısı en çok 35 (sanal thread'ler), yüklenen sınıf hesaplayıcının
  saydığından yüzde 14 fazla (inventory 28 304 / 24 749; metaspace 143 MB'ta 150 MB sınırına dayandı), kod önbelleği 240 MB'tan
  en çok 29 MB kullanıldı. İmajın varsayılanları `BPE_DEFAULT_BPL_JVM_CLASS_ADJUSTMENT=120%` ve `-XX:ReservedCodeCacheSize=96M`;
  `BPL_JVM_THREAD_COUNT=50` chart ve compose'tan (Spring Boot buildpack'inin kendi `.default`'u imajdakini ezer); yığın 768 MB sınırda ~124 MB'tan ~400 MB'a çıktı. "Sınır step-05.10'da ölçülür" sözü
  step-06.7'de yerine geldi.
* **Güncelleme (2026-12-21, [ADR-0067](0067-leyden-aot-cache-imajda-egitim.md)):** imaj alınırken Project Leyden AOT cache
  eğitim koşusu (`BP_JVM_AOTCACHE_ENABLED=true`): Spring Boot buildpack'i jar'ı açar, uygulamayı `training` profiliyle bir
  kez açar ve cache'i launch katmanına koyar; `TRAINING_RUN_JAVA_TOOL_OPTIONS` çalışma zamanının bayraklarıyla aynı
  (ortak `runtimeJvmFlags`) ve `-XX:+UseZGC`. İmaj alma süresi servis başına 2–4 dakika uzar, imaj 70–90 MB büyür.
* **Güncelleme (2026-12-21, [ADR-0069](0069-dayaniklilik-yeniden-deneme-devre-kesici.md)):** smoke bulgusundaki "yeniden
  deneme step-07'de" geldi: 2 saniyelik süreyi aşan çağrı iki kez daha denenir (bütçe ≈ 9,3 s); gateway'in 10 saniyelik
  proxy süresi bu bütçeyi kapsar.
* **Güncelleme (2026-12-23, [ADR-0077](0077-gateway-hiz-siniri-devre-kesici-sureler.md)):** `Location`'ın iç adres sorunu `X-Forwarded-*` ile çözüldü. Zincir step-09'dan
  beri saga'da; proxy'nin 10 saniyesi kaldı, önündeki Envoy'un rota süresi 12 s (belge rotası 5 s) ve
  `check-charts.sh` Envoy'un süresinin uzun olduğunu denetler.
