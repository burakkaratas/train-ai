---
status: "accepted"
date: 2026-12-24
decision-makers: [proje ekibi]
---

# Denetim kaydı: use case'i saran platform katmanı, iş işlemiyle aynı transaction'da servisin yalnızca eklenen tablosu; reddedilen deneme ayrı transaction'da failure; önce/sonra ScopedValue ile; ArchUnit zorunlu kılar

## Bağlam ve Problem

Sağlayıcı etkinlik açıyor, yayınlıyor, erteliyor, iptal ediyor; yönetici hata mesajlarını değiştiriyor. Bunları kimin,
ne zaman, hangi hedefe, neyi neye çevirerek yaptığı yalnızca loglarda var. Log denetim kaydı değil (ADR-0060): seviyesi
kapatılabilir, saklama süresi kısa, kaybı işi durdurmaz. Loglama araştırmasının (step-06) tablosu denetim kaydını ayrı bir tür
sayıyor: "aktör, eylem, hedef, önce/sonra, gerekçe; servisin veritabanında, iş işlemiyle aynı transaction'da; yıllar;
log seviyesine ya da logger ayarına asla bağlı değil".

Dört soru var: kayıt nerede yakalanır, nereye yazılır ve neden silinemez, reddedilen deneme ne olur, yeni bir
sağlayıcı komutu kaydı nasıl unutmaz.

## Karar Etkenleri

* İşle kayıt birlikte: iş commit edilirse kayıt da var, geri alınırsa ikisi de yok; kayıt yazılamazsa iş de olmaz.
* Reddedilen deneme kalır (`failure`): kim, neyi denedi, kural neden reddetti.
* Yalnızca ekleme: uygulama kaydı değiştiremez ve silemez; yanlış bir göç ya da elle SQL de.
* İşlem sınırı use case'te kalır (ADR-0024); controller transaction açmaz.
* Use case kodu küçük kalır: hedefin kimliği ve önce/sonra hâli dışında denetimi bilmez.
* Unutulmaz: yeni bir sağlayıcı ya da yönetici komutu kaydı bırakmıyorsa build kırılır.
* Platformda: veritabanı olan her servis aynı tabloyu ve katmanı alır.

## Değerlendirilen Seçenekler

Yakalama:

* Use case'in metodunda anotasyon (`@Audited`), platformun advisor'ı transaction'ı açar (seçilen)
* Controller'da (`HandlerInterceptor` ya da filtre)
* Her use case'te açık çağrı (`auditLog.record(...)`)
* Veritabanında (tetikleyici ya da Hibernate Envers)

Saklama: servisin kendi şemasında tablo, REVOKE + tetikleyici (seçilen); log akışı; merkezi depo (outbox ile).

Önce/sonra: `ScopedValue` (seçilen); `ThreadLocal`; use case'in dönüş değeri.

Soru kullanıcıya sorulmadı, önerilen seçildi (2026-12-24).

## Karar

### Yakalama

* **Anotasyon** (`com.reservation.platform.audit.Audited`): `action` (`<hedef>.<fiil>`: `event.publish`) ve `target`
  (`event`). Giriş portunun metoduna yazılır (`EventCommands`, `ResourceCommands`); uygulayan sınıf onu arayüzden alır.
  Platformun yönetici API'sinde portu olmayan use case'in kendisine (`ErrorMessageAdministration`, `final` kalktı:
  CGLIB alt sınıfla sarar).
* **Katman** (`AuditInterceptor`, `ReservationAuditAutoConfiguration`): `DefaultPointcutAdvisor`, altyapı rolünde (eşzamanlılık
  çevirisi gibi, ADR-0053), sırası `LOWEST_PRECEDENCE - 50`: eşzamanlılık çevirisi dışta, Spring'in transaction katmanı
  içte. Transaction'ı katman açar, use case'in kendi tanımıyla (`AnnotationTransactionAttributeSource`, `@Transactional`'ın
  öznitelikleri); use case'in transaction katmanı ona katılır. İşlem sınırı yine use case.
* **Sıra:** use case çalışır, `success` satırı aynı transaction'a eklenir, commit. Kural reddederse (`BusinessException`,
  `ValidationException`, `ConcurrencyFailureException`) geri alınır, `failure` satırı yeni transaction'da
  (`REQUIRES_NEW`); yazılamazsa ERROR logu, asıl hata yine çağırana. Commit'te çıkan sürüm hatası da `failure`, çeviri
  (`PLT-BUS-0003`, 409) burada da: transaction'ı bu katman açtığı için commit de burada. Teknik hata (`SystemException`,
  veritabanı, programlama hatası): geri alınır, kayıt yok; iş olmadı, izi log ve trace'te.
* **Aktör:** güvenlik bağlamındaki JWT'nin kullanıcısı (`AuthenticatedUser.from`). Servis hesabı (`SERVICE`) ve
  kullanıcısız çağrı (zamanlanmış iş, Kafka dinleyicisi) kaydedilmez, use case olduğu gibi çalışır.
