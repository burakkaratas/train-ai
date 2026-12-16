# step-03: Eşzamanlılık: satır kilidi, sürüm, ETag; mutasyon testi

Karar: [ADR-0028](../adr/0028-eszamanlilik-satir-kilidi-ve-surum.md)

## Bu adımda ne yaptık?

Aynı etkinliğe aynı anda iki komut gelirse ikisi de eski hâli okuyup yazıyordu; sonra yazan öncekini siliyordu
(kayıp güncelleme). Artık komut satırı kilitleyerek okuyor, ikinci komut bekliyor. Her etkinliğin bir sürümü var;
yanıt onu `ETag` olarak veriyor, istemci `If-Match` ile "okuduğum sürüm buydu" diyebiliyor. Testlerin gerçekten hata
yakalayıp yakalamadığını da artık PIT ölçüyor.

```text
platform-starter/src/main/java/.../
├── concurrency/ExpectedVersion                    If-Match ayrıştırma, karşılaştırma, 412
├── concurrency/web/                               ExpectedVersion controller parametresi
├── error/web/ConcurrencyExceptionHandler          kilit ve sürüm hatası → 409
├── openapi/ConditionalRequestOperationCustomizer  belgeye If-Match, 412, 409
└── persistence/PersistenceDefaultsEnvironmentPostProcessor   kilit en çok 5 saniye beklenir
event-service/src/main/
├── resources/db/migration/V2__add_event_version.sql          version sütunu
└── java/.../
    ├── adapter/out/persistence/EventJpaRepository  findForUpdate: PESSIMISTIC_WRITE
    ├── adapter/out/persistence/EventEntity         @Version
    ├── adapter/in/web/EventController              ETag, ExpectedVersion parametresi
    └── application/service/EventService            kilit → görünürlük → sürüm → kural → yaz
event-service/src/integrationTest/.../EventConcurrencyIT       iki komut aynı anda, kilit süresi, eski ETag
build-logic/src/main/kotlin/ticketing.mutation-testing.gradle.kts  PIT, check'e bağlı, eşik %90
```

1. **Satır kilidi.** Değiştiren komut `select ... for no key update` ile okur. İkinci komut ilki bitene kadar bekler,
   sonra güncel hâli okur. İkisi de uygulanır.
2. **Bekleme sınırlı.** Kilit 5 saniyede alınamazsa `409 Conflict` (`PLT-BUS-0003`). Sunucu yeniden denemez.
3. **Sürüm.** Her değişiklik `version`'ı bir artırır; UPDATE `where id=? and version=?` ile yazar. Kilidi atlayan bir
   yol da eski hâli yazamaz.
4. **`ETag` ve `If-Match`.** Tek etkinlik yanıtı `ETag: "3"` taşır. Komut `If-Match: "3"` ile gelirse ve sürüm artık
   3 değilse `412 Precondition Failed` (`PLT-BUS-0002`). `If-Match` göndermeyen istemci eskisi gibi çalışır.
5. **Sıra:** önce görünürlük (404), sonra sürüm (412), sonra kural (403, 409). Başkasının taslağının sürümü sızmaz.
6. **Mutasyon testi.** `./gradlew check` PIT'i de koşar: domain ve application paketleri, skor en az %90.
7. **Beş projede.** `ExpectedVersion`, hata kodları ve 409 işleyicisi platform-starter'da; kilit süresi veritabanı olan
   dört serviste; PIT beş projede ve platform-starter'da. Bugün sürümlü kaynak yalnızca event-service'te; booking,
   payment, notification ve gateway'de henüz domain yok, PIT "mutasyon yok" der ve geçer.

## Öğrenilecekler

* **Kayıp güncelleme iki yerde olur.** Veritabanında (iki işlem aynı satırı okur) ve HTTP'de (kullanıcı ekranı
  açtıktan sonra başkası değiştirir). Satır kilidi ilkini çözer, `If-Match` ikincisini. Biri öbürünün yerini tutmaz.
* **İyimser mi, kötümser mi?** Yalnızca `@Version` (iyimser) olsaydı ikinci komut reddedilir, kullanıcı hiçbir kuralı
  ihlal etmediği hâlde 409 görürdü. Satır kilidi (kötümser) ikinci komutu bekletir ve uygular. Bedeli: bekleyen istek
  bir bağlantı tutar; bu yüzden bekleme sınırı şart.
