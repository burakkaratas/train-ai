# step-05.13: Kurulum kod olarak: Terraform ve kind

Karar: [ADR-0054](../adr/0054-terraform-kind-kurulum-kod-olarak.md) · Kubernetes, Helm, kind:
[ADR-0050](../adr/0050-kubernetes-helm-kind.md) · İmaj, Trivy, smoke: [ADR-0049](../adr/0049-konteyner-imaji-trivy-smoke.md) ·
Issue: #22

## Bu adımda ne yaptık?

* Yerel ve CI cluster'ını artık Terraform 1.17.3 kuruyor. Kabuk betikleri (`up.sh`, `down.sh`, `secrets.sh`) ve
  `kind-cluster.yaml` silindi. Tek yol `infra/terraform/kind`: `terraform apply` kurar ya da günceller,
  `terraform destroy` siler.
* Cluster'ı ve imaj yüklemelerini `tehcyx/kind` sağlayıcısı yapıyor. Envoy Gateway'i, altyapıyı ve servisleri Helm
  sağlayıcısı kuruyor.
* kind'ın Gateway manifesti (`infra/k8s/gateway.yaml`) bir chart oldu: `infra/helm/reservation-kind-gateway`.
* Parolalar Kubernetes'e write-only alanla gidiyor (`data_wo`). State'e ve plana hiçbir parola yazılmıyor.
* `terraform test` kurulumun kurallarını cluster açmadan, sahte sağlayıcılarla koruyor. Kurallar: portlar yalnızca
  `127.0.0.1`'de, node imajı digest'iyle, sırlar write-only, prod kind'a kurulmaz.
* CI'da yeni bir `terraform` işi var: biçim, kilit dosyası, doğrulama, tflint, test. `kubernetes (kind)` işi planı iş
  özetine yazıyor, sonra apply, smoke, kesinti testi ve her durumda destroy çalıştırıyor.
* Dependabot sağlayıcıları kilit dosyasıyla birlikte yükseltiyor; 7 gün bekleme var.
* GitHub deposunun kendi ayarlarını Terraform'la yönetmek değerlendirildi, uygulanmadı (ADR-0054, bölüm 6).

```text
infra/terraform/kind/versions.tf           Terraform = 1.17.3, dört sağlayıcı tek sürümle
infra/terraform/kind/main.tf               kind_cluster: bir kontrol, iki işçi; sağlayıcılar cluster'ın çıktısıyla
infra/terraform/kind/images.tf             dış imajlar, servis imajlarının etiketi (imaj kimliği), kind_load
infra/terraform/kind/secrets.tf            namespace, sekiz Secret (data_wo); değerler varsayılan + infra/.env
infra/terraform/kind/releases.tf           Envoy Gateway, kind'ın Gateway'i, altyapı, servisler
infra/terraform/kind/variables.tf          environment (dev|test), secrets_revision, env_file
infra/terraform/kind/tests/plan.tftest.hcl yedi plan testi, sahte sağlayıcılarla
infra/terraform/kind/.terraform.lock.hcl   sağlayıcıların hash'leri (Linux, Windows)
infra/terraform/kind/.tflint.hcl           tflint-ruleset-terraform 0.17.0, "all" önayarı
infra/helm/reservation-kind-gateway/       EnvoyProxy, GatewayClass, Gateway (eski infra/k8s/gateway.yaml)
infra/helm/build-dependencies.sh           chart bağımlılıkları, Terraform'dan önce (check-charts.sh de kullanır)
infra/k8s/install-tools.sh                 kind yerine Terraform ve tflint, sağlama toplamıyla
.github/workflows/image.yml                terraform işi; kind işi Terraform'la
.github/dependabot.yml                     terraform ekosistemi
```

## Öğrenilecekler

### Plan, apply, state

Betik "şunu yap, sonra şunu" der. Terraform ise "şu olsun" der: kodda istenen durum var. Terraform son bildiği
durumu state'te (`terraform.tfstate`) tutar, ikisini karşılaştırır ve farkı bir plan olarak gösterir. `apply` o planı
uygular. Hiçbir şey değişmediyse plan boştur:

```bash
terraform plan -detailed-exitcode     # 0: değişiklik yok, 2: var, 1: hata
```

