# step-14.13: ClickHouse ve raporlama Kubernetes'te

**Konu:** okuma modeli kind cluster'ında: Altinity clickhouse-operator ve tek düğümlük ClickHouseInstallation,
reporting-service'in chart'ı, Terraform'da operatör ve sırlar; smoke raporu gateway üzerinden okur.
**ADR:** [ADR-0086](../adr/0086-clickhouse-ve-raporlama-kubernetes.md). **Issue:** #36. **Önceki:**
[step-14.8](step-14.8.md). **Sonraki:** [step-14.9](step-14.9.md).

Sıra notu: 14.13, 14.9...14.12'den önce geldi (o adımlar henüz Ready). Backoffice'in chart'ı backoffice-service'le
birlikte step-14.11'de.

## Bu adımda ne yaptık?

Önce tarama:

* **Var olan:** library chart (Deployment, Service, PDB, HTTPRoute, ConfigMap; ADR-0050), altyapı chart'ı, Terraform'un
  kind kurulumu ve write-only sırları (ADR-0054), check-charts.sh (lint, render, kubeconform, bütçeler), gateway'in
  `/api/v1/reports/**` rotası (ADR-0081), ClickHouse'un users.xml ve config.xml'i (compose ve testler aynı dosya).
* **Eksik olan:** ClickHouse ve reporting-service kind'da yok; library chart ClickHouse adresini bilmiyor; Terraform'da
  operatör, ClickHouse'un sırları ve reporting'in Redis parolası yok; smoke raporu denetlemiyor.

**Operatör** (`infra/terraform/kind/releases.tf`): Altinity clickhouse-operator 0.28.0, `clickhouse-operator`
namespace'inde, yalnızca `reservation`'ı izler. CRD'leri Helm ilk kurulumda yükler (crdHook kapalı), metrik yan
konteyneri kapalı. Operatörün kullanıcısının parolası write-only Secret'ta (`secrets.tf`), chart'ın değerinde değil.

**ClickHouse** (`infra/helm/reservation-infra/templates/clickhouse.yaml`): ClickHouseInstallation, tek shard ve tek
replika. users.xml ve config.xml `configuration.files`'a (Terraform `file()` ile okur); parolalar `clickhouse-secrets`'tan
ortam değişkeni. Pod uid 101, kalıcılık yok, Service `clickhouse:8123`.

**reporting-service:** `reporting-service/helm` (library chart'tan; `database: false`, `clickhouse: true`, Redis, Kafka),
umbrella'da yedinci servis. Library chart'ın ConfigMap'ine `RESERVATION_CLICKHOUSE_URL` (`global.clickhouse.url`, üç
ortamın values'unda). Sırlar `reporting-service-secrets` (ClickHouse'un üç kullanıcısı, Redis); `redis-secrets`'a
`REPORTING_REDIS_PASSWORD`. Gateway'in chart'ına `SERVICES_REPORTINGSERVICE_URL`. Test'te tek kopya.

**Sıra:** operatör → altyapı → `kubectl wait clickhouseinstallation/reservation` (`Completed`) → servisler.

**Denetimler:** check-charts.sh reporting chart'ını da lint eder ve ClickHouse'un dosyalarıyla render eder; kubeconform
CHI'yi CRD kataloğunun şemasıyla doğrular. `terraform test`'e yeni koşu. Smoke'a rapor denetimi; CI'da kind'ın metrik
servis sayısı 7.

## Öğrenilecekler

### Operatör kendi `default`'unu yazar

Operatör her ClickHouse'a `chop-generated-users.xml` koyar: kendi kullanıcısı ve `default`'un ağ kuralları. Parolayı
yazmaz; imajın `default`'u parolasızdır. ClickHouse `users.d`'yi ada göre birleştirir: `reservation.xml` sonra gelir ve
`<default remove="remove"/>` onu siler. Bu satır compose için yazılmıştı (imajın giriş betiği kapalı); operatörde de aynı
satır parolasız kapıyı kapatıyor. Satır kalkınca pod'dan `clickhouse-client` parolasız `default` olarak bağlandı.

### Değer state'e girer, Secret girmez

Helm sağlayıcısı release'in değerlerini Terraform state'ine yazar. Operatörün chart'ı parolayı değer olarak alır
(`secret.password`); öyle verilse parola state'te dururdu. Chart Secret'ı yaratmayınca (`secret.create: false`) operatör
aynı adlı Secret'ı okur; Terraform onu `data_wo` ile yazar (ADR-0054'ün kuralı). `terraform test` bunu sınar.

### `runAsNonRoot` kullanıcıyı seçmez