* **`FOR UPDATE` değil `FOR NO KEY UPDATE`.** Hibernate PostgreSQL'de daha zayıf olanı seçer: satırı değiştirmeye
  kilitler ama yabancı anahtar denetimini bekletmez. İleride bileti etkinliğe bağlayan yabancı anahtar, değişen
  etkinlik yüzünden beklemez.
* **Kilit işlemle yaşar.** İşlem bitince kilit de biter. İşlemsiz kilitli okuma anlamsızdır; `findForUpdate` işlem
  ister (`MANDATORY`) ve işlemsiz çağrı hemen kırılır.
* **`lock_timeout` işlem başına.** Hibernate kilitli sorgudan önce `set local lock_timeout = 5000` gönderir. Bu SQL
  `StatementInspector`'da görünmez (Hibernate bağlantıya doğrudan yazar); süre testi saatle ölçülür.
* **Sürüm iki işe yarar.** Satır kilidi varken `@Version` gereksiz görünür. Bozma denemesi tersini gösterdi: kilit
  kaldırılınca ikinci komut eski hâli yazmaya kalktı ve sürüm onu durdurdu. Bir de ETag'in numarası o.
* **Değişmeyen etkinlik yeni sürüm almaz.** Aynı tarihe ertelemek UPDATE göndermez; Hibernate değişiklik görmez.
* **Zayıf ETag `If-Match`'te hiç tutmaz.** RFC 9110 güçlü karşılaştırma ister: `W/"3"` sürüm 3 olsa da 412.
* **Kapsam yetmez.** JaCoCo platform-starter'da satırların %88'inin çalıştığını söylüyordu. PIT ilk koşuda %80 verdi:
  çalışan ama hiçbir testin sonucuna bakmadığı satırlar vardı. Örneğin bozuk `If-Match`'te listeyi boşaltan
  `clear()` hiç sınanmıyordu; testteki bozuk örnekler (`"3" x`) daha regex'te eleniyordu. Tutan örnek: `"3", x`.
* **Eşdeğer mutasyon.** Bazı mutasyonları hiçbir test göremez: `setDefaultEncoding("UTF-8")` satırını silmek bir şey
  değiştirmez, çünkü Java 9'dan beri `.properties` dosyaları zaten UTF-8 okunur. Eşik bu yüzden %100 değil.

## Kendin dene

PostgreSQL ve Keycloak'ı açın, event-service'i çalıştırın:

```powershell
docker compose up -d --wait postgres keycloak
cd event-service; ./gradlew bootRun
```

Başka bir terminalde yardımcılar:

```powershell
function Get-Token($user) { (Invoke-RestMethod -Method Post -Uri http://localhost:8180/realms/ticketing/protocol/openid-connect/token `
  -Body @{ grant_type = 'password'; client_id = 'ticketing-dev-cli'; username = $user; password = 'test' }).access_token }
function Show($r) { [Text.Encoding]::UTF8.GetString($r.RawContentStream.ToArray()) }
$orhan = @{ Authorization = "Bearer $(Get-Token 'orhan')" }
$events = 'http://localhost:8081/api/v1/events'
function Command($id, $action, $ifMatch, $body = '{}') {
  $headers = $orhan.Clone()
  if ($ifMatch) { $headers['If-Match'] = $ifMatch }
  Invoke-WebRequest -Method Post -Uri "$events/$id/$action" -Headers $headers -ContentType application/json `
    -Body $body -SkipHttpErrorCheck
}
function Hold($id, $seconds) { Start-Job { docker compose exec -T postgres psql -U event -d ticketing -c `
  "begin; select id from event where id = '$using:id' for update; select pg_sleep($using:seconds); commit;" } }
```

`Hold`, psql'de satırı kilitleyip birkaç saniye tutan bir işlem açar: aynı anda değiştiren başka bir istek gibi.
`docker compose` komutunu deponun kökünde çalıştırın.

**1. Yeni etkinlik sürüm 0.**

```powershell
$created = Invoke-WebRequest -Method Post -Uri $events -Headers $orhan -ContentType application/json `
  -Body '{"name":"Konser","venue":"Ankara Arena","startsAt":"2027-06-01T20:00:00Z","capacity":500}'
$id = ((Show $created) | ConvertFrom-Json).id
"$($created.StatusCode) ETag=$($created.Headers.ETag) version=$(((Show $created) | ConvertFrom-Json).version)"
```

```text
201 ETag="0" version=0
```

**2. Okuduğunuz sürümle değiştirin.**

