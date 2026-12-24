# step-14.10: denetim kaydı

**Konu:** sağlayıcının ve yöneticinin değiştirici işlemleri kalıcı bir kayıt bırakır: kim, ne zaman, neye, neyi neye
çevirdi; kural reddettiyse neden. Kayıt iş işlemiyle aynı transaction'da, servisin kendi tablosunda, yalnızca eklenir.
**ADR:** [ADR-0088](../adr/0088-denetim-kaydi.md). **Issue:** #33. **Önceki:** [step-14.9](step-14.9.md).
**Sonraki:** [step-14.11](step-14.11.md).

## Bu adımda ne yaptık?

Önce tarama:

* **Var olan:** use case'te işlem sınırı (ADR-0024), `@Transactional`'ı saran eşzamanlılık çevirisi (ADR-0053; aynı
  advisor kalıbı), platformun göçleri ve `afterMigrate`'teki `REVOKE` (ADR-0023, ADR-0026), `AuthenticatedUser`,
  `EventOutcome` (ADR-0060), `ScopedValue` (`RequestScope`, step-06.8), güvenlik logu (`SecurityEventLogger`). Hepsi
  kullanıldı.
* **Eksik olan:** kaydın kendisi; reddedilen denemeyi işten ayrı yazan yol; yeni komutun kaydı unutmasını yakalayan
  kural.

```text
EventController.publish ── @PreAuthorize (rol; reddi güvenlik logunda)
        │
        ▼
ConcurrencyTranslation (LOWEST-100) ─► AuditInterceptor (LOWEST-50) ─► TransactionInterceptor (LOWEST) ─► EventService
                                            │ transaction'ı açar,              katılır
                                            │ use case'in @Transactional tanımıyla
                                            │
              başarı ──► success satırı aynı transaction'a ──► commit (iş + kayıt birlikte)
              kural reddi (BusinessException, ValidationException, sürüm) ──► rollback ──► failure satırı REQUIRES_NEW
              teknik hata ──► rollback, kayıt yok
```

* **Platform** (`com.reservation.platform.audit`): `@Audited(action, target)`, `@NotAudited("gerekçe")`, `AuditTrail`
  (`target`, `changed`; çağrı boyunca bir `ScopedValue`), `AuditInterceptor`, `AuditLog` (JDBC), otomatik yapılandırma
  (şeması olan her serviste).
* **Tablo** (`V5__create_audit_event.sql`, platformun göçü, beş servisin şemasında): aktör, roller, eylem, hedef, sonuç,
  hata kodu, önce/sonra (`jsonb`), iz kimliği. Uygulamanın rolünden `UPDATE`, `DELETE`, `TRUNCATE` geri alındı; sahip
  tetikleyiciye takılır.
* **inventory:** `EventCommands`'ın dört komutu ve `ResourceCommands.define` `@Audited`; `EventService.update` hedefi ilk
  iş olarak, önce/sonrayı yazımdan sonra söyler (`EventAudit`: ad, durum, başlangıç, bitiş, sürüm).
* **Yönetici API'si** (her veritabanlı servis): `ErrorMessageAdministration.put` ve `delete` `@Audited`, önce/sonra mesajın
  kendisi.
* **Kural** (`MUTATING_ENDPOINTS_ARE_AUDITED`): sağlayıcı ya da yönetici rolüyle değiştirici eşleme ya `@Audited` bir
  use case'e bağlı ya `@NotAudited`. reporting'in elle mutabakatı `@NotAudited` (okur, yazmaz).

## Öğrenilecekler

### Kayıt işin içinde, reddi dışında

Kaydı iş işlemiyle aynı transaction'a koymak iki şeyi birden verir: işi geri alınan bir kayıt kalmaz, kaydı yazılamayan
bir iş de commit edilmez (`whenTheRecordCannotBeWrittenTheCommandIsRolledBack`). Reddedilen deneme ise tam tersini ister:
iş geri alınırken kayıt kalmalı. O yüzden `failure` satırı geri almadan sonra, yeni bir transaction'da
(`REQUIRES_NEW`). Aynı transaction'da yazılsaydı geri almayla birlikte silinirdi (kır ve gör 8).

