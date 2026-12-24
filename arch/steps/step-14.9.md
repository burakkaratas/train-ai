# step-14.9: okuma modelinin tazeliği ve günlük mutabakat

**Konu:** okuma modeli ne kadar geride ve sahipleriyle tutarlı mı: olay başına yazma gecikmesi, tüketici grubunun
Kafka geriliği, her gün booking ve payment'ın kendi saydığıyla karşılaştırma. Uyuşmazlık metrik, WARN ve alarm.
**ADR:** [ADR-0087](../adr/0087-okuma-modeli-tazelik-ve-mutabakat.md). **Issue:** #32. **Önceki:**
[step-14.13](step-14.13.md). **Sonraki:** [step-14.10](step-14.10.md).

## Bu adımda ne yaptık?

Önce tarama:

* **Var olan:** raporun `asOf`'u ve su seviyesi (ADR-0082), Quartz ve `ScheduledJobs` (ADR-0039; JDBC kümesi
  PostgreSQL'li servislerde), servisler arası istemci ve `SERVICE` rolü (ADR-0026), reporting'in Redis'i (ADR-0085),
  satır politikasının `all` kapsamı (ADR-0084), uyarı kuralları ve promtool (ADR-0062). Hepsi uyarlandı.
* **Eksik olan:** tazeliğin ölçüsü (asOf yalnızca okuyana söyler); tüketici geriliği; sahiplerin günlük toplamı;
  reporting'de zamanlayıcı; kural testleri (`promtool test rules` ilk kez).

**Tazelik:**

```text
Kafka ─► reporting dinleyicisi ─► ChangeIngestService ─► ClickHouse'a yaz ─► su seviyesi
                                                              │ yazıldıysa
                                                              ▼
                       reservation.reporting.ingest.delay{reporting.source}  (şimdi − olayın anı, olay başına)

KafkaConsumerLag (platform, her toplamada): son offset − grubun commit ettiği
                       reservation.kafka.consumer.lag{messaging.consumer.group.name, messaging.destination.name}
```

* Gecikme yalnızca yazılmış olay için; olay yokken nokta yok, gece boşta alarm çalmaz.
* Gerilik, `spring.kafka.consumer.group-id`'si olan her serviste (booking, payment, saga, notification, reporting).
  Kafka'ya ulaşılamazsa nokta yok: "bilinmiyor", sıfır değil.

**Mutabakat:**

```text
03:00 UTC, her kopyada (Quartz, bellekte)
  └─ SET reporting:reconciliation:<dün> <rastgele> NX EX 2 gün ── alamadı ─► atla
       │ aldı
       ├─ booking: GET /api/v1/bookings/daily-totals?day=<dün>  ◄─► booking_current FINAL (created_at günde)
       └─ payment: GET /api/v1/payments/daily-totals?day=<dün>  ◄─► fact_payment, ödemenin son sürümü günde
            durum × para birimi: sayı ve tutar
            uyuşmuyor ─► 1 dk bekle, bir kez daha ─► hâlâ uyuşmuyor: metrik + WARN
```

* Booking'in günü kimlikten: UUIDv7'nin ilk 48 biti milisaniye, gün `[ilk kimlik, ertesi günün ilk kimliği)`.
  Okuma modeli `created_at`'i de kimlikten yazar; iki taraf aynı anı sayar.
* Payment'ın günü son değişiklik: sonuçlanmış ödeme (`PENDING` olaysız), `updated_at` günde. Okuma modelinde
  ödemenin son sürümü (`argMax(..., version)`) ve onun anı. Ertesi gün iade edilen ödeme iki tarafta da o güne düşmez.
* Sahibe ulaşılamazsa kaynak atlanır (`unavailable`), tur düşmez. Redis yoksa kopya atlar: iki kopya çift sayardı.
* ADMIN elle tetikler: `POST /api/v1/reports/reconciliations?day=` (yeniden deneme ve kilit yok).

**Alarmlar** (`infra/lgtm/rules/reservation.yaml`, grup `reporting`; testi `infra/lgtm/rules-tests/reporting.test.yaml`):

