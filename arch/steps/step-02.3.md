# step-02.3: Kalıcılık, JPA (Hibernate 7)

Karar: [ADR-0024](../adr/0024-kalicilik-jpa-hibernate.md)

## Bu adımda ne yaptık?

event-service etkinlikleri artık PostgreSQL'e yazıyor. Bellek içi depo test koduna taşındı. Uygulama ve domain kodu
neredeyse hiç değişmedi: değişen, çıkış portunun arkasındaki adapter.

```text
build-logic/.../ticketing.persistence.gradle.kts     spring-boot-starter-data-jpa (dört servis), IT'de data-jpa-test
platform-starter/
├── .../persistence/PersistenceDefaultsEnvironmentPostProcessor    ddl-auto=validate, open-in-view=false
└── src/testFixtures/.../TicketingPostgresContextCustomizerFactory  @DataJpaTest de gerçek PostgreSQL'de
architecture-rules/.../TicketingArchitectureRules    PERSISTENCE_STAYS_IN_ITS_ADAPTER
event-service/src/main/java/com/ticketing/event/
├── application/port/out/EventRepository             save -> add + update
├── application/service/EventService                 @Transactional: işlem sınırı use case
└── adapter/out/persistence/
    ├── EventEntity                                  tablonun Java karşılığı (domain record'u değil)
    ├── EventJpaRepository                           Spring Data: JPQL sorguları
    └── JpaEventRepository                           portu gerçekleştirir, domain <-> entity
event-service/src/test/.../InMemoryEventRepository   birim testlerinin fake'i
event-service/src/integrationTest/.../JpaEventRepositoryIT   @DataJpaTest
```

1. **Entity, domain nesnesi değil.** JPA, `final` olmayan bir sınıf, argümansız kurucu ve değişebilir alanlar ister.
   Domain'deki `Event` record'u bunların hiçbirine uymaz. Değişmez de kalmalı: kuralları kurucusunda denetler.
   Çözüm adapter'da ayrı bir `EventEntity` ve aralarında iki küçük çeviri (`from`, `toDomain`).
2. **Port ikiye ayrıldı.** `save(Event)` yerine `add` ve `update`. Kimliği uygulama atadığı için (UUID v7) tek bir
   `save`, nesnenin yeni mi var olan mı olduğunu bilemez; öğrenmek için önce bir `SELECT` gerekir. Uygulama farkı
   zaten bilir: `create` ekler, öbür komutlar günceller.
3. **Güncelleme `save` çağırmaz.** Komut entity'yi okur; adapter domain'in yeni hâlini entity'nin alanlarına yazar.
   Hibernate, işlem biterken değişen alanları bulur ve `UPDATE`'i kendisi yazar (dirty checking). Bunun için okuma ile
   yazma aynı işlemde olmalıdır. `EventService` `@Transactional`; adapter'ın `update`'i `MANDATORY`, işlem yoksa
   hata verir.
4. **Kurallar dört servis için.** Bağımlılık build-logic'te, ayarlar platform-starter'da, sınır kuralı
   architecture-rules'ta. booking, payment ve notification'da JPA kurulu ama henüz entity yok.

## Öğrenilecekler

* **JPA'nın "sihri" bir önbellektir.** Her işlemin bir persistence context'i (birinci düzey önbellek) var. Aynı işlemde
  aynı kimlikle ikinci okuma veritabanına gitmez (`getReferenceById`). İşlem biterken Hibernate bu önbellekteki
  nesneleri ilk hâlleriyle karşılaştırır ve farkları yazar. Alanı değiştirmek `UPDATE` demektir; `save` gerekmez.
* **İşlem dışında aynı kod hiçbir şey yazmaz, hata da vermez.** Entity "yönetilen" (managed) değilse değişiklik
  sessizce kaybolur. `Propagation.MANDATORY` bu sessizliği hataya çevirir; `JpaEventRepositoryIT` bunu sınar.
* **`@Transactional` bir proxy'dir.** Spring, bean'i bir vekil nesneyle sarar; işlem vekilden girilince açılır.
  `EventService.publish` içinden çağrılan `get` aynı nesnenin metodudur, vekilden geçmez. Bu yüzden onun
  `readOnly = true`'su orada uygulanmaz ve komut yazan işlemde kalır. Burada istediğimiz de bu. Ama aynı tuzak,
  "kendi metodumu `@Transactional` yaptım, çalışmıyor" hatasının en yaygın nedenidir.
* **Spring Data'nın `save`'i, kimliği dolu nesneyi "var olan" sayar.** Kimliği dolu bir nesnede `save`, `merge`
  çağırır: önce `SELECT`, sonra `INSERT`. `Persistable.isNew()` bunu düzeltir; test, Hibernate istatistiğiyle tek bir
  SQL gittiğini sınar.
* **Şemayı Hibernate değil Flyway yönetir.** `ddl-auto=validate`: Hibernate tabloya dokunmaz, yalnızca eşlemenin
  uyduğunu denetler. Entity'de yanlış bir sütun adı uygulamayı açtırmaz ("Schema validation: missing column").
  Hata ilk sorguda değil, açılışta görülür.
