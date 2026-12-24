---
status: "accepted"
date: 2026-12-24
decision-makers: [proje ekibi]
---

# ADMIN panoları Grafana'da: ClickHouse'un resmi eklentisi, salt okur `grafana_ro`, panolar depoda; sağlayıcıya dönük raporlar Grafana'da değil; ClickHouse'un sunucu metrikleri Collector'dan

## Bağlam ve Problem

Yönetici (ADMIN) okuma modelini bugün yalnızca reporting-service'in API'sinden ve backoffice'ten görüyor (ADR-0081,
ADR-0089). Bu arayüzler soruya cevap veriyor: "bu ayın geliri ne?". İşletmenin gidişini bir bakışta göstermiyorlar:
bugünün geliri, onaylanan rezervasyonlar, ödeme sonuçları, huni, okuma modelinin ne kadar geride olduğu.

Grafana yığında zaten var (ADR-0056, ADR-0059, ADR-0063). Girişi Keycloak'la ve yalnızca ADMIN'e açık. `grafana_ro`
kullanıcısı step-14.2'de bu iş için açıldı (ADR-0079). Satır politikalarında kapsamsız: bütün sağlayıcıları görür (ADR-0084).
ADR-0086, ClickHouse'un sunucu metriklerini bu adıma bırakmıştı.

Dört soru var:

1. Panolar hangi araçta?
2. Veri kaynağı ClickHouse'a hangi kimlikle bağlanır ve sağlayıcının raporu da orada mı olur?
3. Pano ve veri kaynağı nerede tanımlanır? compose ve kind aynı tanımı mı kullanır?
4. Okuma modelinin ve ClickHouse'un sağlığı panoya nasıl gelir?

## Karar Etkenleri

* Yeni bir sunucu ya da giriş sistemi kurulmaz. Grafana, Keycloak girişi ve ADMIN kapısı zaten var (ADR-0059).
* Okuma modelinin tek sahibi reporting (ADR-0078). Panolar okur, yazamaz. Kullanıcının sınırları (profil, kota) aşılamaz.
* Sağlayıcı yalnızca kendi satırlarını görür (ADR-0084). Bu kural ClickHouse'ta, satır politikasıyla uygulanır. Panolar onu
  atlatamaz.
* Pano ve veri kaynağı depoda, kod gibi incelenir. compose ve kind aynı dosyaları okur (ADR-0063'teki gibi).
* Prometheus kazıma yapmaz, metrikler OTLP ile gelir (ADR-0062).
* Panonun gerçekten veri döndürdüğü smoke testinde sınanır, yalnızca açıldığı değil.

## Değerlendirilen Seçenekler

* Grafana ve ClickHouse'un resmi eklentisi, `grafana_ro` ile (seçilen).
* Grafana, kullanıcının kimliği ClickHouse'a aktarılarak (Forward OAuth Identity).
* Metabase.
* Apache Superset.
* Panolar yerine backoffice'te ekran.

Soru kullanıcıya sorulmadı, önerilen seçildi (2026-12-24).

## Karar

Seçilen seçenek: "Grafana ve ClickHouse'un resmi eklentisi, `grafana_ro` ile". Gerekçe: yığında zaten olan araç. Giriş ve
ADMIN kapısı hazır. Kullanıcının sınırlarını ClickHouse uygular. Sağlayıcıya dönük rapor reporting'in API'sinde kalır.

### Veri kaynağı

* Eklenti: `grafana-clickhouse-datasource` 4.26.0, Grafana Labs'in resmi eklentisi (Grafana 13.4.0, otel-lgtm 0.44.0).
  * `GF_PLUGINS_PREINSTALL_SYNC` ile kurulur: Grafana açılmadan, eşzamanlı. Veri kaynağının provisioning'i eklentiyi
    hazır bulur.
  * `/data/grafana/plugins`'e iner (kind'da emptyDir). Her açılışta yeniden iner: 41 MB, yerelde ~1 s.
  * Sürüm compose'da ve Helm values'ta (`otel.grafanaPlugins`) aynı.
* Tanım `infra/lgtm/grafana-datasources.yaml`'da, öteki veri kaynaklarının yanında:
  * `uid: clickhouse`, `host: clickhouse`, `port: 8123`, HTTP.
  * `username: grafana_ro`, `defaultDatabase: reporting`, `editable: false`.
  * Parola ortamdan (`${GRAFANA_RO_CLICKHOUSE_PASSWORD}`): compose'da ClickHouse'un varsayılanıyla aynı değişken, kind'da
    `clickhouse-secrets`'ın aynı anahtarı (Terraform, ADR-0086).
