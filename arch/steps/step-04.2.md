# step-04.2: Hata kataloğu, Redis'te paylaşılan kopya ve pub/sub ile duyuru

Karar: [ADR-0030](../adr/0030-hata-katalogu-redis-l2-ve-pubsub.md)

## Bu adımda ne yaptık?

step-02.6'da hata kataloğunun tablosu her servis kopyasının belleğine alındı (L1). Bir kopyadaki değişiklik öbür
kopyalarda 30 saniye sonra görünüyordu. Bu adımda Redis'li dört serviste:

```text
platform-starter/src/main/java/.../error/catalog/
├── ErrorMessageSnapshot                 L1'in kaynağı: Redis'teki kopya ya da tablo
├── RedisErrorMessageSnapshot            Redis'teki kopya (L2), koşullu yazma, değişiklik betiği
├── RedisErrorMessageListener            duyuruyu dinler, L1'i atar
└── CachingErrorMessageStore             changed(): duyur ve at; invalidate(): yalnızca L1
platform-starter/src/main/java/.../error/admin/
└── TicketingErrorMessageAutoConfiguration.SharedCopy    Redis varsa L2 ve dinleyici
platform-starter/src/testFixtures/.../AbstractSharedErrorMessageCopyIT    dört serviste: SharedErrorMessageCopyIT
```

1. **Değişiklik duyurulur.** Yönetici mesajı değiştirince `event:errors:changed` kanalına bir mesaj gider. Aynı servisin
   her kopyası dinler ve belleğindeki kopyayı atar. Değişiklik öbür kopyalarda milisaniyeler içinde görünür.
2. **Tablo bir kez okunur.** Tablonun tamamı Redis'te bir hash'te (`event:errors:messages`, 5 dakika). Kopyalar
   tabloyu değil Redis'i okur; Redis'te yoksa ilk okuyan tabloyu okur ve yazar.
3. **Eski kopya yazılamaz.** Okuma ile yazma arasında değişiklik olduysa yazma reddedilir (sayaç, tek Lua betiği).
4. **Redis kapalıysa tablo okunur.** Hata yanıtı Redis'e bağlı değil.
5. **Yenileme 5 dakika.** Değişiklik artık duyuruyla geliyor; yenileme yalnızca yedek.
6. **Gateway'de değişen bir şey yok.** Gateway'in kataloğu yalnızca dosya.

## Öğrenilecekler

* **İki katmanlı önbellek.** L1 servis belleğinde, en hızlısı; ama her kopyada ayrı. L2 Redis'te, herkese ortak; ağ
  üzerinden, ama tablodan ucuz. Hata yanıtı L1'den döner; L1 yenilenirken L2'ye, L2 yoksa tabloya gidilir.
* **pub/sub mesaj saklamaz.** Dinleyen yoksa ya da bağlantı kopuksa mesaj kaybolur ("en fazla bir kez"). Burada
  mesaj bir içerik taşımıyor, yalnızca "at" diyor; kaybolursa iki yedek var: abonelik yeniden kurulunca L1 atılır,
  L1 en geç 5 dakikada yenilenir.
* **Cache-aside yarışı.** Okuyan kopya tabloyu okuduktan sonra ama Redis'e yazmadan önce başka bir kopya değişiklik
  yaparsa, okuyan eski satırları yazar ve eski kopya 5 dakika herkese dağıtılır. Sayaç bunu önler: tabloyu okumadan
  önce sayaca bakılır, yazarken sayaç değiştiyse yazılmaz. Denetim ve yazma tek bir Lua betiğinde; Redis betiği
  bölmeden çalıştırır. Yarış testi bunu iki latch ile gerçekten kurar; sayaç denetimi kaldırılınca kırılır.
* **Boş kopya da kopyadır.** Değişikliği olmayan tablo boş bir hash olurdu; Redis boş hash tutmaz. `#` alanı kopyanın
  yüklendiğini gösterir; olmasa her yükleme tabloya giderdi.
* **Abone olan bağlantı başka iş yapamaz.** `SUBSCRIBE`'dan sonra bağlantı yalnızca mesaj alır. Dinleyici kendi
  container'ında, kendi bağlantısıyla.
* **İki yöntem, iki iş.** `changed()` değişikliği duyurur ve atar; `invalidate()` yalnızca bu kopyanın belleğini atar.
  Duyuruyu alan kopya `invalidate()` çağırır; `changed()` çağırsaydı her duyuru yeni bir duyuru doğururdu.

## Kendin dene

Altyapıyı açın, event-service'i iki kopya çalıştırın:

```powershell
docker compose up -d --wait postgres keycloak redis
cd event-service; ./gradlew bootJar
java -jar build/libs/event-service-0.0.1-SNAPSHOT.jar --spring.profiles.active=local
```

İkinci terminalde, ikinci kopya:

```powershell
cd event-service; java -jar build/libs/event-service-0.0.1-SNAPSHOT.jar --spring.profiles.active=local --server.port=8091
```

Üçüncü terminalde, deponun kökünde:

```powershell
function Get-Token($user) { (Invoke-RestMethod -Method Post -Uri http://localhost:8180/realms/ticketing/protocol/openid-connect/token `
  -Body @{ grant_type = 'password'; client_id = 'ticketing-dev-cli'; username = $user; password = 'test' }).access_token }