| alarm | koşul | önem |
| --- | --- | --- |
| `ReadModelStale` | gecikmenin p95'i beş dakika 60 s üstü | uyarı |
| `ReadModelStaleCritical` | p95 beş dakika 300 s üstü | kritik |
| `ConsumerLagStuck` | gerilik on dakika boyunca 100'ün altına inmedi | uyarı |
| `ReadModelMismatch` | son mutabakatta uyuşmayan grup var | uyarı |

**Dağıtım:** reporting'e booking ve payment'ın adresi (compose, Helm values), kind'da servis istemcisinin gizli anahtarı
(`reporting-service-secrets`). Smoke ödeme sonrası bugünü elle mutabakatla uyuşan bulur, Prometheus'ta gecikme ve
gerilik serisini ve sıfır uyuşmazlığı arar.

Kararlar sorulmadan, önerilen seçeneklerle verildi; dört soru (tazelik, zamanlama, kapsam, uyuşmazlık) önceden
kullanıcıya sorulmuştu, önerilen seçildi.

## Öğrenilecekler

### Su seviyesinin yaşı boşta yalan söyler

`now − max(occurred_at)` tek sayı, ama gece olay gelmezken büyür: "okuma modeli 6 saat geride" der, oysa yazılacak
olay yok. Olay başına yazma gecikmesi bunu yaşamaz: olay yoksa ölçüm de yok. Takılan tüketiciyi (olay var, yazılmıyor)
ise gecikme göremez, çünkü hiçbir şey yazılmaz. Onu Kafka'nın gözünden gerilik söyler. İki ölçü birbirini tamamlar.

### Tüketicinin kendi gerilik metriği takılınca susar