* `grafana_ro`'nun sınırları step-14.2'den (ADR-0079, ADR-0085) ve dokunulmadı:
  * `reader` profili: `readonly=1`, sorgu 10 s, 100 milyon satır, 1 GB bellek.
  * Kendi kotası: dakikada 1200 sorgu.
  * Yalnızca `SELECT ON reporting.*`.
* Eklenti `readonly=1` kullanıcıyla sorunsuz çalıştı. Kendi ayarını göndermiyor. Bir sınırı sorguda değiştirmeye kalkan
  panel `READONLY` ile düşer.

### Panolar

`infra/lgtm/grafana/dashboards/yonetim.json` ("Reservation: yönetim (okuma modeli)", uid `reservation-yonetim`). Panoda 14
panel var. Grafana'da düzenlenemez: sorgular depoda.

* **Okuma modeli** (ClickHouse, 7 panel):
  * Bugünkü net gelir para birimine göre (`revenue_daily`).
  * Bugün onaylanan rezervasyon (`funnel_daily`, `uniqExactMerge`).
  * Bugünkü ödemeler sonuca göre (`fact_payment FINAL`).
  * Gelirin tazeliği (`revenue_daily.as_of`; raporların "itibarıyla" anı).
  * Günlük net gelir.
  * Huni: panonun aralığında duruma geçen rezervasyonlar.
  * Kaynak başına son olay (`ingest_watermark`).
* **Eşitleme** (Prometheus, ADR-0087; 3 panel):
  * Yazma gecikmesinin p95'i, 60 ve 300 s eşikleriyle.
  * Kafka geriliği.
  * Mutabakat uyuşmazlığı.
* **ClickHouse sunucusu** (Prometheus; 4 panel):
  * Sorgular / s ve hatalıları.
  * Okuyucuların çarptığı sınırlar / dk, hata kodu başına (`ACCESS_DENIED`, `READONLY`, `QUOTA_EXCEEDED`, `UNKNOWN_SETTING`,
    ...).
  * Sunucunun belleği.
  * En çok parçalı bölüm.

Gün UTC'dir (pano `timezone: utc`), raporlarla aynı.

### Sağlayıcıya dönük raporlar Grafana'da değil

Grafana'nın veri kaynağı tek bir kimlikle bağlanır. Sağlayıcının kapsamı ise kimliğe bağlı bir ayardır (`SQL_provider`,
ADR-0084):

* Kullanıcının kimliğini ClickHouse'a aktarmak (Forward OAuth Identity) eklentide yalnızca ClickHouse Cloud'da ve TLS ile
  var. Kendi kurduğumuz ClickHouse'ta yok.
* Uyarılar ve önbellek oturum açmış kullanıcı olmadan çalışır. Kimlik aktarılsa da onlar paylaşılan kimlikle gider ve satır
  politikasını atlar.
* Pano değişkeniyle kapsam (`SQL_provider = $provider`) kullanıcının elinde: değişkeni değiştiren başkasının satırını görür.

Sağlayıcının raporu reporting'in API'sinde, token'daki sağlayıcıyla (ADR-0081, ADR-0084). Grafana yalnızca ADMIN'e
açık, `grafana_ro` da her sağlayıcıyı görür.

### Tanımlar depoda, compose ve kind aynı dosyalardan

* compose: veri kaynağı dosyası, pano sağlayıcısı (`provisioning/dashboards/reservation.yaml`) ve pano dizini bağlanır
  (değişmedi).
* kind:
  * Veri kaynağı ConfigMap'ine pano sağlayıcısı da girdi (`dashboards-reservation.yaml`).
  * Panolar yeni ConfigMap'te (`lgtm-grafana-dashboards`): her dosya bir anahtar.
  * Terraform `fileset` ile dizindeki bütün panoları verir. `check-charts.sh` her panoya bir `--set-file` yazar (anahtardaki
    nokta `\.`).
  * Panosuz kurulum `fail` ile düşer.
* Pano dizini subPath'siz bağlanır. ConfigMap değişince kubelet dosyaları günceller, sağlayıcı yeniden okur. Pod yeniden
  başlamaz, emptyDir'deki izler ve loglar gitmez. Kind'da 69 s'de göründü.
