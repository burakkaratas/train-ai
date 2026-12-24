---
status: "accepted"
date: 2026-12-23
decision-makers: [proje ekibi]
---

# ClickHouse ve raporlama Kubernetes'te: Altinity clickhouse-operator 0.28 ve tek düğümlük ClickHouseInstallation (kullanıcılar compose'un dosyasından, default kapalı, root değil, kalıcılık yok), reporting-service chart'ı umbrella'da, Terraform operatörü kurar ve ClickHouse'u bekler; backoffice chart'ı step-14.11'de

## Bağlam ve Problem

Okuma modeli (ADR-0079...0085) compose'da ve testlerde çalışıyor; kind cluster'ında yok. reporting-service'in chart'ı
yok, umbrella altı servisi kuruyor, CI'ın kind smoke'u metrik gönderen servisi altı sayıyor. ClickHouse'un kullanıcıları,
profilleri, kotaları ve sunucu ayarı iki XML dosyasında (`infra/clickhouse/users.xml`, `config.xml`); compose ve
Testcontainers ikisini de aynen bağlar.

Sorular:

* ClickHouse Kubernetes'te neyle kurulur: operatör mü, kendi StatefulSet'imiz mi?
* Kullanıcılar ve sınırlar "kod olarak" nerede durur; compose'unkiyle aynı mı kalır?
* reporting-service ve backoffice'in chart'ları, ortam başına değerleri, sırları ve Terraform'daki sırası.

## Karar Etkenleri

* Tek kaynak: kullanıcılar, yetkiler, sınırlar ve satır politikası ayarı compose'da, testte ve kind'da aynı dosya.
* Güvenlik varsayılanı: parolasız kullanıcı yok, pod root değil, parola state'e girmez (ADR-0054).
* Üretime giden yol: AWS'de (EKS) aynı tanım; replika ve Keeper eklenince operatör kurar.
* kind'ın belleği: CI makinesi 16 GB; on iki servis kopyası, Kafka, Keycloak ve LGTM zaten orada.
* Kurulum tek komut (`terraform apply`) ve `destroy` her şeyi kaldırır.

## Değerlendirilen Seçenekler

* Altinity clickhouse-operator 0.28 ve ClickHouseInstallation (seçilen)
* Kendi StatefulSet'imiz (reservation-infra'da, PostgreSQL ve Kafka gibi)
* ClickHouse'un resmî operatörü
* Hazır Helm chart'ı (Bitnami)

## Karar

Seçilen: Altinity clickhouse-operator 0.28 ve tek düğümlük ClickHouseInstallation. Sorulmadı, önerilen seçildi.

### Operatör (Terraform, `infra/terraform/kind/releases.tf`)

* `helm_release.clickhouse_operator`: `https://helm.altinity.com`, `altinity-clickhouse-operator` 0.28.0; imaj
  `altinity/clickhouse-operator:0.28.0` kind'a yüklenir (sürüm tek yerde, `images.tf`).
* Kendi namespace'inde (`clickhouse-operator`), yalnızca `reservation`'ı izler (`watchNamespaces`).
* CRD'leri Helm ilk kurulumda `crds/`'den yükler; yükseltmedeki CRD işi (`crdHook`, kubectl imajıyla Job) kapalı: kind her
  seferinde baştan kurulur. Operatörün metrik yan konteyneri kapalı: metrikler OTLP'den (ADR-0062).
* Operatörün ClickHouse'a bağlandığı kullanıcının (`clickhouse_operator`) parolası chart'ın değeri değil: chart'ın değeri
  Helm release'ine, release state'e girer. Terraform write-only bir Secret yazar (`clickhouse-operator`, `data_wo`),
  chart Secret yaratmaz (`secret.create: false`). Operatör bu kullanıcıyı her ClickHouse'a kendisi yazar, yalnızca
  operatörün pod adresinden bağlanır.

### ClickHouse (`infra/helm/reservation-infra/templates/clickhouse.yaml`)

* Tek shard, tek replika, Keeper yok (ReplicatedMergeTree yok, ADR-0080).
* Kullanıcılar ve sunucu ayarı compose'un dosyaları: Terraform `file()` ile okur, chart CHI'nin `configuration.files`'ına
  koyar, operatör `users.d/reservation.xml` ve `config.d/reservation.xml` olarak bağlar. Parolalar ortamdan
  (`from_env`), `clickhouse-secrets`'tan.