Kafka istemcisinin `records-lag`'i `poll` içinde güncellenir; dinleyici takılırsa `poll` çağrılmaz, metrik son değerinde
donar. `KafkaConsumerLag` yönetim API'sine kendisi sorar (`listConsumerGroupOffsets`, `listOffsets(latest)`). Gözlemlenen
ölçer her toplamada çalışır (15 s'de bir, iki istek), Kafka cevap vermezse 5 s sonra vazgeçer ve nokta yazmaz.

### Mutabakat tanımla başlar

Sayıların uyması için iki tarafın aynı soruyu sorması gerekir: "günün rezervasyonları" açılış anı mı, son değişiklik
mi? Booking'de açılış anı kimlikte (tablo kimliğe göre bölümlü, sorgu tek bölüm okur), okuma modeli de `created_at`'i
kimlikten türetir. Payment'ta son değişiklik `updated_at`, olayın anı da ondan yazılır. Tanım farklı olsaydı her gün
"uyuşmazlık" çıkardı.

### Geçici fark gerçek fark değil

Mutabakat anında yolda olan olay (outbox'ta, Kafka'da) bir taraf sayar, öbürü henüz saymaz. Dün için 03:00'te bu çok
nadir, ama elle tetiklenen bugün için olağan. Bir dakika bekleyip tekrar karşılaştırmak geçiciyi eler; ikincisi de
uyuşmazsa olay kaybolmuştur.

### Bellekteki zamanlayıcı ve dağıtık kilit

reporting'in PostgreSQL'i yok; Quartz'ın JDBC kümesi için veritabanı eklemek bir iş için fazla. Her kopya kendi
belleğinde tetiklenir, Redis'teki `SET NX EX` günü bir kopyaya verir. Kilidin süresi (2 gün) işin süresinden çok uzun:
aynı gün ikinci kez koşmaz, ertesi gün anahtar kendiliğinden silinir.

### Alarm kuralı da test edilir

`promtool test rules` seriyi elle verir (`input_series`), kuralın belli bir anda çalıp çalmadığını sınar. Eşiği 600'e
çekmek testi düşürür (kır ve gör 7): kuralın kendisi değişince test haber verir.

## Kendin dene

```bash
# Sistem
docker compose -f infra/compose.yaml -f infra/compose.apps.yaml up -d --wait

ADMIN=$(curl -s localhost:8180/realms/reservation/protocol/openid-connect/token \
  -d grant_type=password -d client_id=reservation-dev-cli -d username=ada -d password=test | jq -r .access_token)

# Bugünü elle karşılaştır (gateway üzerinden)
curl -s -X POST -H "Authorization: Bearer $ADMIN" "localhost:8080/api/v1/reports/reconciliations?day=$(date -u +%F)" | jq

# Tazelik ve gerilik Prometheus'ta
curl -s localhost:9090/api/v1/query --data-urlencode \
  'query=histogram_quantile(0.95, sum by (le, reporting_source) (rate(reservation_reporting_ingest_delay_seconds_bucket[5m])))' | jq '.data.result'
curl -s localhost:9090/api/v1/query --data-urlencode 'query=reservation_kafka_consumer_lag' | jq '.data.result'

# Takılan tüketici: reporting'i durdur, rezervasyon aç, gerilik büyür
docker compose -f infra/compose.yaml -f infra/compose.apps.yaml stop reporting-service

# Kurallar ve testleri
infra/lgtm/validate.sh

# Testler
(cd platform-starter && ./gradlew test --tests '*ScheduledJobsTest' integrationTest --tests '*KafkaConsumerLagIT')
(cd booking-service && ./gradlew integrationTest --tests '*DailyTotalsIT')
(cd payment-service && ./gradlew integrationTest --tests '*DailyTotalsIT')
(cd reporting-service && ./gradlew test integrationTest)
```

## Kır ve gör

Her deney bir dosyayı değiştirdi, hedef testleri koştu, dosyayı geri aldı. İkisi ilk biçimde bir şey kırmadı ya da
derlenmedi; yeniden yazıldı (1, 9).

1. **Gecikme yazmadan önce ölçülüyor** (satışlarda `advanced` `writer.sales`'ten önce). `ChangeIngestServiceTest`'te 2
   düştü: yazılamayan parti gecikme yazdı, sıra bozuldu. İlk biçim (ölçüm su seviyesinden önce) hiçbir şey kırmadı: su
   seviyesi de yazmadan sonra, ikisinin sırası önemsiz; değişmez "yazılmadıysa ölçüm yok".
2. **Kilit `NX`'siz** (`SET` ve her zaman `true`). `theDayIsLockedOnceAcrossInstances` düştü: ikinci kopya da aldı.
3. **booking'in uç noktası herkese açık** (`isAuthenticated()`). `DailyTotalsIT` düştü: müşteri 200 aldı (beklenen 403).
4. **Okuma modelinin sorgusunda kapsam ayarı yok.** `ReconciliationIT`'te 2 düştü: satır politikasının
   `getSetting('SQL_provider')`'ı ayarsız sorguda hata verdi, 500. Mutabakat okur profilden, kapsam `all` açıkça verilmeli.
5. **Ödemenin son sürümü değil herhangi biri** (`any(outcome)`). `aLostEventRaisesTheMismatchMetric` düştü: payment
   uyuşmadı (yakalanıp iade edilen ödeme yakalanmış sayıldı).
6. **booking'in günü iki gün** (`plusDays(2)`). `dailyTotalsCoverTheUtcDay` ve `DailyTotalsIT` düştü: ertesi günün
   rezervasyonu sayıldı.
7. **`ReadModelStale` eşiği 600.** `promtool test rules` düştü: 12. dakikada beklenen alarm yok.
8. **Kafka'ya ulaşılamayınca sıfır.** `anUnreachableClusterWritesNoPoint` düştü: "bilinmiyor" yerine 0.
9. **Yeniden karşılaştırma yok** (bekler, ilk sonucu döner). `ReconciliationServiceTest`'te 1 düştü: geçici fark
   uyuşmazlık sayıldı (booking 1). İlk biçim bekleme satırını da sildi, derlenmedi (`InterruptedException` atılmıyor).

Taban: değişikliksiz `ReconciliationIT` 5/5, `DailyTotalsIT` 4/4 ve 2/2, `KafkaConsumerLagIT` 3/3,
`ChangeIngestServiceTest` 7/7, `ReconciliationServiceTest` 8/8, kural testi SUCCESS. Sonuç 9/9.

Test yazarken bir hata da çıktı: `ReconciliationIT` ilk koşuda uyuşmazlık buldu. Testin yardımcısı her sürüme rastgele
sağlayıcı veriyordu; tablonun anahtarı `(provider_id, booking_id)`, iki sürüm ayrı satır kaldı ve `FINAL` birleştirmedi.
Sağlayıcı sabitlendi. Mutabakatın bulması gereken türden bir fark: tanım tutarsızsa sayı tutmaz.