`runAsNonRoot: true` yalnızca denetler: imaj root açılacaksa kubelet pod'u başlatmaz (`CreateContainerConfigError`).
ClickHouse'un imajı root açılır ve giriş betiği `clickhouse` kullanıcısına geçer; Kubernetes'te kullanıcı pod'da verilir
(101). Root olmadan giriş betiği `chown` yapmaz; veri klasörü `fsGroup` ile yazılabilir.

### Helm CR'yi yazar, beklemez

Helm ClickHouseInstallation'ı yazıp çıkar; pod'u operatör sonra kurar. Servisler aynı anda açılsa reporting'in göçü
bağlantı bulamazdı. Terraform araya `kubectl wait --for=jsonpath={.status.status}=Completed` koyar.

## Kendin dene

```bash
# İmajlar (reporting-service yeni), chart'lar ve kurulum
(cd reporting-service && ./gradlew bootBuildImage)
infra/helm/build-dependencies.sh
(cd infra/terraform/kind && terraform apply)

# Operatör ve ClickHouse
kubectl get pods -n clickhouse-operator
kubectl get chi -n reservation
kubectl exec -n reservation chi-reservation-reporting-0-0-0 -- \
  clickhouse-client --user admin --password admin -q "SELECT name FROM system.users"

# default kapalı
kubectl exec -n reservation chi-reservation-reporting-0-0-0 -- clickhouse-client -q "SELECT 1"

# Rapor gateway üzerinden (smoke da aynısını yapar)
TOKEN=$(curl -s localhost:8180/realms/reservation/protocol/openid-connect/token \
  -d grant_type=password -d client_id=reservation-dev-cli -d username=orhan -d password=test | jq -r .access_token)
curl -s -H "Authorization: Bearer $TOKEN" \
  'localhost:8080/api/v1/reports/bookings?from=2026-12-01T00:00:00Z&to=2027-01-01T00:00:00Z&size=5' | jq

# Denetimler
infra/k8s/check-charts.sh
(cd infra/terraform/kind && terraform test)
infra/smoke/smoke.sh
```

## Doğrulama

* check-charts.sh: on üç chart lint'ten geçti; kubeconform 131 kaynak geçerli (CHI dahil).
* `terraform test` 8/8.
* Yerel kind'da, operatör ve CHI aynı şablonla elle (Docker Desktop'ın kind API portu kopuktu, kubectl düğümün
  içinden): CHI `Completed`, pod uid 101, altı kullanıcı (`default` yok), salt okur `readonly=1` ve
  `max_memory_usage` 1 GB. reporting-service on bir göçü uyguladı, açılış 12,8 s; kümedeki rezervasyon geçmişi
  (16 539) yazıldı. Rapor admin ve orhan için 200 (ilk 2,6 s, önbellekten 86 ms), huni 200.
* Aynı denemede inventory ve payment olayları DLT'ye gitti: kümedeki o iki imaj 14.x'ten eski, olayda sağlayıcı ve
  sürüm alanları yok. CI'da imajlar taze.
* CI'ın kind işi: apply, smoke (rapor denetimi dahil), kesinti testi, destroy.

## Kır ve gör

Her deney bir şeyi bozdu, denetimi koştu, geri aldı.

1. **users.xml verilmezse** (`--set-file clickhouse.users` yok). `helm template` durdu: `clickhouse.users gerekli`.
2. **ClickHouse adresi boş** (`global.clickhouse.url=`). Umbrella render'ı durdu: `global.clickhouse.url gerekli`.
3. **CHI'de yazım hatası** (`shardsCount` yerine `shardCount`). kubeconform: `additional properties 'shardCount' not
   allowed` (CRD şeması `-strict`).
4. **reporting'in sırrı yok** (`reporting-service-secrets` silindi). `terraform test`'te `every_secret_is_write_only`
   düştü.
5. **Operatör her namespace'i izliyor** (`watchNamespaces = []`). `terraform test`'te yeni koşu düştü.
6. **Operatörün parolası chart'ta** (`secret.create = true`, parola değerde). `terraform test` düştü: parola state'e
   girerdi.
7. **Pod'un kullanıcısı yok** (runAsUser, runAsGroup ve fsGroup kalktı; runAsNonRoot kaldı). Kümede pod açılmadı:
   `container has runAsNonRoot and image will run as root`, CHI `InProgress`'te kaldı.
8. **`default` silinmiyor** (users.xml'den `<default remove="remove"/>` kalktı). Kümede CHI `Completed`, pod'dan
   parolasız `clickhouse-client` `default` olarak bağlandı (`plaintext_password`, boş). Geri alınınca
   `Authentication failed`.

Sonuç 8/8.