* **Open-in-view kapalı.** Spring Boot'ta varsayılan açıktır: bağlantı, HTTP yanıtı yazılana kadar tutulur. Kapalıyken
  veri use case'te, işlem içinde okunur ve controller entity görmez.
* **Dilim testi de gerçek veritabanında.** `@DataJpaTest` varsayılanda DataSource'u gömülü bir veritabanıyla değiştirmek
  ister. platform-starter bunu kapatıyor: dilim testi de aynı PostgreSQL'e, aynı rollerle ve aynı göçlerle bağlanır.
  Her test sonunda geri alınır (rollback). Tuzak: Hibernate SQL'i işlem sonunda yazar; geri alınan bir test hiç SQL
  göndermeyebilir. Testler bu yüzden `flush()` ve `clear()` çağırıyor.

## Kendin dene

PostgreSQL ve Keycloak'ı açın, event-service'i SQL logu açık çalıştırın:

```powershell
docker compose up -d --wait postgres keycloak
cd event-service; ./gradlew bootRun --args='--logging.level.org.hibernate.SQL=debug'
```

Başka bir terminalde bir etkinlik oluşturup yayınlayın:

```powershell
$token = (Invoke-RestMethod -Method Post -Uri http://localhost:8180/realms/ticketing/protocol/openid-connect/token `
  -Body @{ grant_type = 'password'; client_id = 'ticketing-dev-cli'; username = 'orhan'; password = 'test' }).access_token
$h = @{ Authorization = "Bearer $token" }
$json = '{"name":"Konser","venue":"Ankara Arena","startsAt":"2027-03-01T19:00:00Z","capacity":500}'
$id = (Invoke-RestMethod -Method Post -Uri http://localhost:8081/api/v1/events -Headers $h `
  -ContentType application/json -Body $json).id
Invoke-RestMethod -Method Post -Uri "http://localhost:8081/api/v1/events/$id/publish" -Headers $h
```

Uygulamanın logunda (mesajlar kısaltıldı):

```text
insert into event (capacity,name,organizer_id,starts_at,status,venue,id) values (?,?,?,?,?,?,?)
select ee1_0.id,ee1_0.capacity,... from event ee1_0 where ee1_0.id=?
update event set capacity=?,name=?,starts_at=?,status=?,venue=? where id=?
```

Oluşturma tek bir `insert`; yayınlama bir `select` ve bir `update`, `save` çağrılmadan. `update`'te `organizer_id`
yok (`updatable = false`). Uygulamayı durdurup yeniden açın; etkinlik hâlâ orada:

```powershell
Invoke-RestMethod -Uri "http://localhost:8081/api/v1/events/$id" -Headers $h    # status: PUBLISHED
```

Bozun: `EventEntity`'de `private String venue;` satırını `private String place;` yapın (iki atamayı ve `toDomain`'i
de). `bootRun` açılmaz:

```text
Schema validation: missing column [place] in table [event]
```

## Alıştırmalar

1. **Sorgu sayısı.** Komut uç noktaları (`publish`, `reschedule`, `cancel`) her biri kaç SQL
   gönderiyor? SQL logunu açıp sayın. `EventService` sınıfındaki `@Transactional`'ı silseydiniz `update` ne yapardı?
2. **`readOnly`.** `get` ve `list` `readOnly = true`. Hibernate bu işlemde neyi atlar (flush, dirty checking)? Bir
   sorgu için bu neden daha ucuz? Salt okunur işlemde `JpaEventRepository.update` çağrılsaydı ne olurdu?
3. **`Persistable` olmadan.** `EventEntity`'den `implements Persistable<UUID>`'yu kaldırın (ve `getId`, `isNew`,
   `markNotNew`'u). `JpaEventRepositoryIT` hangi testte, hangi sayıyla kırılıyor? Logdaki fazladan sorgu hangisi?
4. **Enum'u sıra numarasıyla.** `@Enumerated(EnumType.STRING)`'i silin. Uygulama neden açılmıyor? Tablo `integer`
   olsaydı ve biri `EventStatus`'ün başına `ARCHIVED` ekleseydi, var olan satırlara ne olurdu?
5. **Sınırı deneyin.** `EventController`'dan `EventJpaRepository`'yi doğrudan çağırın. Derleme geçer mi? Hangi test
   kırılır, neden?
6. **Fake ile gerçek ayrışırsa.** `InMemoryEventRepository` UUID'leri JDK'nın `compareTo`'suyla sıralar, PostgreSQL
   bayt bayt. Aynı milisaniyede iki kimlik üretip iki deponun sırasını karşılaştıran bir test yazın. (step-02.4'ün
   konusu.)

## Sonraki adım

`step-02.4`: sorgular. Görünürlük koşulunun ve imleçli sayfanın SQL'i ve planı (`EXPLAIN`, indeks), sorgu sayısını
sınayan testler (N+1 tespiti), UUID sırasının veritabanıyla doğrulanması.
