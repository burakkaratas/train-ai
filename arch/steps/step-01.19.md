# step-01.19: yapılandırılmış JSON loglama

Karar: [ADR-0018](../adr/0018-yapilandirilmis-json-loglama.md)

## Bu adımda ne yaptık?

step-01.18'de her hata yanıtı bir `errorCode` ve bir `traceId` taşıyordu, ama log satırında ikisi de aranabilir bir
alan değildi. Kullanıcı da satırda yoktu. Bu adımda **beş projenin logu ECS JSON**, bir satırda bir olay:

```json
{"@timestamp":"2026-12-15T07:11:39.852473400Z",
 "log":{"level":"DEBUG","logger":"com.ticketing.platform.error.web.TicketingExceptionHandler"},
 "process":{"pid":34336,"thread":{"name":"tomcat-handler-0"}},
 "service":{"name":"event-service"},
 "message":"Request rejected with status 404: EVT-BUS-0001 [0190f0a0-0000-7000-8000-000000000000]",
 "user":{"id":"f1224053-8a36-4e1d-a408-85d968440357"},
 "trace.id":"4bf92f3577b34da6a3ce929d0e0e4736","span.id":"a397eadefc1c77af",
 "errorCode":"EVT-BUS-0001","ecs":{"version":"8.11"}}
```

1. **Biçim Spring Boot'un kendisinden:** `logging.structured.format.console=ecs`. Ek kütüphane yok, `logback-spring.xml`
   yok. Varsayılanları platform-starter'daki `LoggingDefaultsEnvironmentPostProcessor` verir, en düşük öncelikle.
2. **Yerelde okunur satır:** build-logic `bootRun`'a `spring.profiles.default=local` verir. `local` profilinde biçim
   seçilmez ve Boot'un bildik satırı kalır. Jar, container ve testler JSON yazar.
3. **`trace.id`, `span.id`:** Micrometer Tracing'in MDC'deki `traceId`/`spanId`'si, ECS adına çevrilmiş. Değer
   yanıttaki `traceId` ile aynı.
4. **`user.id`:** yalnızca token'ın `sub`'ı (`UserLogContextFilter`, güvenlik zincirinde token doğrulamasından
   hemen sonra). Kullanıcı adı ve e-posta loga girmez.
5. **`errorCode`:** hata işleyicinin satırında ayrı alan (SLF4J `addKeyValue`), yanıttaki alanla aynı ad.
6. **Yığın izi tek alanda:** `error.stack_trace`, kök nedenden başlar, 8192 karakterde kesilir.

## Eski ve yeni

İki satır da canlı ölçüldü (event-service 8081). Soldaki `bootRun`'ın şimdiki çıktısı, step-01.18'deki her ortamın çıktısı
da buydu.

| | step-01.18 (ve şimdi `bootRun`) | step-01.19 (jar, container, test) |
|---|---|---|
| Satır | `2026-12-15T10:09:46.631+03:00  INFO 48556 --- [event-service] [main] ... o.s.boot.tomcat.TomcatWebServer : Tomcat started on port 8081 ...` | `{"@timestamp":"...","log":{"level":"INFO","logger":"org.springframework.boot.tomcat.TomcatWebServer"},"service":{"name":"event-service"},"message":"Tomcat started on port 8081 ...","ecs":{"version":"8.11"}}` |
| Hata kodu | Yanıtta var, logda yok | `errorCode` alanı |
| İz | Köşeli parantez içinde metin | `trace.id` alanı |
| Kullanıcı | Yok | `user.id` (UUID) |
| Yığın izi | 100+ ayrı satır | Tek alan, en çok 8 KB, kök neden önce |

## Öğrenilecekler

* **Biçimleyici sessizce satır düşürebilir.** İlk sürümde alanın adı ECS'deki `error.code`'du. Boot exception'ı
  `error` nesnesine yazdığı için ikinci `error` yazılamadı: `The name 'error' has already been written`. Logback
  satırı **hiç yazmadı**; iz yalnızca stderr'deki Logback durum mesajındaydı. Testin değeri burada: bunu
  `StructuredLoggingIT` yakaladı, gözle bakan biri değil.
* **Varsayılanın yönü.** "JSON yalnızca üretim profilinde" seçeneği, profil unutulunca okunamayan logu üretimde, sorun
  anında ortaya çıkarır. Varsayılanı JSON yapıp yerelde geri çekmek bu hatayı imkânsız kılar.
* **Profile bağlı olan yalnızca seçim.** İlk sürümde `local` profilinde bütün ayarlar atlanıyordu; yerelde JSON açan
  geliştirici `trace.id` yerine `traceId` görüyordu. Şimdi yalnızca `format.console` profile bağlı.
* **"default" profil.** `spring.profiles.default=local`, hiçbir profil seçilmemişse geçerlidir;
  `--spring.profiles.active=docker` verilince devreden çıkar.
