---
status: "accepted"
date: 2026-12-19
decision-makers: [proje ekibi]
---

# Yerel ve CI cluster'ı Terraform 1.17.3 ile kurulur: kind sağlayıcısı cluster'ı ve imajları, Helm sağlayıcısı release'leri, sırlar write-only; state yerelde ve geçici; GitHub'ın kendi ayarları Terraform'a alınmaz

## Bağlam ve Problem

step-05.10'dan beri yerel ve CI cluster'ı bir kabuk betiğiyle kuruluyor (`infra/k8s/up.sh`, ADR-0050). Betik şu
adımları sırayla yapıyor:

1. kind cluster'ını açar (`kind-cluster.yaml`).
2. Dış imajları ve servis imajlarını düğümlere yükler.
3. Envoy Gateway'i ve kind'ın Gateway'ini kurar.
4. Sırları yaratır (`secrets.sh`).
5. Altyapı ve servis release'lerini kurar.

Betik çalışıyor. Ama kurulumun ne olduğu ancak betik okunarak anlaşılıyor. Değişiklik önceden görülemiyor; tekrar
çalıştırınca neyin değişeceği tahmin ediliyor.

Soru: bu kurulum kod olarak (infrastructure as code) nasıl yazılır? Şu alt sorular da cevaplanmalı:

* Hangi araç?
* Cluster'ı kim kurar?
* Sırlar nasıl yazılır?
* State nerede durur?
* CI'da ne çalışır?
* GitHub deposunun kendi ayarları da kod olur mu?

## Karar Etkenleri

* Tek komut: kur, güncelle, sil. Yerelde (Windows, Git Bash) ve CI'da (Linux) aynı kod.
* Değişiklik uygulanmadan görülür (plan); PR'da da.
* Sır değeri depoya, state'e ve plana girmez.
* Tedarik zinciri: sürümler tam sabit, paketler hash'le doğrulanır. Aralık 2026'da HashiCorp'un CI sistemleri ele
  geçirildi (HCSEC-2026-64). Mart 2026'da trivy-action'ın etiketleri zararlı commit'lere taşındı (CVE-2026-33634).
* Kuralı build'de tutan denetimler: biçim, doğrulama, lint, yanlış yapılandırma taraması, test.
* Var olan chart'lar, smoke testi ve kesinti testi (ADR-0049, ADR-0050) olduğu gibi kalır.

## Değerlendirilen Seçenekler

Araç:

* Terraform 1.17.3 (BUSL 1.1)
* OpenTofu 1.13.12 (MPL-2.0)
* Kabuk betiği (bugünkü `up.sh`)
* Helmfile

Cluster'ı kuran:

* Terraform, `tehcyx/kind` sağlayıcısıyla (cluster ve imaj yükleme)
* Cluster dışarıda (kind CLI ya da CI'da `helm/kind-action`), Terraform yalnızca Helm ve sırlar

Sırlar:

* `kubernetes_secret_v1`, write-only `data_wo`
* `kubernetes_secret_v1`, `data` (`sensitive` ile)
* Kubernetes dışında (`kubectl create secret`, bugünkü `secrets.sh`)

State:

* Yerel ve geçici: cluster'la birlikte silinir
* CI artifact'i ya da git
* Uzak backend: HCP Terraform Free, S3 (`use_lockfile`), `http` (GitLab)

Terraform'un CI'da kurulumu:

* `install-tools.sh`, HashiCorp'un `SHA256SUMS` dosyasıyla
* `hashicorp/setup-terraform` v4.0.1 (commit SHA'sıyla)

GitHub'ın kendi ayarları (`integrations/github` 6.13.0):

* Yalnızca bu ADR'de değerlendirilir
* Ayrı bir kök modülle uygulanır

## Karar

Seçilenler:

* araç **Terraform 1.17.3**;
* cluster'ı **Terraform kurar** (`tehcyx/kind` 0.13.0);
* sırlar **write-only** (`data_wo`);
* state **yerelde ve geçici**;
* CI'da Terraform **`install-tools.sh` ile** kurulur;
* GitHub'ın ayarları **yalnızca değerlendirilir**.

`infra/k8s/up.sh`, `down.sh`, `secrets.sh` ve `kind-cluster.yaml` silindi. Tek yol `infra/terraform/kind`:

```bash
infra/helm/build-dependencies.sh                                   # chart bağımlılıkları, imajlar gibi önce
(cd infra/terraform/kind && terraform init && terraform apply)     # kur ya da güncelle
(cd infra/terraform/kind && terraform destroy)                     # sil
```

### 1. Kök modül (`infra/terraform/kind`)

| Dosya | Ne |
|---|---|
| `versions.tf` | Terraform `= 1.17.3`; sağlayıcılar tek sürümle: `tehcyx/kind` 0.13.0, `hashicorp/helm` 3.3.0, `hashicorp/kubernetes` 3.6.0, `hashicorp/external` 2.4.2 |
| `main.tf` | `kind_cluster`: bir kontrol, iki işçi düğümü, node imajı digest'iyle, portlar yalnızca `127.0.0.1`; sağlayıcılar cluster'ın çıktısıyla bağlanır |
| `images.tf` | Dış imajlar (Envoy, PostgreSQL, Redis, Keycloak; altyapınınkiler chart'ın `values.yaml`'ından) ve servis imajları `kind_load` ile. Servis imajının etiketi kimliğinden (`docker image inspect`, `external` veri kaynağı) |
| `secrets.tf` | `reservation` namespace'i ve sekiz Secret, `data_wo` ile; değerler compose'un yerel varsayılanları, `infra/.env` varsa ondan |
| `releases.tf` | Envoy Gateway (OCI chart), kind'ın Gateway'i (yeni chart `infra/helm/reservation-kind-gateway`), altyapı ve umbrella release'leri |
| `tests/plan.tftest.hcl` | `terraform test`: sahte sağlayıcılarla yalnızca plan |

Üç ayrıntı:

* **Gateway manifesti chart oldu.** Envoy'un CRD'leri (EnvoyProxy, GatewayClass, Gateway) boş cluster'da plan
  anında yok. `kubernetes_manifest` şemayı plan anında ister. Bir chart'ı Helm uygulama anında kurar.
* **Kabuksuz yerel komutlar.** `docker tag`, `docker pull` ve `kubectl wait` `local-exec` ile çalışır. Komutlar yönlendirme kullanmaz, Windows'un cmd'sinde de sh'de de aynı çalışır.
* **Chart bağımlılıkları Terraform'dan önce.** Servis chart'ı library chart'a, umbrella servis chart'larına bağlı.
  Helm sağlayıcısının `dependency_update`'i bağımlılıkları plan anında paketler: Terraform'un apply'da çalıştırdığı
  bir `local-exec` ona yetişmez, umbrella library chart'sız paketlenir. İki düzeyi imajlar gibi Terraform'dan önce
  `infra/helm/build-dependencies.sh` paketler; CI'da da aynı betik.
* **Yerel chart'ın değişikliği.** Helm sağlayıcısı yerel bir chart'ın değiştiğini sürümünden ve değerlerinden anlar.
  Chart kaynaklarının özeti (`chartDigest`) bir değer olarak gider: şablon değişince release yükseltilir.

### 2. Sırlar: write-only

`kubernetes_secret_v1.data_wo` (kubernetes sağlayıcısı 2.36.0+, Terraform 1.11+) değeri Kubernetes'e yazar, state'e
ve plana yazmaz. Bedeli: Terraform değişikliği göremez. Bir parola değişince `secrets_revision` artırılır. Kır ve gör:
kurulumdan sonra state'te hiçbir parola yok.

### 3. State: yerelde ve geçici

`kind_cluster` state'e kubeconfig'i, istemci sertifikasını ve anahtarını yazar. Sağlayıcı bunları hassas
işaretlemez. Bu yüzden:

* **Yerelde** state `infra/terraform/kind/terraform.tfstate`'te, git'e girmez (`.gitignore`). Cluster'la yaşar:
  `destroy` ikisini birlikte bitirir. Sağlayıcının yazdığı kubeconfig dosyası (`reservation-config`) da git'e girmez.
* **CI'da** state işin makinesinde doğar ve onunla ölür. Kur, sına, sil tek işte. Artifact'e konmaz: herkese açık
  bir depoda artifact'i okuma izni olan herkes indirir, 90 gün durur ve kilit yoktur.
* **Uzak backend** gerekmez: yönetilen kalıcı bir altyapı yok. Gerektiğinde seçenekler bölüm 6'da.

### 4. CI

`image` iş akışında iki iş:

* **`terraform`**: cluster gerekmez.
  1. `fmt -check -recursive`
  2. `init -lockfile=readonly`
  3. `validate`
  4. tflint (`tflint-ruleset-terraform` 0.17.0, `all` önayarı)
  5. `terraform test`
* **`kubernetes (kind)`**:
  1. `init -lockfile=readonly`
  2. plan (iş özetinde: PR'da neyin kurulacağı görünür)
  3. plan dosyasıyla apply
  4. smoke testi
  5. kesinti testi
  6. destroy (her durumda); destroy'dan sonra düğüm kalırsa iş düşer.

Diğer ayrıntılar:

* Trivy'nin depo taraması Terraform dosyalarını zaten tarıyor (ADR-0049). Yanlış yapılandırma kuralları AWS, Azure,
  Google gibi bulut sağlayıcıları için; kind, Helm ve Kubernetes sağlayıcılarında bulacağı bir şey yok. Bu dosyalarda
  işe yarayan, sır taraması (koda yazılmış token). Kurulumun kurallarını `terraform test` korur.
* Sağlayıcı önbelleği `TF_PLUGIN_CACHE_DIR` ve `actions/cache` ile. Anahtar, kilit dosyasının hash'i.
* PR'da iptal serbest. İptal edilen işin makinesi state'iyle birlikte gider; yarım bir state başka bir işi etkilemez.

### 5. Kilit dosyası

`.terraform.lock.hcl` depoda, Linux ve Windows hash'leriyle
(`terraform providers lock -platform=linux_amd64 -platform=windows_amd64`). `init -lockfile=readonly` kilit
dosyasında olmayan bir sürümü ya da tutmayan bir hash'i reddeder.

Dependabot `terraform` ekosistemiyle sağlayıcıları günceller ve kilit dosyasını yeniden üretir. HCSEC-2026-64'ten
sonra HashiCorp ve OpenTofu otomatik yükseltmeyi şimdilik durdurmayı öneriyor. Dependabot otomatik birleştirmez:
`cooldown` 7 gün, PR sürümün yayım tarihine bakılarak elle birleştirilir.

### 6. GitHub'ın kendi ayarları: değerlendirildi, uygulanmadı

`integrations/github` 6.13.0 şunların hepsini yönetebilir:

* depo ayarları;
* ruleset'ler (`github_repository_ruleset`);
* onaylı ortamlar (`github_repository_environment`, `reviewers`);
* Actions değişkenleri ve sırları;
* Dependabot güvenlik güncellemeleri.

Uygulanmadı, çünkü:

* **Kalıcı state ister.** Bu proje için ilk uzak backend olurdu. Seçenekler:
  * HCP Terraform'un yeni Free katmanı: 500 kaynağa kadar. Eski Free plan 31 Mart 2026'da bitti; servis 9–15 Aralık 2026'da askıya alındı.
  * S3 ve `use_lockfile` (Terraform 1.11+): DynamoDB gerekmez.
  * `http` backend (GitLab).
  * OpenTofu'nun istemci taraflı state şifrelemesi.
* **Sırların write-only sürümü yok.** `github_actions_secret` değeri state'e yazar; istek açık (#3202).
  `value_encrypted` yalnızca şifreli metni tutar, ama şifrelemeyi Terraform'un dışında yapmak gerekir.
* **Tavuk-yumurta.** Workflow'u çalıştıran depoyu aynı workflow yönetir. Yanlış bir ruleset, bypass aktörü olmayan
  botun kendi push'unu ve birleştirmesini kilitler. Yönetici yetkili kimlik aynı depoda bir sır olur.
* **PR'daki plan.** Plan, PR'ın HCL'ini kimlikle çalıştırır. Bu yüzden plan salt okunur bir kimlikle çalışmalı;
  `pull_request_target` ile PR kodu asla çalıştırılmaz.

Uygulanırsa şöyle olur:

* ayrı bir kök modül;
* GitHub App kimliği (`app_auth`), onaylı bir ortamda (`required reviewers`, `prevent_self_review`);
* apply yalnızca `main`'de;
* sağlayıcının imzası `gh attestation verify` ile doğrulanır (6.9.0'dan beri SLSA provenance; 6.13.0'da doğrulandı).

### Sonuçlar

* İyi, çünkü kurulum okunabilir bir kod. Değişiklik önce planda görünür; PR'da iş özetinde.
* İyi, çünkü yerelde ve CI'da aynı komut, aynı sürümler, aynı hash'ler.
* İyi, çünkü sırlar state'e ve plana yazılmaz.
* İyi, çünkü `terraform test`'in birim testleri cluster'sız saniyelerde çalışır ve kurulumun kurallarını korur:
  * portlar yalnızca `127.0.0.1`;
  * node imajı digest'le;
  * sırlar write-only;
  * prod kind'a kurulmaz.
* Kötü, çünkü yerelde bir araç daha var (Terraform). kind'ın kendi komutu ise artık gerekmiyor.
* Kötü, çünkü `kind_load` imajı kontrol düğümü dahil üç düğüme yükler. `up.sh` yalnızca iki işçiye yüklüyordu.
* Kötü, çünkü her `kind_load` host'ta geçici bir tar dosyası açar ve Terraform kaynakları paralel çalıştırır. Hepsi
  birden diski doldurabilir; dış imajlar servis imajlarından önce yüklenir (Doğrulama).
* Kötü, çünkü Docker, Helm ve kubectl yine gerekir. İmaj etiketi ve Gateway'in beklenmesi
  `local-exec` ile yapılır; Terraform bu adımların değişikliğini göremez, yalnızca tetiklerini görür.
* Kötü, çünkü tam tek komut değil: servis imajları ve chart bağımlılıkları Terraform'dan önce hazırlanır.
* Kötü, çünkü state'te cluster'ın istemci anahtarı var. Yerel ve geçici olduğu için kabul edildi.
* Nötr: Terraform BUSL 1.1 ile lisanslı. Bu proje Terraform'u kendi ürünü olarak sunmadığı için kısıt yok.

### Doğrulama

Ayrıntılar ve süreler step-05.13'ün belgesinde (`arch/steps/step-05.13.md`).

* Yerelde (Windows, Git Bash): `terraform apply` 40 kaynak; bütün pod'lar hazır, smoke testi geçti, kesinti testi
  376 istekte 0 hata. Hemen ardından `terraform plan -detailed-exitcode` 0: değişiklik yok. `terraform destroy` 1 dakika
  17 saniye; ardından kind etiketli konteyner yok, `kind-reservation` bağlamı kubeconfig'ten silindi.
* Sırlar: sekiz Secret'ın state'teki `data_wo` alanı boş. Bir parola işaret değeriyle değiştirilip
  `secrets_revision=2` ile uygulandı: değer cluster'da, state'te ve yedeğinde 0 kez geçiyor.
* `terraform test` 7 çalıştırma geçti. Kır ve gör: port `0.0.0.0`'a açılınca test düşer; kilit dosyasındaki
  hash'lerin hepsi bozulunca `init -lockfile=readonly` düşer.
* Kır ve gör: ilk kurulumda iki eksik bağımlılık çıktı ve düzeltildi. CI'daki ilk sıfırdan kurulumda üçüncüsü: umbrella
  library chart'sız paketlendi (sağlayıcı bağımlılıkları plan anında paketliyor); paketleme Terraform'dan önceye alındı.
* CI (`ce8aeb4`): `CI` ve `image` iş akışları yeşil. `terraform` işi (fmt, `init -lockfile=readonly`, validate,
  tflint, test) geçti. `kubernetes (kind)` işinde sıfırdan `apply` 5 dakika 42 saniye; smoke 10 saniye, kesinti testi
  1 dakika 54 saniye; `destroy` 1 dakika 18 saniye, ardından kind düğümü kalmadı. Disk dolunca dış imajların yüklemesi
  düştü; altyapı release'i Gateway API CRD'lerinden önce kurulmaya çalıştı.

## Seçeneklerin Artıları ve Eksileri

### Terraform 1.17.3

[Terraform 1.17.3](https://github.com/hashicorp/terraform/releases/tag/v1.17.3) (2 Aralık 2026),
[terraform test](https://developer.hashicorp.com/terraform/language/tests),
[Hassas veri](https://developer.hashicorp.com/terraform/language/manage-sensitive-data)

* İyi, çünkü tflint, Dependabot'un resmî `terraform` ekosistemi ve HashiCorp'un kendi sağlayıcı paketleri onu tam
  destekler.
* İyi, çünkü `terraform test` (1.6), `mock_provider` (1.7), ephemeral değerler (1.10) ve write-only argümanlar (1.11)
  var.
* Kötü, çünkü lisans BUSL 1.1; Terraform'u bir ürün olarak sunanlar için kısıt.
* Kötü, çünkü state şifrelemesi yok.

### OpenTofu 1.13.12

[OpenTofu 1.13.12](https://github.com/opentofu/opentofu/releases/tag/v1.13.12) (17 Aralık 2026),
[State şifrelemesi](https://opentofu.org/docs/language/state/encryption/),
[Tedarik zinciri duyurusu](https://opentofu.org/blog/supply-chain-26-12-05/)

* İyi, çünkü açık lisans (MPL-2.0, Linux Foundation, CNCF Sandbox).
* İyi, çünkü istemci taraflı state ve plan şifrelemesi var (1.7).
* Kötü, çünkü tflint OpenTofu'ya özgü sözdizimini desteklemiyor, `.tofu` dosyalarını sessizce atlıyor.
* Kötü, çünkü `hashicorp/*` sağlayıcıları çatallardan yeniden derleniyor. Zaman zaman geride kalıyor; olaydan beri
  dondurulmuş.
* Kötü, çünkü kilit dosyası Terraform'unkiyle paylaşılamaz: aynı sağlayıcının kayıt adresi ve hash'i farklı.

### Kabuk betiği

* İyi, çünkü bugün çalışıyor; yeni araç yok.
* Kötü, çünkü plan yok. Kurulumun ne olduğu betiği okuyarak anlaşılır; test edilemez.

### Helmfile

[Helmfile](https://github.com/helmfile/helmfile)

* İyi, çünkü Helm release'lerinin bildirimli listesi; `helmfile diff` bir tür plan.
* Kötü, çünkü cluster'ı ve sırları kurmaz; yine bir betik gerekir.

### Terraform cluster'ı kurar (tehcyx/kind 0.13.0)

[tehcyx/terraform-provider-kind](https://github.com/tehcyx/terraform-provider-kind)

* İyi, çünkü tek komut. `kind_load` (0.12.0+) imajları da yükler.
* İyi, çünkü sağlayıcılar cluster'ın çıktısıyla bağlanır; kubeconfig dosyasına bağlı değil.
* Kötü, çünkü topluluk sağlayıcısı. Kubeconfig ve istemci anahtarı state'e yazılır, hassas işaretlenmez.
* Kötü, çünkü `kind_load` düğüm seçemez.

### Cluster dışarıda, Terraform yalnızca Helm

[helm/kind-action](https://github.com/helm/kind-action)

* İyi, çünkü state'te cluster anahtarı olmaz.
* Kötü, çünkü iki araç, iki adım; yerel ve CI kurulumu ayrılır.

### data_wo

[kubernetes_secret_v1](https://registry.terraform.io/providers/hashicorp/kubernetes/latest/docs/resources/secret_v1)

* İyi, çünkü değer state'e ve plana yazılmaz.
* Kötü, çünkü değişiklik görülmez; sürüm elle artırılır.

### data, sensitive ile

* İyi, çünkü değişiklik görülür.
* Kötü, çünkü `sensitive` yalnızca çıktıyı gizler; değer state'te düz metindir.

### Kubernetes dışında (kubectl)

* İyi, çünkü state'e hiçbir şey girmez.
* Kötü, çünkü kurulumun bir parçası koddan çıkar; Terraform Secret'ın varlığını bilmez.

### Yerel ve geçici state

* İyi, çünkü sızacak kalıcı bir kopya yok.
* Kötü, çünkü iki kişi aynı cluster'ı yönetemez. Yerel cluster için zaten gerekmez.

### CI artifact'i ya da git

[Artifact indirme](https://docs.github.com/en/actions/how-tos/manage-workflow-runs/download-workflow-artifacts)

* İyi, çünkü kolay.
* Kötü, çünkü açık depoda herkes indirir; kubeconfig ve anahtar sızar. Kilit yok.

### Uzak backend

[HCP Terraform Free](https://www.hashicorp.com/en/blog/continuing-hcp-terraform-s-enhanced-free-tier-experience),
[S3 backend](https://developer.hashicorp.com/terraform/language/backend/s3),
[GitLab state](https://docs.gitlab.com/user/infrastructure/iac/terraform_state/)

* İyi, çünkü kilit ve paylaşım.
* Kötü, çünkü geçici bir cluster için gereksiz bir dış bağımlılık ve kimlik.

### install-tools.sh

* İyi, çünkü diğer araçlarla aynı yol: sürüm ve sağlama toplamı betikte. Zincirde bir action eksik.
* Kötü, çünkü sağlama toplamı sürümle birlikte elle güncellenir.

### hashicorp/setup-terraform

[hashicorp/setup-terraform](https://github.com/hashicorp/setup-terraform) v4.0.1

* İyi, çünkü yaygın; Dependabot SHA'sını günceller.
* Kötü, çünkü bir action daha. Olay HashiCorp'un kendi CI'ındaydı.

### GitHub'ın ayarları Terraform'la

[integrations/github](https://registry.terraform.io/providers/integrations/github/latest/docs),
[Attestation doğrulama](https://github.com/integrations/terraform-provider-github/blob/main/VERIFY_ATTESTATIONS.md),
[pull_request_target](https://docs.github.com/en/actions/reference/workflows-and-actions/events-that-trigger-workflows)

* İyi, çünkü ayarlar gözden geçirilebilir ve geri alınabilir.
* Kötü, çünkü kalıcı state, sırlar state'te, tavuk-yumurta (bölüm 6).

## Ek Bilgiler

* [HCSEC-2026-64](https://discuss.hashicorp.com/t/hcsec-2026-64-security-update-regarding-hashicorp-ci-systems/78844):
  5 Aralık 2026'da HashiCorp'un CI sistemlerinde zararlı etkinlik. HashiCorp kendi binary'lerinin, kaydın ve
  sağlayıcılarının doğrulandığını söylüyor. Önerisi:
  * kilit dosyası kullanmak;
  * yalnızca resmî kanallardan indirmek;
  * otomatik yükseltmeyi şimdilik durdurmak.

  Bu adımdaki sürümlerin hepsi 5 Aralık'tan önce yayımlandı. tehcyx/kind topluluk sağlayıcısı, olayın kapsamı dışında.
* [GHSA-69fq-xp46-6x23](https://github.com/aquasecurity/trivy/security/advisories/GHSA-69fq-xp46-6x23):
  trivy-action etiketleri; action'lar tam commit SHA'sıyla.
* İlgili: ADR-0049 (imaj, Trivy, smoke), ADR-0050 (Kubernetes, Helm, kind), ADR-0021 (Dependabot), ADR-0020 (Actions
  SHA'ları).
* İş: #22.

**Güncelleme (2026-12-23, [ADR-0086](0086-clickhouse-ve-raporlama-kubernetes.md)):** Terraform ClickHouse'un operatörünü
kurar (`helm_release.clickhouse_operator`, kendi namespace'i) ve altyapıdan sonra ClickHouseInstallation'ı bekler
(`kubectl wait`, `Completed`). Operatörün parolası chart'ın değeri yerine write-only Secret'ta: Helm release'inin
değerleri state'e girer. Secret'lar on ikiye çıktı (`clickhouse-secrets`, `reporting-service-secrets`).
