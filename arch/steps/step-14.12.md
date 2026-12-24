# step-14.12: ADMIN panoları Grafana'da

**Konu:** yöneticinin bir bakışta gördüğü pano: bugünün geliri, onaylanan rezervasyonlar, ödemeler, huni, okuma modelinin
ne kadar geride olduğu ve ClickHouse'un sağlığı. Grafana'da, ClickHouse'un resmi eklentisiyle, salt okur `grafana_ro`
kullanıcısıyla. Sağlayıcının raporu Grafana'da değil, reporting'in API'sinde kalır.
**ADR:** [ADR-0090](../adr/0090-admin-panolari-grafana.md). **Issue:** #35. **Önceki:** [step-14.11](step-14.11.md).
**Sonraki:** [step-14.14](step-14.14.md).

## Bu adımda ne yaptık?

Önce tarama:

* **Var olan:**
  * Grafana ve Keycloak girişi, yalnızca ADMIN (ADR-0059).
  * Veri kaynakları dosyası (ADR-0063) ve compose'un pano sağlayıcısı (altı pano).
  * `grafana_ro` kullanıcısı (ADR-0079): `reader` profili, kendi kotası, satır politikalarında kapsamsız (ADR-0084).
  * Okuma modelinin tazelik metrikleri ve uyarıları (ADR-0087).

  Hepsi kullanıldı.
* **Eksik olan:**
  * ClickHouse veri kaynağı ve eklentisi.
  * Okuma modelinin panosu.
  * Kind'da panolar (yalnızca veri kaynakları bağlıydı).
  * ClickHouse'un sunucu metrikleri (ADR-0086 bu adıma bırakmıştı).

```text
Grafana (ADMIN, Keycloak) ──► ClickHouse veri kaynağı (grafana_ro, readonly=1, SELECT ON reporting.*)
     │                              └─► revenue_daily, funnel_daily, fact_payment, booking_current, ingest_watermark
     └──────────────────────► Prometheus ◄── OTLP ── Collector ── kazır ──► ClickHouse :9363 (/metrics, 24 seri süzülür)
                                   ▲
                                   └── servislerin metrikleri (gecikme p95, Kafka geriliği, mutabakat)
```

Yapılanlar:

* **Veri kaynağı**: `infra/lgtm/grafana-datasources.yaml`'a ClickHouse (`uid: clickhouse`, `clickhouse:8123`, HTTP,
  `grafana_ro`, `reporting`). Parola `${GRAFANA_RO_CLICKHOUSE_PASSWORD}`: compose'da ortamdan, kind'da `clickhouse-secrets`'tan.
* **Eklenti**: `GF_PLUGINS_PREINSTALL_SYNC=grafana-clickhouse-datasource@4.26.0`, compose'da ve Helm'de
  (`otel.grafanaPlugins`).
* **Pano**: `infra/lgtm/grafana/dashboards/yonetim.json`, 14 panel:
  * Okuma modeli (ClickHouse, 7 panel).
  * Eşitleme (Prometheus, 3 panel).
  * ClickHouse sunucusu (Prometheus, 4 panel).
* **Kind'da panolar**:
  * ConfigMap `lgtm-grafana-dashboards`, Terraform `fileset` ile dizindeki bütün panolar.
  * Pano sağlayıcısı veri kaynakları ConfigMap'inde.
  * `check-charts.sh` her panoya `--set-file` yazar.
* **ClickHouse'un metrikleri**:
  * `config.xml`'de `<prometheus>` (9363), CHI servisinde `metrics` portu.
  * Collector'da `prometheus/clickhouse` alıcısı ve süzgeç.
  * İki uyarı, promtool testleriyle: `ClickHouseDown`, `ClickHouseTooManyParts`.
* **Denetim**: `infra/lgtm/validate.sh` panoları jq ile denetler:
  * JSON geçerli mi?
  * uid'ler tekil mi?
  * Panel kimlikleri tekil mi?
  * Veri kaynakları tanımlı mı?