* **Rol reddi denetimde değil:** `@PreAuthorize` controller'da, bu katmandan önce. Rolü olmayanın denemesi güvenlik
  logunda (`SecurityEventLogger`, `authz_fail`); kapıdan geçemeyen hedefe dokunmadı. Gövdenin doğrulaması (`@Valid`, 400)
  da use case'e varmadan.
* **Önce/sonra ve hedef** (`AuditTrail`): `AuditTrail.target(id)` (use case ilk iş olarak; reddedilen denemede de görünür)
  ve `AuditTrail.changed(before, after)` (yazımdan sonra). Değerler çağrı boyunca bir `ScopedValue`'da (JEP 506); kapsam
  dışında çağrı hiçbir şey yapmaz (birim testi, dinleyici). Önce ve sonra JSON'a yazılan küçük kayıtlar (`EventAudit`:
  ad, durum, başlangıç, bitiş, sürüm; `ResourceAudit`; mesaj), domain nesnesinin tamamı değil.

### Saklama

* **Tablo** (`V5__create_audit_event.sql`, platformun göçü, her servisin şemasında): `occurred_at` (transaction'ın anı),
  `actor_id`, `actor_name`, `actor_roles` (sıralı, virgülle), `action`, `target_type`, `target_id`, `outcome`
  (`success`/`failure`, ADR-0060'ın kelimeleri), `error_code` (yalnızca `failure`), `before_state`/`after_state`
  (`jsonb`, yalnızca `success`), `trace_id`. İki kısıt bu kuralları tabloda da tutar. İndeksler hedefin geçmişi ve
  kullanıcının yaptıkları için.
* **Yalnızca ekleme:** varsayılan yetkiler uygulamaya `UPDATE` ve `DELETE` de verir; göç onları ve `TRUNCATE`'i geri
  alır. Şemanın sahibi satır başına ve ifade başına tetikleyiciye takılır (`audit_event is append-only`). Saklama yıllar:
  temizlik işi yok; gerekirse tetikleyiciyi bilerek kapatan bir göçle.
* **Kapsam:** inventory'nin beş sağlayıcı komutu (`resource.define`, `event.create|publish|reschedule|cancel`), her
  veritabanlı servisin yönetici API'si (`error-message.put|delete`). Müşterinin işlemi kendi kaydında (rezervasyon,
  ödeme); servisin çağrısı makinenin.

### Zorunluluk

* `MUTATING_ENDPOINTS_ARE_AUDITED` (ArchUnit, `ReservationArchitectureRules`): `@RestController`'da `POST`/`PUT`/`PATCH`/
  `DELETE` eşlemesi, `@PreAuthorize`'ında `'PROVIDER'` ya da `'ADMIN'` geçiyorsa ya kendisi `@Audited`, ya `@Audited` bir
  metodu çağırıyor (çağrının hedefi, arayüzün metodu dahil), ya `@NotAudited("gerekçe")`. Tek istisna reporting'in elle
  mutabakatı: okur ve karşılaştırır, hiçbir şey yazmaz (ADR-0087). Platformun kendi mimari testinde de.

### Kapsam dışı

* Gerekçe alanı ("neden"): istemcinin göndereceği bir alan, backoffice'le birlikte (step-14.11). Kaydı okuyan API ve
  zaman çizelgesi de orada. Merkezi, değiştirilemez depoya aktarım (outbox ile, araştırmanın "sonra"sı): ihtiyaç doğunca.

### AWS'de

* Tablo RDS'te aynı göçle. Uzun saklama için S3 Object Lock (compliance modu) ya da CloudTrail Lake'e aktarım; aktarım
  outbox'tan, servisin kaydı kaynak kalır.

### Doğrulama

* platform `AuditTrailIT` 9/9 (gerçek PostgreSQL, Spring bağlamı yok; platformun advisor'ı ve Spring'in transaction
  katmanı servisteki sırayla): başarı aynı transaction'da önce/sonrayla, kural ve girdi reddi `failure`, teknik hata
  kayıtsız, eşzamanlı değişiklik çevrilip kaydedilir, kayıt yazılamazsa iş geri alınır, servis hesabı ve kullanıcısız
  çağrı kaydedilmez, anotasyonsuz metot sarılmaz, iz kimliği satırda, uygulama ve sahip satırı değiştiremez ve silemez.
* inventory `AuditTrailIT` 2/2 (Keycloak'un gerçek kullanıcıları, JPA): tanımlama, oluşturma, yayınlama `success`
  (`DRAFT>PUBLISHED`); başkasının taslağı (404 `INV-BUS-0001`) ve etkinliği (403 `INV-BUS-0004`) `failure`; müşterinin
  denemesi kayıtsız.
* Beş servisin `ErrorMessageOverrideIT`'i (`AbstractErrorMessageOverrideIT`): değişiklik ve silme önce/sonrayla, iki
  reddedilen deneme (`PLT-VAL-0009`, `PLT-BUS-0001`), rolü olmayanın denemesi kayıtsız; platform göç geçmişi 0...5.
  Paket içi metotlu sınıfı CGLIB'in sardığı da burada görüldü.
* Kır ve gör 9/9 ([step-14.10](../steps/step-14.10.md)).
* Tam build'in bulduğu: Spring'siz `AuditTrailIT` bağlamı (`makeCurrent`) erken açınca aynı JVM'deki logların
  `trace.id`'si kayboldu; test platformun bağlam saklayıcısını önce takar (step-10'daki tuzak).
* Gatling yok: müşterinin sıcak yolunda değişiklik yok; sağlayıcı komutu başına bir `INSERT`.

## Seçeneklerin Artı ve Eksileri

### Use case'te anotasyon, platformun katmanı (seçilen)

* İyi, çünkü işlem sınırı use case'te kalır; kayıt iş işlemiyle aynı transaction'da, reddedilen deneme ayrı.
* İyi, çünkü use case denetimi iki satırla bilir (hedef, önce/sonra); geri kalanı platformda, her serviste aynı.
* İyi, çünkü giriş portundaki anotasyon "bu use case denetlenir"i sözleşmeye yazar; ArchUnit onu controller'dan izler.
* Kötü, çünkü transaction'ı katman açar: use case'in `@Transactional`'ı katılımcı olur, commit ve sürüm hatasının
  çevirisi katmana geçer (yinelenen bir çeviri, ADR-0053).
* Kötü, çünkü rol reddi kayda girmez (güvenlik logunda).

### Controller'da

* İyi, çünkü rol reddini de görür; HTTP bilgisi (yol, yöntem) elde.
* Kötü, çünkü transaction'ı controller açmalı (ADR-0024'e aykırı) ya da kayıt iş işleminin dışında kalır.