* **MDC bir `ThreadLocal`'dır.** Değer konur, istek bitince silinir (`MDC.putCloseable` ile `try`). Silinmezse aynı
  thread'in sonraki işi eski kullanıcıyı loglar. Servislerde her istek yeni bir sanal thread'de çalışır, sızıntı
  görünmez; platform-starter'ın test uygulamasında ise Tomcat'in thread havuzu var (`http-nio-...-exec-1`) ve görünür.
  Kod hangisinde çalışacağına güvenmemeli.
* **Neden bean değil?** `OncePerRequestFilter` bir bean olsaydı Boot onu servlet filtresi olarak da kaydederdi: güvenlik
  zincirinin dışında, token doğrulanmadan önce çalışırdı.
* **Noktalı anahtar ve iç içe nesne.** `"trace.id"` ve `"user":{"id"}` aynı satırda: ECS ikisini de tanır,
  Elasticsearch ve Loki ikisini aynı okur. `LogLines.text` de öyle okur.
* **Takma ad (pseudonym).** UUID'den kişiye ancak Keycloak'a erişimi olan ulaşır. Log aracına erişim kişisel veriye
  erişim olmaz. Kullanıcı adını değiştirse de geçmiş satırlar aynı kişiyi gösterir.
* **`message` hâlâ exception mesajını içerir.** Yanıta sızmaz (ADR-0016) ama loga girer: exception mesajına parola ya da
  kişisel veri yazmak kodun hatasıdır. `ProblemDetailIT`'nin `hunter2`'si yanıtta yok, logda var.

## Kendin dene

Keycloak ayakta olsun. Önce okunur satır:

```powershell
cd event-service
./gradlew bootRun
# No active profile set, falling back to 1 default profile: "local"
```

Durdurun, JSON'u yerelde açıp hata işleyicisinin debug satırlarını gösterin:

```powershell
./gradlew bootRun --args='--logging.structured.format.console=ecs --logging.level.com.ticketing.platform.error.web=debug'
```

Başka bir PowerShell 7 penceresinde:

```powershell
$t = (Invoke-RestMethod -Method Post -Uri http://localhost:8180/realms/ticketing/protocol/openid-connect/token `
  -Body @{ grant_type = 'password'; client_id = 'ticketing-dev-cli'; username = 'john'; password = 'test' }).access_token
$r = Invoke-WebRequest -Uri http://localhost:8081/api/v1/events/0190f0a0-0000-7000-8000-000000000000 -SkipHttpErrorCheck `
  -Headers @{ Authorization = "Bearer $t"; traceparent = '00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01' }
[Text.Encoding]::UTF8.GetString($r.RawContentStream.ToArray())
# Token'daki sub:
$p = $t.Split('.')[1].Replace('-','+').Replace('_','/'); while ($p.Length % 4) { $p += '=' }
([Text.Encoding]::UTF8.GetString([Convert]::FromBase64String($p)) | ConvertFrom-Json).sub
```

Beklenen: yanıt 404, `errorCode` `EVT-BUS-0001`, `traceId` `4bf92f...`. Uygulamanın konsolunda
`TicketingExceptionHandler`'ın satırında aynı `errorCode` ve `trace.id`, `user.id` = yukarıdaki `sub`. Satırda `john`
geçmez.

## Alıştırmalar

1. **Satır nasıl kaybolur?** `TicketingExceptionHandler.ERROR_CODE`'u `"error.code"` yapın ve
   `./gradlew integrationTest --tests '*StructuredLoggingIT'` çalıştırın (platform-starter). Hangi test kırılıyor? Test
   raporunun stderr'inde Logback ne diyor? Bunu 4xx satırı için de dener misiniz: neden orada çakışma yok?
2. **Filtreyi kaldırın.** `TicketingSecurityAutoConfiguration`'dan `addFilterAfter(...)` satırını silin. Hangi
   doğrulama kırılıyor? Filtreyi `@Bean` yapıp zincire eklemezseniz `user.id` gelir mi, hangi sırada çalışır?
3. **Profil.** `./gradlew bootRun --args='--spring.profiles.active=docker'`: log hangi biçimde? Neden?
4. **Başka bir şema.** `--logging.structured.format.console=logstash` ve `gelf` ile başlatın. `trace.id`, `user.id`,
   `errorCode` hangi adlarla çıkıyor? Loki'de beş servis için tek sorgu yazmak hangisinde kolay?
5. **Yığın izi.** `--logging.structured.json.stack-trace.root=last` ile `/api/v1/errors/unexpected` benzeri bir 500
   üretin (platform-starter'ın `StructuredLoggingIT`'i). Kök neden nerede? `max-length=200` deneyin.
6. **Yeni alan.** Servis katmanında `log.atInfo().addKeyValue("event.id", id).log("Event created")` yazın. Satırda
   `event.id` iç içe mi, noktalı mı çıkıyor? `logging.structured.json.exclude=process` ile `process` alanını atın.
7. **Sızıntı denemesi.** `UserLogContextFilter`'da `try` yerine `MDC.put(...)` kullanın ve silmeyi unutun.
   `UserLogContextFilterTest`'in hangi satırı kırılıyor? Gerçek uygulamada bu nasıl görünürdü?

## Sonraki adım

`step-01.20`: test kapsamı ölçümü (JaCoCo, ADR-0019).