* **Smoke**:
  * Grafana'nın API'si: pano 200, her ClickHouse panelinin sorgusu hatasız, akışın rezervasyonu `grafana_ro` ile onaylı.
  * Prometheus: ClickHouse kazınıyor, seri sayısı 100'ün altında.
  * Kind'da 3000 için port-forward.

## Öğrenilecekler

### Neden tek kimlik?

Grafana'nın veri kaynağı ClickHouse'a tek kullanıcıyla bağlanır. Sağlayıcının kapsamı (`SQL_provider`) kimliğe bağlı bir
ayar. Bunu kullanıcıya göre değiştirmenin üç yolu da kapalı:

* Kimlik aktarımı yalnızca ClickHouse Cloud'da.
* Uyarılar kimliksiz çalışır.
* Pano değişkenini kullanıcı kendisi değiştirir.

Bu yüzden Grafana yalnızca ADMIN'e açık, `grafana_ro` da her şeyi görür. Sağlayıcı raporunu token'ındaki sağlayıcıyla
API'den alır.

### `readonly=1` ve eklenti

`readonly=1` kullanıcı ayar değiştiremez. Bazı istemciler her sorguya kendi ayarlarını ekler ve bu kullanıcıyla çalışmaz.
4.26 eklemiyor: panolar sorunsuz. Bir panel sınırı aşmaya kalkarsa ClickHouse durdurur:
`SETTINGS max_rows_to_read = 0` `READONLY` ile düşer.

### Sessiz sıfır

Politikası olan bir tabloda politikası olmayan kullanıcı hiç satır görmez ve hata almaz (ADR-0084). Grafana'nın paneli
"0" gösterir. Yeni bir tablo eklenip `grafana_ro` PERMISSIVE politikaya yazılmazsa pano yanlış ama hatasız olur. Smoke bu
yüzden "açıldı mı?" ile yetinmez: akışın rezervasyonunu `grafana_ro` ile arar (kır ve gör 1).

### Kazıma yok, Collector var

Prometheus kazıma yapmaz (ADR-0062). ClickHouse'un metrikleri ise yalnızca kazınarak alınır. Kazımayı Collector yapar ve
OTLP ile iter. Uç ~3700 seri verir; Collector `metric_relabel_configs` ile panonun kullandığı 24'ünü tutar. Sayaçlar
Prometheus'a `_total` ekiyle gelir (`ClickHouseProfileEvents_SelectQuery_total`).

### `rate` metrik adını düşürür

Her hata kodu ayrı bir metrik (`ClickHouseErrorMetric_ACCESS_DENIED_total`, ...). `sum by (__name__) (rate(...))` hata
verir: `rate` adı düşürür, bütün seriler aynı etiketlerle kalır ("vector cannot contain metrics with the same labelset").
Çözüm: adı önce bir etikete çevirmek, sonra alt sorguyla oranlamak:

```promql
sum by (code) (rate(label_replace({job="clickhouse", __name__=~"ClickHouseErrorMetric_.+_total"},
  "code", "$1", "__name__", "ClickHouseErrorMetric_(.+)_total")[$__rate_interval:])) * 60
```

### ConfigMap ve subPath

subPath ile bağlanan dosya ConfigMap değişince güncellenmez. Dizin olarak bağlanan güncellenir: kubelet `..data`
bağlantısını yeni sürüme çevirir. Pano dizini bu yüzden subPath'siz bağlandı: yeni pano pod yeniden başlamadan 69 s'de
geldi. Grafana gizli dizinleri (`..2026_...`) atlıyor, panolar iki kez yüklenmedi.

## Kendin dene