### Her use case'te açık çağrı

* İyi, çünkü sihir yok, okunur.
* Kötü, çünkü reddedilen denemenin ayrı transaction'ı, aktör ve iz her use case'te tekrar; unutmak kolay.

### Veritabanında (tetikleyici, Envers)

* İyi, çünkü uygulamayı atlayan değişikliği de görür.
* Kötü, çünkü aktörü bilmez (bağlantının rolü uygulamanınki), reddedilen denemeyi görmez; JDBC yazan servisi Envers görmez.

### Log akışı

* İyi, çünkü altyapı hazır (ADR-0060).
* Kötü, çünkü seviyeye ve logger ayarına bağlı, saklama kısa, kaybı işi durdurmaz (Karar Etkenleri).

### Merkezi depo (outbox ile)

* İyi, çünkü tek yerden sorgu, uzun saklama, servisin veritabanından bağımsız.
* Kötü, çünkü bugün okuyan yok; outbox ve tüketici yükü. Servisin kaydı kaynak kalır, aktarım sonra eklenebilir.

### ScopedValue (seçilen)

* İyi, çünkü değer yalnızca çağrının kapsamında; temizlemeyi unutmak, havuzdaki thread'de önceki isteği görmek yok.
* Kötü, çünkü kapsam dışında (yeni bir thread) değer yok; use case içinde iş başka thread'e geçerse iz kaybolur.

### ThreadLocal

* İyi, çünkü her Java sürümünde.
* Kötü, çünkü `finally`'de temizlenmezse sızar; sanal thread'lerde de aynı risk.

### Use case'in dönüş değeri

* İyi, çünkü açık.
* Kötü, çünkü port imzası denetim için değişir; `void` komut (silme) önceyi dönemez.

## Ek Bilgiler

* [OWASP Logging Cheat Sheet: audit trail](https://cheatsheetseries.owasp.org/cheatsheets/Logging_Cheat_Sheet.html),
  [JEP 506: Scoped Values](https://openjdk.org/jeps/506),
  [Spring AOP: advisor ordering](https://docs.spring.io/spring-framework/reference/core/aop/ataspectj/advice.html#aop-ataspectj-advice-ordering),
  [PostgreSQL: CREATE TRIGGER](https://www.postgresql.org/docs/current/sql-createtrigger.html),
  [Elastic Common Schema: event.outcome](https://www.elastic.co/docs/reference/ecs/ecs-event#field-event-outcome)
* Araştırma: [Loglama yığını ve standartları](../research/loglama-yigini-ve-standartlari.md)
* İlgili: ADR-0014 (rol ve sahiplik), ADR-0023 (şema ve roller), ADR-0024 (işlem sınırı), ADR-0026 (hata mesajı
  yönetimi), ADR-0053 (eşzamanlılık çevirisi), ADR-0060 (loglama), ADR-0075 (outbox)

* **Güncelleme (2026-12-24, [ADR-0089](0089-backoffice-vaadin.md)):** kaydı okuyan API geldi: `GET /api/v1/admin/audit-events?targetType=&targetId=`
  (platform, veritabanı olan her serviste, yalnızca ADMIN, en yenisi önce, en çok 100), gateway'de
  `/api/v1/admin/inventory/**`. Backoffice etkinliğin zaman çizelgesini buradan okur. Gerekçe alanı yine kapsam dışı:
  yayınlama ve iptal sahibin API'si, gövdeye alan sahibin sözleşmesini değiştirir.