* `default` kullanıcısı kapalı kalır: users.xml onu siler. Operatör kendi dosyasında (`chop-generated-users.xml`)
  `default`'a ağ kuralı yazar; dosyalar ada göre birleşir, `reservation.xml` sonra gelir ve siler. Silme kalkınca
  operatörün kurduğu sunucuda parolasız `default` açık kalıyor (kır ve gör 8).
* Pod root değil: `runAsUser`/`runAsGroup`/`fsGroup` 101 (imajın `clickhouse` kullanıcısı), yetkiler kapalı, seccomp
  RuntimeDefault. Kullanıcı verilmezse imaj root açılır ve kubelet pod'u başlatmaz (kır ve gör 7).
* Bellek 1Gi (istek = sınır; sunucu %90'ını kullanır). Kalıcılık yok (`emptyDir`, en çok 2Gi), compose ile aynı: okuma
  modeli olaylardan yeniden kurulur.
* Service compose'daki adla: `clickhouse:8123` (serviceTemplate, ClusterIP). Servislerin adresi `global.clickhouse.url`.

### reporting-service

* Chart `reporting-service/helm` (library chart'tan); umbrella'da yedinci servis. Library chart'a `clickhouse: true`
  anahtarı: ConfigMap'e `RESERVATION_CLICKHOUSE_URL`. PostgreSQL'i yok (`database: false`), Redis (ADR-0085) ve Kafka var.
* Sırlar `reporting-service-secrets`: ClickHouse'un üç kullanıcısı (sahip, salt okur, yazar) ve Redis; servis istemcisi
  yok (yalnızca token doğrular). Redis'in `reporting` kullanıcısının parolası `redis-secrets`'a.
* Gateway'in rotası zaten var (ADR-0081); chart'a adresi: `SERVICES_REPORTINGSERVICE_URL`.
* Kopya: test'te 1 (sınanacak Quartz cluster'ı ya da kesinti testi yok, bellek ClickHouse'a kalır), prod'da 2, dev'de 1.
* Sıra: operatör → altyapı (CHI dahil) → `kubectl wait` CHI `Completed` → servisler. reporting açılışta göçleri koşar;
  ClickHouse yoksa açılamaz.

### Backoffice

backoffice-service step-14.11'de yazılacak; chart'ı o adımda aynı library chart'la gelir. Bu adımda yok.

### Kapsam dışı

* Kalıcı disk, yedek (clickhouse-backup), replika ve Keeper: okuma modeli olaylardan kurulur; üretim için AWS notu.
* ClickHouse'un metrikleri Prometheus'a (operatörün exporter'ı ya da ClickHouse'un `/metrics`'i): step-14.12 (panolar).

### AWS'de

Aynı operatör EKS'te; CHI'ye `volumeClaimTemplates` (gp3), replika 2 ve ClickHouseKeeperInstallation eklenir, crdHook
açılır. Parolalar Secrets Manager'dan External Secrets ile aynı Secret adlarına. Yönetilen seçenek ClickHouse Cloud:
users.xml yerine SQL ile kullanıcı ve `config.d` yerine hizmetin ayarı (ADR-0084'ün notu); prod values'ta adres
`jdbc:clickhouse:https://...:8443`.

### Doğrulama

* `infra/k8s/check-charts.sh`: `helm lint --strict` (reporting chart'ı dahil), üç ortamın render'ı, kubeconform 131
  kaynak geçerli (ClickHouseInstallation CRD kataloğunun şemasıyla, `-strict`).
* `terraform test` 8/8: yeni koşu ClickHouse'un dosyalarının compose'unkiler olduğunu, iki imajın yüklendiğini ve
  operatörün yalnızca `reservation`'ı izlediğini sınar; on iki Secret ve operatörün Secret'ı write-only, chart Secret
  yaratmaz.
* Yerel kind'da (operatör ve CHI elle, aynı şablonla): CHI `Completed`, pod uid 101, kullanıcılar users.xml'den
  (`default` yok, salt okur `readonly=1`, `max_memory_usage` 1 GB); reporting-service on bir göçü uyguladı, rezervasyon
  olayları yazıldı; rapor admin ve sağlayıcı için 200 (ilk istek 2,6 s, önbellekten 86 ms), huni 200.
* CI'ın kind işi: `terraform apply`, smoke (yeni denetim: ödenen rezervasyon Kafka → ClickHouse → gateway üzerinden
  sağlayıcının raporunda onaylı, 600, kendi kimliğiyle; metrik gönderen yedi servis), kesinti testi, `destroy`.
* Kır ve gör 8/8 (step-14.13.md).

## Seçeneklerin Artı ve Eksileri

### Altinity clickhouse-operator 0.28 (seçilen)

* İyi, çünkü replika, shard, Keeper, sürüm yükseltme (sırayla yeniden başlatma) ve şema yayımı operatörde; üretimde aynı
  tanım büyür.
* İyi, çünkü `configuration.files` compose'un XML'ini aynen alır: kullanıcılar tek kaynakta.
* İyi, çünkü olgun (2019'dan beri, Apache 2.0), Helm chart'ı ve CRD şeması var (kubeconform katalogda).
* Kötü, çünkü bir bileşen daha (operatör pod'u, yedi CRD) ve kendi kullanıcısı (`clickhouse_operator`, erişim yönetimi
  yetkili; ağ kuralıyla yalnızca operatörün pod'u).
* Kötü, çünkü 0.28 kırıcı değişiklikler getirdi (kısıtlı güvenlik bağlamı, geçersiz pod şablonu reddi); sürüm sabit.

### Kendi StatefulSet'imiz

* İyi, çünkü bileşen yok; PostgreSQL ve Kafka gibi tek şablon.
* Kötü, çünkü replika ve Keeper gelince yeniden yazılır; yükseltme ve yapılandırma yayımı elle.

### ClickHouse'un resmî operatörü

* İyi, çünkü üreticinin kendisi.
* Kötü, çünkü henüz 0.0.x: CRD'ler ve davranış değişiyor, belgesi az.

### Hazır Helm chart'ı (Bitnami)

* Kötü, çünkü Bitnami'nin ücretsiz imaj ve chart kataloğu 2025'te "legacy"ye çekildi; güncel sürüm ücretli.
* Kötü, çünkü kullanıcılar chart'ın değerlerinde: users.xml'in tek kaynağı bozulur.

## Ek Bilgiler

* [Altinity clickhouse-operator 0.28.0](https://github.com/Altinity/clickhouse-operator/releases/tag/release-0.28.0),
  [Helm chart'ı (Artifact Hub)](https://artifacthub.io/packages/helm/altinity-clickhouse-operator/altinity-clickhouse-operator)
* [ClickHouseInstallation alanları](https://github.com/Altinity/clickhouse-operator/blob/master/docs/custom_resource_explained.md)
* [ClickHouse'un resmî operatörü](https://github.com/ClickHouse/clickhouse-operator)
* [Bitnami kataloğunun değişikliği](https://github.com/bitnami/charts/issues/35164)
* İlgili: ADR-0050 (Helm, kind), ADR-0054 (Terraform), ADR-0064 (kaynaklar), ADR-0079 (kullanıcılar), ADR-0084 (satır
  politikası), ADR-0085 (önbellek).

* **Güncelleme (2026-12-24, [ADR-0089](0089-backoffice-vaadin.md)):** ertelenen backoffice chart'ı geldi (`backoffice-service/helm`, umbrella'da, tek
  kopya). Library chart'a iki seçimli değer: `contextPath` (probe yollarının öneki) ve `route.pathPrefix` (rota yalnızca o
  önekle eşleşir; Envoy'un `api` dinleyicisinde `/backoffice`, gerisi gateway'e). Terraform `backoffice-service-secrets`'ı
  yazar; smoke kind'da da backoffice'in Keycloak'a yönlendirdiğini denetler, metrik gönderen servis sekiz.
* **Güncelleme (2026-12-24, [ADR-0090](0090-admin-panolari-grafana.md)):** "Kapsam dışı"taki ClickHouse metrikleri step-14.12'de geldi. ClickHouse'un kendi `/metrics`'i kullanıldı (operatörün exporter'ı değil): `config.xml`'de `<prometheus>` (9363), CHI servisinde `metrics` portu. Collector kazır. Uyarılar: `ClickHouseDown`, `ClickHouseTooManyParts`. Grafana'nın parolası aynı `clickhouse-secrets`'tan.