### İşlem sınırını kim açar?

Use case'in `@Transactional`'ı işlem sınırıdır (ADR-0024). Denetim katmanı onun dışında, transaction'ı kendisi açar ama
use case'in tanımıyla (`AnnotationTransactionAttributeSource`): yalnızca salt okunur bir sorguyu denetleseydik
`readOnly` da gelirdi. Spring'in transaction katmanı mevcut transaction'a katılır, commit etmez. Bedeli: commit artık
denetim katmanında, JPA'nın commit'te çıkan sürüm hatası da. Eşzamanlılık çevirisi (ADR-0053) `@Transactional` olmayan
yönetici use case'ini sarmadığı için çeviri katmanda da yapılır.

### Advisor sırası

Aynı metodu üç advisor sarar; sırayı `Ordered` belirler, küçük olan dışta. Eşzamanlılık çevirisi `LOWEST - 100`, denetim
`LOWEST - 50`, Spring'in transaction katmanı `LOWEST`. Denetim transaction katmanının içinde olsaydı başarı satırını
yazabilirdi ama reddi göremezdi: transaction katmanı geri almayı bitirmeden hata ona ulaşmazdı.

### ScopedValue: çağrının kapsamında bir değer

Hedefin kimliği ve önce/sonra use case'in içinde belli olur, ama kaydı dıştaki katman yazar. Arada bir taşıyıcı gerekir.
`ScopedValue.where(CURRENT, entry).call(...)` (JEP 506, Java 25'te kalıcı) değeri yalnızca o çağrı boyunca bağlar;
çağrı bitince değer yoktur. `ThreadLocal`'daki gibi `finally`'de temizlemek ya da havuzdaki bir thread'de önceki isteğin
değerini görmek yok. Kapsam dışındaki çağrı (birim testi, Kafka dinleyicisi) hiçbir şey yapmaz: use case testleri
değişmedi.

### Yalnızca ekleme iki kat

`REVOKE` uygulamanın rolünü durdurur; şemanın sahibini durdurmaz (sahip her şeyi yapabilir). Satır ve ifade
tetikleyicisi sahibi de durdurur: yanlış bir göç ya da elle SQL kaydı bozamaz. İkisi ayrı deneyle kırıldı (6, 7). Sahip
tetikleyiciyi kapatabilir, ama bunu bir göçte, görünür biçimde yapar.

### Rol reddi neden denetimde değil?

`@PreAuthorize` controller'da, use case'e varmadan çalışır. Müşterinin bir sağlayıcı komutunu denemesi hedefe
dokunmadı; güvenlik logunda (`authz_fail`) zaten var. Denetim, kapıdan geçenin ne yaptığını ve kuralın neyi reddettiğini
tutar: başkasının etkinliğini iptal etmeye çalışan sağlayıcı (403 `INV-BUS-0004`) kayıtta.

## Kendin dene

```bash
# Sistem
docker compose -f infra/compose.yaml -f infra/compose.apps.yaml up -d --wait

TOKEN() { curl -s localhost:8180/realms/reservation/protocol/openid-connect/token \
  -d grant_type=password -d client_id=reservation-dev-cli -d username=$1 -d password=test | jq -r .access_token; }
ORHAN=$(TOKEN orhan); ZEYNEP=$(TOKEN zeynep)

# orhan bir taslak açar (kaynağın kimliği: GET /api/v1/resources), zeynep yayınlamayı dener (404), orhan yayınlar
EVENT=...   # POST /api/v1/events yanıtının id'si
curl -s -o /dev/null -w '%{http_code}\n' -X POST -H "Authorization: Bearer $ZEYNEP" localhost:8080/api/v1/events/$EVENT/publish
curl -s -o /dev/null -w '%{http_code}\n' -X POST -H "Authorization: Bearer $ORHAN" localhost:8080/api/v1/events/$EVENT/publish

# Kayıt
docker compose -f infra/compose.yaml exec postgres psql -U inventory -d reservation -c \
  "select occurred_at, actor_name, action, outcome, error_code, before_state->>'status' as before, after_state->>'status' as after
   from inventory.audit_event where target_id = '$EVENT' order by id"

# Silmeyi dene: permission denied
docker compose -f infra/compose.yaml exec postgres psql -U inventory -d reservation -c "delete from inventory.audit_event"

# Testler
(cd platform-starter && ./gradlew integrationTest --tests '*AuditTrailIT' architectureTest)
(cd inventory-service && ./gradlew integrationTest --tests '*AuditTrailIT' --tests '*ErrorMessageOverrideIT' architectureTest)
```

## Kır ve gör

Her deney bir dosyayı değiştirdi, hedef testleri koştu, dosyayı geri aldı. Hepsi ilk biçimde kırdı.

1. **`EventCommands.publish`'ten `@Audited` kalktı.** inventory `architectureTest` düştü:
   `EventController.publish ... değiştiriyor ama @Audited bir use case çağırmıyor`.
2. **reporting'in elle mutabakatından `@NotAudited` kalktı.** reporting `architectureTest` düştü: aynı kural.
3. **Başarı satırı commit'ten sonra.** `whenTheRecordCannotBeWrittenTheCommandIsRolledBack` düştü: kayıt yazılamadı ama
   iş commit edilmişti (`[6]`).
4. **Her hata reddedilen deneme sayıldı** (`default -> "UNKNOWN"`). `aTechnicalFailureLeavesNoRecord` düştü: teknik hata
   `failure` satırı bıraktı.
5. **Servis hesabı da kaydedildi.** `serviceAccountsAndCallsWithoutAUserAreNotRecorded` düştü: `SERVICE` rolüyle satır.
6. **Göçte `REVOKE` yok.** `recordsCannotBeChangedOrRemoved` düştü: uygulamanın `UPDATE`'i "permission denied" yerine
   tetikleyiciye takıldı; yetkisi vardı.
7. **Satır tetikleyicisi yok.** Aynı test düştü: sahibin `UPDATE`'i geçti.
8. **`failure` satırı aynı transaction'da, geri almadan önce** (`REQUIRES_NEW` yok). `AuditTrailIT`'te 2 düştü: reddedilen
   denemelerin ve eşzamanlı değişikliğin kaydı geri almayla silindi.
9. **`EventService.update` hedefi söylemiyor.** inventory `AuditTrailIT` 2/2 düştü: yayınlama ve reddedilen denemeler
   hedefsiz yazıldı, etkinliğin geçmişinde görünmedi.

Taban: değişikliksiz platform `AuditTrailIT` 9/9, inventory `AuditTrailIT` 2/2, `ErrorMessageOverrideIT` 5/5,
`architectureTest` yeşil. Sonuç 9/9.

Test yazarken bir şey de çıktı: platform göçlerinin geçmişini sayan ortak test (`platformMigrationsHaveTheirOwnHistory`)
yeni göçle düştü (0...5). Beklenen liste güncellendi; test bunun için var.

Tam build bir şey daha yakaladı: platformun `AccessLogIT` ve `StructuredLoggingIT`'i logda `trace.id` bulamadı. Yeni
Spring'siz test (`AuditTrailIT`) iz kimliğini satıra yazdığını sınamak için `Span.wrap(...).makeCurrent()` çağırıyor; aynı
JVM'de önce koşunca OpenTelemetry'nin bağlam saklayıcısı platformunki (`TraceMdcContextStorage`) takılmadan kuruldu, sonraki
Spring testlerinin loglarına iz kimliği taşınmadı. step-10'daki `OutboxRelayIT` ile aynı tuzak, aynı çare: test
`@BeforeAll`'da `TraceMdcContextStorageInstaller.install()` çağırır.