* `infra/lgtm/validate.sh` (CI'da config işi) panoları jq ile denetler:
  * JSON geçerli mi?
  * uid'ler tekil mi?
  * Panel kimlikleri pano içinde tekil mi?
  * Panellerin ve sorguların veri kaynakları `grafana-datasources.yaml`'da tanımlı mı?

### ClickHouse'un sunucu metrikleri

* ClickHouse metrikleri Prometheus biçiminde 9363'te verir (`config.xml`, `<prometheus>`).
  * Uç kimliksiz; host'a açılmaz.
  * Sayaçlar `metrics`, `events`, `asynchronous_metrics` ve hata kodu başına `errors`.
  * CHI'nin servisine `metrics` portu eklendi.
* Prometheus kazıma yapmaz (ADR-0062). Collector'ın `prometheus/clickhouse` alıcısı 15 s'de bir kazır, OTLP ile iter.
* Uç ~3700 seri verir. Collector `metric_relabel_configs` ile panonun ve uyarıların kullandığı 24'ünü tutar.
* Uyarılar (`infra/lgtm/rules/reservation.yaml`, promtool testleriyle):
  * `ClickHouseDown`: kazıma iki dakika düşerse, kritik.
  * `ClickHouseTooManyParts`: bir bölümde on dakika 1000'den çok parça varsa, uyarı. ClickHouse 1000'de INSERT'i yavaşlatır,
    3000'de reddeder.

### Sonuçlar

* İyi:
  * Yeni sunucu, giriş ya da lisans yok.
  * Yönetici bugünü ve okuma modelinin sağlığını tek panoda görür.
  * Panonun sorguları smoke'ta gerçek şemaya karşı koşar.
* İyi: `grafana_ro` yazamaz ve sınırlarını değiştiremez, ClickHouse uygular:
  * `INSERT` ve `DROP` `ACCESS_DENIED` ile düşer.
  * `system.users` okunamaz.
  * `SETTINGS max_rows_to_read = 0` `READONLY` ile düşer.
* Kötü: Trivy (KSV-0109) veri kaynakları ConfigMap'indeki `password` anahtarını sır sanıyor. Anahtarın adı Grafana'nın
  şemasında sabit, değeri yalnızca `${GRAFANA_RO_CLICKHOUSE_PASSWORD}` başvurusu. `infra/trivy/trivyignore.yaml`'da gerekçeli
  ve süreli istisna var (2027-06-30); istisnasız tarama 1 ile düşüyor, istisnalı 0.
* Kötü: Eklenti açılışta internetten iner. Ağsız bir ortamda kurulmaz ve Trivy'nin imaj taramasına girmez. Prod'da
  eklentiyi imaja koymak gerekir (AWS notu).
* Kötü: `grafana_ro` politikasız bir tabloda hiç satır görmez ve **hata almaz** (ADR-0084'ün
  `users_without_row_policies_can_read_rows=false` seçimi). Panel sessizce sıfır gösterir. Yeni bir tabloda `grafana_ro`'yu
  PERMISSIVE politikaya yazmak unutulursa yalnızca smoke yakalar: akışın rezervasyonu `grafana_ro` ile aranır.
* Kötü: Sağlayıcının kendi panosu yok; raporu API'de ve step-17.5'in arayüzünde.

### AWS'de

* Amazon Managed Grafana: ClickHouse eklentisi yönetilen çalışma alanına kurulur. Veri kaynağı API'yle ya da Terraform'un
  `grafana` sağlayıcısıyla (aynı JSON panolar).
* Parola Secrets Manager'da. ClickHouse Cloud'da `grafana_ro` SQL ile açılır (ADR-0084'ün notu). Bağlantı TLS ile (8443).
* ClickHouse Cloud'da kimlik aktarımı (Forward OAuth Identity) var. Sağlayıcıya Grafana açmak o zaman yeniden
  değerlendirilir; uyarıların paylaşılan kimliği yine kalır.
* Kendi Grafana'mızsa eklenti imaja girer (`grafana-cli plugins install`, sürüm sabit). Açılışta indirilmez.
* ClickHouse'un metrikleri ClickHouse Cloud'un Prometheus uç noktasından ya da aynı Collector alıcısıyla (EKS'te).

### Doğrulama

* Yerel deney (compose'un aynı dosyaları, ClickHouse 26.8 ve reporting'in on bir göçü, otel-lgtm 0.44.0):
  * Eklenti kuruldu, veri kaynağı `readOnly: true`.
  * Panonun ClickHouse panelleri örnek veriyle doldu.
  * Prometheus panelleri hatasız. Hata kodu paneli `rate`'in adı düşürmesi yüzünden ilk hâlinde "same labelset" verdi;
    `label_replace` ile düzeldi.
* Kind (eski kurulum, ClickHouse'suz):
  * Eklenti uid 10001 ile `/data`'ya kuruldu.
  * 7 pano ConfigMap dizininden birer kez yüklendi (`..data` dizini ikinci kopya üretmedi).
  * ConfigMap değişince başlık 69 s'de güncellendi, yeniden başlama 0.
* Collector: ClickHouse'tan 3690 seriden 24'ü Prometheus'ta. Süzgeçsiz 3700.
* `infra/lgtm/validate.sh`: promtool kuralları ve testleri (ClickHouseDown, ClickHouseTooManyParts dahil), 7 pano geçerli.
* `infra/otel/validate.sh` geçerli.
* `check-charts.sh`: kubeconform 147 kaynak.
* `terraform test` 8/8: pano ve "dizindeki bütün panolar" denetimi.
* `config.xml`'in yeni hâliyle ClickHouse testleri: reporting `RowPolicyIT` 38/38, `BookingReportIT` 10/10,
  `ReadModelIngestIT` 8/8; platform `ClickHouseMigratorIT` 15/15.
* smoke (compose ve kind):
  * Yönetim panosu 200.
  * Her ClickHouse paneli hatasız.
  * Akışın rezervasyonu `grafana_ro` ile onaylı.
  * ClickHouse kazınıyor ve 100'den az seri.
* Kır ve gör 10/10 ([step-14.12](../steps/step-14.12.md)).
* Gatling yok: sıcak yolda değişiklik yok.

## Seçeneklerin Artı ve Eksileri

### Grafana ve resmi eklenti, `grafana_ro` ile (seçilen)

* İyi, çünkü Grafana, Keycloak girişi ve ADMIN kapısı yığında; Prometheus panolarıyla aynı yerde.
* İyi, çünkü resmi eklenti HTTP'yle ve `readonly=1` kullanıcıyla çalışıyor, makrolar (`$__fromTime`) var.
* Kötü, çünkü tek kimlik: sağlayıcının kapsamı burada uygulanamaz.

### Grafana, kullanıcının kimliği aktarılarak

* İyi, çünkü sorgu gerçek kullanıcının adıyla gider, satır politikası kişiye göre işler.
* Kötü, çünkü eklentide yalnızca ClickHouse Cloud ve TLS'le var. Uyarılar kimliksiz çalışır.

### Metabase

* İyi, çünkü iş kullanıcısına dönük, sorgu oluşturucusu SQL bilmeyene de uygun.
* Kötü, çünkü OIDC ile giriş (Keycloak) yalnızca ücretli Pro ve Enterprise planlarında.
* Kötü, çünkü yığına yeni bir sunucu ve uygulama veritabanı ekler.

### Apache Superset

* İyi, çünkü açık kaynak, OIDC'yi Flask-AppBuilder'la destekler.
* Kötü, çünkü satır düzeyi güvenliği Superset'in kendi sorgu katmanında, veri kümesine bağlı. Veritabanında değil: SQL Lab'in
  serbest sorgusu ve CVE-2025-48912 gibi açıklar onu atlatabilir. Bizim kuralımız ClickHouse'ta.
* Kötü, çünkü yeni sunucu, Redis ve uygulama veritabanı.

### Backoffice'te ekran

* İyi, çünkü sahip servisin API'si ve "itibarıyla" dili kullanılır (ADR-0089).
* Kötü, çünkü grafik, zaman aralığı ve Prometheus'la yan yana görünüm her ekranda yeniden yazılır; uyarılar ayrı kalır.

## Ek Bilgiler

* [Grafana: ClickHouse veri kaynağının yapılandırması](https://grafana.com/docs/plugins/grafana-clickhouse-datasource/latest/configure/),
  [eklentinin sürümleri](https://grafana.com/grafana/plugins/grafana-clickhouse-datasource/changelog/),
  [Grafana: eklentileri önceden kurmak (`preinstall_sync`)](https://grafana.com/docs/grafana/latest/setup-grafana/configure-grafana/#preinstall_sync),
  [Grafana: provisioning](https://grafana.com/docs/grafana/latest/administration/provisioning/),
  [ClickHouse: Prometheus uç noktası](https://clickhouse.com/docs/operations/server-configuration-parameters/settings#prometheus),
  [OpenTelemetry Collector: prometheus alıcısı](https://github.com/open-telemetry/opentelemetry-collector-contrib/tree/main/receiver/prometheusreceiver),
  [Metabase: OIDC ile giriş (Pro ve Enterprise)](https://www.metabase.com/docs/latest/people-and-groups/authenticating-with-oidc),
  [Superset: güvenlik ve satır düzeyi güvenlik](https://superset.apache.org/docs/security),
  [CVE-2025-48912](https://www.sentinelone.com/vulnerability-database/cve-2025-48912/)
* Araştırma: [Backoffice ve rapor için analitik veritabanı](../research/backoffice-ve-rapor-analitik-veritabani.md)
* İlgili: ADR-0056 (izler ve LGTM), ADR-0059 (Grafana girişi), ADR-0062 (metrikler), ADR-0063 (Grafana veri kaynakları),
  ADR-0078 (okuma modeli), ADR-0079 (ClickHouse kullanıcıları), ADR-0084 (satır politikası), ADR-0085 (sorgu sınırları),
  ADR-0086 (raporlama Kubernetes'te), ADR-0087 (tazelik ve mutabakat), ADR-0089 (backoffice)