function Show($r) { [Text.Encoding]::UTF8.GetString($r.RawContentStream.ToArray()) }
$admin = @{ Authorization = "Bearer $(Get-Token 'ada')"; 'Content-Type' = 'application/json' }
function Detail($port) { ((Show (Invoke-WebRequest -Uri "http://localhost:$port/api/v1/admin/error-messages" `
  -Headers @{ 'Accept-Language' = 'tr' } -SkipHttpErrorCheck)) | ConvertFrom-Json).detail }
function Rcli { docker compose exec -T redis redis-cli --no-auth-warning --user event --pass event @args }
```

`Detail` token'sız istek atar; 401'in açıklaması `PLT-SEC-0001`'in mesajıdır. (Fonksiyonun adı `R` olamaz: PowerShell'de
`r`, `Invoke-History`'nin takma adı ve fonksiyondan önce gelir.)

**1. İlk hata yanıtı Redis'e yazar.**

```powershell
Detail 8081; Detail 8091
Rcli hgetall event:errors:messages; Rcli ttl event:errors:messages
```

```text
Bu istek geçerli bir erişim token'ı gerektirir.
Bu istek geçerli bir erişim token'ı gerektirir.
#
1
297
```

Tabloda değişiklik yok; hash'te yalnızca `#` işareti var, süresi 5 dakika.

**2. Bir kopyada değişiklik, öbüründe hemen görünür.**

```powershell
$body = [Text.Encoding]::UTF8.GetBytes('{"message":"Önce giriş yapın (demo)."}')
Invoke-WebRequest -Method Put -Uri http://localhost:8081/api/v1/admin/error-messages/PLT-SEC-0001/tr -Headers $admin -Body $body
Detail 8091
```

```text
Önce giriş yapın (demo).
```

Değişiklik 8081'de yapıldı, 8091 30 saniye (artık 5 dakika) beklemeden gördü.

**3. Elle SQL: duyuru yetmez, Redis'teki kopya da eski.**

```powershell
docker compose exec -T postgres psql -U event -d ticketing -c "update error_message set message = 'SQL ile değişti.' where code = 'PLT-SEC-0001'"
Detail 8091
Rcli publish event:errors:changed changed
Detail 8091
```

```text
UPDATE 1
Önce giriş yapın (demo).
2
Önce giriş yapın (demo).
```

`2`: mesajı iki kopya aldı ve L1'ini attı. Ama yeniden yükleme Redis'teki kopyadan geldi; o da eski. Redis'teki kopyayı
da atın:

```powershell
Rcli del event:errors:messages
Rcli publish event:errors:changed changed
Detail 8081; Detail 8091
```

```text
1
2
SQL ile değişti.
SQL ile değişti.
```

Kodda bu ikisini tek betik yapar: `CachingErrorMessageStore.changed()`.

**4. Redis kapalıyken değişiklik.**

```powershell
docker compose stop redis
$body = [Text.Encoding]::UTF8.GetBytes('{"message":"Redis kapalıyken değişti."}')
Invoke-WebRequest -Method Put -Uri http://localhost:8081/api/v1/admin/error-messages/PLT-SEC-0001/tr -Headers $admin -Body $body
Detail 8081; Detail 8091
docker compose start redis; Start-Sleep -Seconds 8
Detail 8091
```

```text
Redis kapalıyken değişti.
SQL ile değişti.
Redis kapalıyken değişti.
```

Kayıt başarılı (200); duyuru yapılamadı, 8081 uyarı logladı:

```text
WARN ... Error message change not announced, other instances see it after their refresh: Redis command timed out
```

8091 değişikliği Redis açılınca gördü, 5 dakika beklemeden: bağlantı yeniden kurulunca abonelik de yeniden kuruldu ve
L1 atıldı (`DEBUG ... Subscribed to error message changes, dropping the local copy in case one was missed`).

Temizlik: `Invoke-WebRequest -Method Delete -Uri http://localhost:8081/api/v1/admin/error-messages/PLT-SEC-0001/tr -Headers $admin`.


## Alıştırmalar

1. **Sayaç olmadan.** `RedisErrorMessageSnapshot`'taki betikten sayaç denetimini çıkarın. Hangi test kırılır? Gerçekte
   bu yarışın olması için iki kopyanın ne yapması gerekir; ne sıklıkla olur?
2. **Kaçan duyuru.** İkinci kopya çalışırken `docker compose restart redis` yapın ve hemen bir değişiklik yapın.
   İkinci kopya değişikliği ne zaman görür? Loglarda ne görüyorsunuz? (İpucu: `SubscriptionListener`.)
3. **Streams.** Duyuruyu `XADD` ve `XREAD` ile yazın. Yeniden bağlanan kopya kaçırdığını nasıl bulur? Akışın uzunluğunu
   kim sınırlar?
4. **Redis Cluster.** Betik iki anahtar kullanıyor (`event:errors:messages`, `event:errors:generation`). Cluster'da bu
   neden hata verir? Anahtar adını `{event}:errors:...` yapmak neyi değiştirir?
5. **Süreler.** `shared-ttl`'i 10 saniye, `refresh`'i 5 dakika yapın. Elle SQL ile yazılan ve `changed()` çağrılmayan
   bir değişiklik ne zaman görünür? Tersi olsa?