```powershell
$r = Command $id reschedule '"0"' '{"startsAt":"2027-06-01T21:00:00Z"}'; "$($r.StatusCode) ETag=$($r.Headers.ETag)"
```

```text
200 ETag="1"
```

**3. Eski sürümle değiştirmeye kalkın.** Ekranı ertelemeden önce açmış biri iptal ediyor:

```powershell
$r = Command $id cancel '"0"'; $r.StatusCode; Show $r
```

```text
412
{"detail":"Kaynak siz okuduktan sonra değişti (If-Match: \"0\", güncel sürüm: \"1\"). Güncel hâlini alıp yeniden deneyin.","status":412,"title":"Ön koşul sağlanmadı","errorCode":"PLT-BUS-0002","traceId":"..."}
```

**4. Satır 8 saniye kilitli.** İstek 5 saniye bekler, sonra vazgeçer:

```powershell
$hold = Hold $id 8; Start-Sleep -Seconds 1
$t = Measure-Command { $script:r = Command $id cancel '"1"' }
"$($script:r.StatusCode) ($([int]$t.TotalSeconds) s)"; Show $script:r
Wait-Job $hold | Out-Null; Remove-Job $hold
```

```text
409 (5 s)
{"detail":"Kaynak şu anda başka bir istekle değiştiriliyor. Biraz sonra yeniden deneyin.","status":409,"title":"Çakışma","errorCode":"PLT-BUS-0003","traceId":"..."}
```

Etkinlik değişmedi; sürüm hâlâ 1.

**5. Satır 3 saniye kilitli.** İstek bekler ve uygulanır:

```powershell
$hold = Hold $id 3; Start-Sleep -Seconds 1
$t = Measure-Command { $script:r = Command $id cancel '"1"' }
"$($script:r.StatusCode) ETag=$($script:r.Headers.ETag) ($([int]$t.TotalSeconds) s)"
Wait-Job $hold | Out-Null; Remove-Job $hold
```

```text
200 ETag="2" (3 s)
```

Kilit yokken iki istek aynı anda gelseydi sonuç aynı olurdu: biri bekler, sonra uygulanır.

**6. Liste ve zayıf etiket.**

```powershell
$r = Command $id cancel '"2", "3"'; "$($r.StatusCode) " + ((Show $r) | ConvertFrom-Json).errorCode
$r = Command $id cancel 'W/"2"'; $r.StatusCode
```

```text
409 EVT-BUS-0003
412
```

İlki sürüm denetimini geçti (2 listede), domain kuralına takıldı: etkinlik zaten iptal. İkincisi zayıf etiket; hiçbir
zaman tutmaz.

**7. Mutasyon raporu.**

```powershell
cd event-service; ./gradlew pitest
start build/reports/pitest/index.html
```

Her sınıfta satır satır hangi mutasyonun üretildiği ve hangi testin öldürdüğü görünür.

## Alıştırmalar

1. **Yalnızca iyimser kilit.** `EventJpaRepository.findForUpdate`'ten `@Lock`'u kaldırın. `EventConcurrencyIT`
   neden ve hangi hatayla kırılıyor? Kullanıcı hangi yanıtı görüyor? Bu yanıt doğru mu?
2. **Sıra.** `EventService.update`'te sürüm denetimini görünürlükten önceye alın. Hangi test kırılıyor? Zeynep,
   Orhan'ın taslağına `If-Match: "0"` gönderirse ne öğrenir?
3. **Zorunlu `If-Match`.** `If-Match` yoksa `428 Precondition Required` (RFC 6585) dönsün. Hangi testler, hangi
   istemciler kırılır? Swagger UI'dan nasıl kullanılır?
4. **Bekleme süresi.** `spring.jpa.properties.jakarta.persistence.lock.timeout`'u 0 yapın. PostgreSQL'de `0` ne
   demek? (İpucu: Hibernate `0`'ı `NOWAIT` olarak yazar.) 4. ve 5. adımları yeniden deneyin.
5. **Yaşayan mutasyon.** `ExpectedVersionTest`'ten `"\"3\", x"` örneğini silin, `./gradlew pitest` çalıştırın.
   Raporda hangi satır kırmızı? Testin hâlâ geçmesi neyi gösteriyor?
6. **Eşdeğer mi?** platform-starter raporunda yaşayan iki mutasyonu bulun. Gerçekten hiçbir test onları göremez mi?
   Birini öldürmek için kodu nasıl değiştirmek gerekirdi; değer mi?