Sırayı kaynaklar arasındaki başvurular belirler. `helm_release.services`, `kind_load.service`'in çıktısını kullanıyorsa
ondan sonra kurulur. Başvuru yoksa ama sıra yine önemliyse `depends_on` gerekir. Bu adımda iki eksik `depends_on`
gerçek kurulumda ortaya çıktı (bkz. [Kır ve gör](#kır-ve-gör)).

### Write-only: Terraform'un saklamadığı değer

Terraform kaynakların bütün alanlarını state'e yazar. `sensitive` yalnızca ekrandaki çıktıyı gizler; değer state'te
düz metindir. Terraform 1.11'deki write-only alanlar (`data_wo`) bunu değiştirir. Değer kaynağa gider, state'e ve
plana hiç yazılmaz:

```hcl
resource "kubernetes_secret_v1" "this" {
  for_each         = toset(keys(local.secret_data))
  data_wo          = sensitive(local.secret_data[each.key])
  data_wo_revision = var.secrets_revision
}
```

Bedeli şu: Terraform değeri bilmediği için değiştiğini de göremez. Değer yalnızca `data_wo_revision` değişince yeniden
gönderilir. Bu yüzden bir parola değişince `secrets_revision` elle artırılır.

### Plan anında olmayan tipler

Envoy'un Gateway'i, GatewayClass'ı ve EnvoyProxy'si Kubernetes'in kendi tipleri değil. Onları Envoy Gateway'in chart'ı
CRD olarak kurar. `kubernetes_manifest` kaynağının şemasını plan anında cluster'dan okur, ama boş bir cluster'da bu
tipler henüz yok. Bu yüzden manifest bir chart oldu: Helm onu uygulama anında kurar, o zaman CRD'ler hazırdır.

### Terraform'un dışındaki adımlar

Terraform'un sağlayıcısı olmayan üç adım `local-exec` ile çalışıyor: `docker pull`, `docker tag`, `kubectl wait`. Komutlar Windows'un cmd'sinde de Linux'un sh'inde de aynı çalışsın diye
yönlendirme kullanmıyor; yalnızca `||` var, ikisinde de aynı anlamda. Terraform bu komutların ne yaptığını görmez.
Yalnızca tetiklerini görür (`triggers_replace`): tetik değişince komut yeniden çalışır.

Bir adım Terraform'un içine hiç giremedi: chart bağımlılıklarının paketlenmesi. Terraform önce bütün kaynakları planlar,
sonra uygular; `local-exec` uygulama anında çalışır. Helm sağlayıcısı ise umbrella'nın bağımlılıklarını plan anında
paketliyor (`dependency_update`). Bu yüzden paketleme, servis imajları gibi Terraform'dan önce:
`infra/helm/build-dependencies.sh`.

Aynı nedenle sağlayıcı yerel bir chart'ın şablonu değişince bunu görmez; yalnızca sürüme ve değerlere bakar. Chart
kaynaklarının özeti release'e bir değer olarak gidiyor (`chartDigest`): şablon değişince değer, değer değişince release
değişir.

Servis imajının etiketi imajın kimliğinden geliyor. Kimliği `external` veri kaynağı her planda
`docker image inspect` ile okuyor. İmaj yeniden derlenince kimlik ve etiket değişir; plan yalnızca o servisin
yüklemesini ve release'in değerini değiştirir.

### Sahte sağlayıcılarla test

`terraform test` bir modülü gerçekten kurmadan, `command = plan` ile sınar. `mock_provider` sağlayıcıların yerine
sahte değerler üretir. Böylece cluster, Docker ya da ağ gerekmez:

```hcl
# docker image inspect'in yerine: her servisin imaj kimliği aynı.
mock_provider "external" {
  mock_data "external" {
    defaults = {
      result = { id = "sha256:0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef" }
    }
  }
}

run "ports_listen_only_on_localhost" {
  command = plan

  assert {
    condition = alltrue([
      for mapping in kind_cluster.this.kind_config[0].node[0].extra_port_mappings : mapping.listen_address == "127.0.0.1"
    ])
    error_message = "Port eşlemeleri yalnızca 127.0.0.1'e bağlanmalı; ağdaki başka makine erişemez."
  }
}
```

Testler kurulumun kurallarını korur, Terraform'un kendisini değil.

### Kilit dosyası

`.terraform.lock.hcl` her sağlayıcının sürümünü ve paketlerinin hash'lerini tutar. `init -lockfile=readonly`,
indirilen paketin hash'i dosyadakilerle tutmazsa durur. Kilit dosyası Linux ve Windows hash'lerini birlikte taşıyor:
yerelde Windows, CI'da Linux. Aralık 2026'da HashiCorp'un CI sistemleri ele geçirildi (HCSEC-2026-64); HashiCorp'un ilk
önerisi kilit dosyası kullanmak.

## Java özellikleri

Bu adımda Java kodu değişmedi; adım yalnızca kurulum ve CI. Yeni bir Java özelliği kullanılmadı.

## Kendin dene

```bash
infra/helm/build-dependencies.sh
cd infra/terraform/kind
terraform init -lockfile=readonly
terraform test                          # yedi plan testi, cluster açılmaz
terraform plan                          # ne kurulacak
terraform apply
cd ../../..
infra/smoke/smoke.sh
infra/k8s/disruption.sh
(cd infra/terraform/kind && terraform plan -detailed-exitcode; echo $?)     # 0: değişiklik yok
(cd infra/terraform/kind && terraform destroy)
```

Parolaların state'te olmadığını görmek (cluster açıkken):

```bash
cd infra/terraform/kind
terraform show -json | jq '[.values.root_module.resources[] | select(.type=="kubernetes_secret_v1") | .values.data_wo]'
# [null, null, null, null, null, null, null, null]
kubectl get secret postgres-secrets -n reservation -o jsonpath='{.data}' | jq 'keys'   # değer cluster'da
```

## Ölçüm

Bu makinede (Windows 11, Docker Desktop, WSL 2). Kurulum üç denemede tamamlandı, çünkü iki eksik bağımlılık çıktı
(bkz. [Kır ve gör](#kır-ve-gör)). Süreler Terraform'un kaynak başına raporundan:

| Kaynak | Süre |
|---|---|
| `kind_cluster.this` (üç düğüm, hazır olana kadar) | 43 s |
| `kind_load.external` (beş imaj, paralel, her biri üç düğüme) | 1 dk 48 s – 3 dk 22 s |
| `kind_load.service` (beş imaj, paralel) | 2 dk 51 s – 4 dk 49 s |
| `helm_release.envoy_gateway` | 17 s |
| `terraform_data.gateway_programmed` (Gateway `Programmed`) | 11 s |
| `helm_release.infra` (PostgreSQL, Redis, Keycloak hazır) | 42 s |
| `helm_release.services` (on pod hazır) | 1 dk 13 s |
| `terraform destroy` (40 kaynak) | 1 dk 17 s |

Dış imajlar artık servis imajlarından önce yükleniyor. Parçaların toplamı yaklaşık 11 dakika; `up.sh`'ın ilk
kurulumu da 11 dakikaydı.

CI'da (GitHub'ın Linux makinesi, `ce8aeb4`) sıfırdan tek seferlik `apply` 5 dakika 42 saniye. Ardından smoke 10
saniye, kesinti testi 1 dakika 54 saniye, `destroy` 1 dakika 18 saniye. İlk CI çalıştırmasının raporunda (`6f5e14a`)
dış imajların yüklemesi 21–46 saniye, servis imajlarınınki 55 saniye – 1 dakika 5 saniye.

| Denetim | Sonuç |
|---|---|
| `terraform test` | 7 geçti, 1,3 s |
| `terraform fmt -check`, `validate`, `tflint` | temiz |
| `infra/smoke/smoke.sh` | geçti, 8 s |
| `infra/k8s/disruption.sh` (pod silme, rollout) | 376 istek, 0 hata, 2 dk 5 s |
| `terraform plan -detailed-exitcode`, kurulumdan hemen sonra | 0: değişiklik yok |
| `infra/k8s/check-charts.sh` | 73 kaynak geçerli (kind'ın Gateway chart'ı dahil) |
| `destroy`'dan sonra | kind etiketli konteyner yok, `kind-reservation` bağlamı kubeconfig'ten silindi |

**Sırlar state'te mi?** `infra/.env` yerine bir deneme dosyası verildi:
`NOTIFICATION_REDIS_PASSWORD=sentinel-9c41e7d2`, `-var secrets_revision=2`. Plan: 8 değişiklik. Apply'dan sonra
işaret değeri cluster'daki Secret'ta var; `terraform.tfstate`'te ve yedeğinde 0 kez geçiyor. Varsayılanlara dönülüp
(`secrets_revision=1`) plan yine boş.

Gatling çalıştırılmadı: servislerin kodu ve sıcak yol değişmedi.

## Kır ve gör

**Disk doldu.** İlk `apply` 334 saniyede düştü. Beş dış imajın beşi de aynı hatayı verdi:

```text
Error: failed to save image "postgres:18.7": command "docker save -o
  'C:\Users\...\Temp\kind-load543739793\images.tar' postgres:18.7" failed with error: exit status 1
```

Servis imajları aynı anda yüklenip geçti. `kind_load` her imaj için host'ta geçici bir tar dosyası açıyor ve Terraform
on yüklemeyi birden çalıştırıyordu; diskte 4,6 GB yer vardı. Düzeltme: `kind_load.service` artık `kind_load.external`'a
bağlı, aynı anda en çok beş tar açık.

**CRD'ler yoktu.** İkinci `apply` dış imajları yükledi, sonra altyapı release'inde düştü:

```text
Error: installation failed
unable to build kubernetes objects from release manifest: resource mapping
not found for name: "keycloak" namespace: "" from "": no matches for kind
"HTTPRoute" in version "gateway.networking.k8s.io/v1"
ensure CRDs are installed first
```

Altyapı chart'ı Keycloak için bir HTTPRoute içeriyor. HTTPRoute tipini Envoy Gateway'in chart'ı kuruyor, ama iki
release arasında bağımlılık yoktu: Terraform ikisini aynı anda başlattı. `up.sh`'ta bu sıra satırların sırasıydı;
Terraform'da açıkça yazılmalı. Düzeltme: `helm_release.infra`'nın `depends_on`'unda `terraform_data.gateway_programmed`.

**CI'da library chart yoktu.** Yerelde geçen kurulum CI'daki ilk sıfırdan çalıştırmada servis release'inde düştü:

```text
Error: installation failed
  with helm_release.services,
template: reservation/charts/payment-service/templates/service.yaml:2:3:
executing "reservation/charts/payment-service/templates/service.yaml" at
<include "reservation-lib.service" .>: error calling include: template: no
```

Helm sağlayıcısının kaynağında (`ModifyPlan`, v3.3.0) `dependency_update` plan anında çalışıyor. Servis chart'larının
`charts/` klasörü o anda boştu: library chart'ı paketleyecek `local-exec` uygulama anındaydı. Umbrella, servis
chart'larını library chart'sız paketledi; uygulamada paketler var göründüğü için yeniden paketlenmedi. Yerelde geçmesinin
tek nedeni, eski `check-charts.sh` çalıştırmalarından kalan doğru paketlerdi. Yerelde yeniden üretildi: servislerin
`charts/`'ı silinip yalnızca umbrella paketlenince `payment-service` paketinde `reservation-lib` 0 dosya, `helm template`
aynı hatayı veriyor. Betikten sonra render geçiyor. Düzeltme: paketleme Terraform'dan önce
(`infra/helm/build-dependencies.sh`), `dependency_update` kapalı.

**Chart değişti, plan boş.** Aynı inceleme bir eksiği daha gösterdi: sağlayıcı yerel bir chart'ın değiştiğini yalnızca
sürümünden ve değerlerinden anlıyor. `reservation-lib`'in bir şablonuna yorum satırı eklenince `chartDigest`'in
yalnızca `services` değeri değişti (`94dbb41d…` → `64f702d0…`), `infra` ve `kind_gateway` aynı kaldı.

**`docker pull` her seferinde registry'ye gidiyor.** `docker pull` imaj host'ta olsa da registry'ye sorar. İlk
denemede `redis`'in adımı 2 dakika 47 saniye, `postgres`'inki 4 dakika 47 saniye sürdü. Ağsız bir makinede de düşerdi.
Komut artık önce host'a bakıyor: `docker image inspect --format . <imaj> || docker pull -q <imaj>`.

**Port dışarıya açıldı.** `main.tf`'te bir port `listen_address = "0.0.0.0"` yapıldı:

```text
run "ports_listen_only_on_localhost"... fail
  Error: Test assertion failed
  Port eşlemeleri yalnızca 127.0.0.1'e bağlanmalı; ağdaki başka makine erişemez.
Failure! 6 passed, 1 failed.
```

Trivy'nin Terraform taraması aynı değişiklikte 0 bulgu verdi. Yanlış yapılandırma kuralları bulut sağlayıcıları için;
kind, Helm ve Kubernetes sağlayıcılarını tanımıyor. Bu kuralı `terraform test` koruyor.

**Kilit dosyası bozuldu.** Kind sağlayıcısının tek bir `zh:` hash'i değiştirildi: `init` geçti, çünkü tutan bir hash
yetiyor. Hepsi değiştirildi:

```text
Error: Failed to install provider
  the current package for registry.terraform.io/tehcyx/kind 0.13.0 doesn't match any of the
  checksums previously recorded in the dependency lock file
```

**Koda token yazıldı.** `secrets.tf`'in bir kopyasına `ghp_...` biçiminde bir token yazıldı. Trivy'nin sır taraması
CRITICAL `github-pat` buldu, çıkış kodu 1.

**State'te ne var?** Trivy'nin sır taraması yerel `terraform.tfstate`'te ve yedeğinde HIGH `AsymmetricPrivateKey`
buldu: cluster'ın istemci anahtarı. Kind sağlayıcısı bu alanları hassas işaretlemiyor. State ve sağlayıcının yazdığı
`reservation-config` kubeconfig'i bu yüzden `.gitignore`'da; CI'da state işin makinesiyle birlikte siliniyor.

**Çalışan betiği düzenlemek.** `disruption.sh` çalışırken başlığındaki bir yorum satırı değiştirildi. Bash betiği
okudukça çalıştırıyor; satır uzunluğu değişince konumu kaydı:

```text
infra/k8s/disruption.sh: line 50: syntax error near unexpected token `('
```

Dosya sağlamdı (`bash -n` temiz); yeniden çalıştırınca geçti.