```bash
# Sistem
docker compose -f infra/compose.yaml -f infra/compose.apps.yaml up -d --wait
infra/smoke/smoke.sh   # bir rezervasyon ve ödeme üretir

# Tarayıcıda: http://localhost:3000 → Keycloak'ta ada / test → Reservation → "Reservation: yönetim (okuma modeli)"

# API'den (yerel yönetici admin / admin)
curl -s -u admin:admin localhost:3000/api/dashboards/uid/reservation-yonetim | jq '.dashboard.panels | length'
curl -s -u admin:admin -H 'Content-Type: application/json' localhost:3000/api/ds/query -d '{
  "from": "now-1d", "to": "now",
  "queries": [{"refId": "A", "datasource": {"uid": "clickhouse"}, "editorType": "sql", "format": 1,
               "rawSql": "SELECT status, count() FROM booking_current FINAL GROUP BY status"}]}' \
  | jq '.results.A.frames[0].data.values'

# grafana_ro yazamaz, sınırını değiştiremez
curl -s -u admin:admin -H 'Content-Type: application/json' localhost:3000/api/ds/query -d '{
  "queries": [{"refId": "A", "datasource": {"uid": "clickhouse"}, "editorType": "sql", "format": 1,
               "rawSql": "SELECT count() FROM fact_payment SETTINGS max_rows_to_read = 0"}]}' | jq -r '.results.A.error'

# ClickHouse'un metrikleri Prometheus'ta (yalnızca süzülenler)
curl -s -G localhost:9090/api/v1/query --data-urlencode 'query=count({job="clickhouse"})' | jq -r '.data.result[0].value[1]'

# Denetimler
infra/lgtm/validate.sh && infra/otel/validate.sh
infra/helm/build-dependencies.sh && infra/k8s/check-charts.sh
(cd infra/terraform/kind && terraform test)
```

## Kır ve gör

Her deney bir şeyi bozdu, denetimi koştu, geri aldı. ClickHouse ve Grafana deneyleri compose'un aynı dosyalarıyla açılmış
kapsayıcılarda (ClickHouse 26.8, reporting'in on bir göçü, otel-lgtm 0.44.0) yapıldı. Hepsi kırdı ya da reddetti.

1. **`grafana_ro` PERMISSIVE politikadan çıkarıldı** (`booking_current_readers`). Sorgu hatasız döndü, sayı 0. Panonun
   açıldığını ve panellerin hatasız olduğunu sınayan iki kontrol geçti. Rezervasyonu arayan kontrol düştü: "Grafana'nın
   ClickHouse veri kaynağında onaylı görünmüyor".
2. **`grafana_ro`'ya RESTRICTIVE kapsam** (`SQL_provider`'a bağlı). Panel `UNKNOWN_SETTING` ile düştü: Grafana bu ayarı
   göndermez, kapsam kimliğe bağlanamaz.
3. **Yanlış parola.** Sorgu `AUTHENTICATION_FAILED` (516).
4. **Parola ortamı yok** (`GRAFANA_RO_CLICKHOUSE_PASSWORD` verilmedi). Aynı: `AUTHENTICATION_FAILED`. Grafana boş değeri
   gönderir.
5. **Eklenti kurulmadı** (`GF_PLUGINS_PREINSTALL_SYNC` yok). Sorgu 404, pano yine 200: yalnızca açıldığını sınayan bir smoke
   geçerdi.
6. **Panelde yanlış veri kaynağı uid'i** (`clickhose`). `validate.sh` düştü: "veri kaynağı tanımsız: clickhose".
7. **Helm'de panosuz kurulum.** `helm template` `otel.grafanaDashboards gerekli` ile düştü.
8. **Terraform yalnızca `y*.json`'u veriyor.** `terraform test` düştü: "bütün panolar kind'a gitmeli".
9. **Collector'ın süzgeci kalktı.** Smoke düştü: "ClickHouse'tan 3700 seri geldi".
10. **`grafana_ro` ile yazma ve ayar.** Hepsi reddedildi:
    * `INSERT` ve `DROP TABLE`: `ACCESS_DENIED` (497).
    * `SELECT ... FROM system.users`: `ACCESS_DENIED`.
    * `SETTINGS max_rows_to_read = 0`: `READONLY` (164).

Taban: değişikliksiz smoke'un Grafana bölümü ve ClickHouse kontrolü geçti, `validate.sh`, `terraform test` 8/8,
`check-charts.sh` geçti. Sonuç 10/10.

Pano yazılırken bir şey de çıktı: hata kodu paneli ilk hâlinde (`sum by (__name__) (rate(...))`) "same labelset" verdi;
`label_replace` ve alt sorguyla düzeldi (yukarıda).
