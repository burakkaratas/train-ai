# step-02.4: Sorgular, plan ve sorgu sayısı

Karar: [ADR-0025](../adr/0025-sorgular-plan-ve-sorgu-sayisi.md)

## Bu adımda ne yaptık?

step-02.3'teki testler sorguların doğru satırları döndürdüğünü gösteriyordu. Bu adımın testleri iki şeyi daha
gösteriyor: bir işlemin kaç SQL gönderdiği ve PostgreSQL'in sorguyu nasıl çalıştırdığı. İkisi de CI'da kırılır.

```text
platform-starter/
├── .../persistence/PersistenceDefaultsEnvironmentPostProcessor   fail_on_pagination_over_collection_fetch=true
└── src/testFixtures/.../test/
    ├── SqlStatements                  kaç SQL gitti (Hibernate istatistiği), hangileri
    ├── RecordingStatementInspector    Hibernate'in gönderdiği SQL'in kaydı
    ├── QueryPlan                      EXPLAIN (GENERIC_PLAN)
    ├── TicketingPostgres.analyze      tablonun istatistikleri, şemanın sahibiyle
    ├── TicketingPostgresContextCustomizerFactory   testlerde istatistik ve kayıt açık
    └── AbstractSqlInspectionIT        araçlar her serviste çalışıyor mu
booking/event/payment/notification-service/src/integrationTest/.../SqlInspectionIT   tek satır
event-service/src/integrationTest/java/com/ticketing/event/
├── EventQueryCountIT                  HTTP isteği başına SQL sayısı
└── adapter/out/persistence/
    ├── EventQueryPlanIT               liste sorgularının planı, 100 bin satırla
    ├── JpaEventRepositoryIT           ekleme ve güncelleme tek SQL
    └── UuidOrderIT                    Java ve PostgreSQL'in UUID sırası
```

1. **Sorgu sayısı.** `SqlStatements.recording(...)` sayacı sıfırlar. Sonra `count()` kaç SQL gittiğini,
   `statements()` hangilerinin gittiğini söyler. `EventQueryCountIT` liste uç noktasını `limit=1` ve `limit=5` ile
   çağırır; ikisinde de tek SQL beklenir. Sorgu sayısı sayfa boyutuyla artıyorsa N+1 vardır.
2. **Plan.** `EventQueryPlanIT` tabloya 100 bin satır yazar ve istatistiklerini günceller. Sonra Hibernate'in
   gönderdiği SQL'in planını alır: birincil anahtar indeksinden okunmalı, `Seq Scan` ve `Sort` olmamalı.
3. **UUID sırası.** step-02.3'teki uyarı yanlış çıktı: UUID v7'leri Java ile PostgreSQL aynı sıralar, aynı
   milisaniyede bile. Fark yalnızca rastgele UUID v4'te var. `UuidOrderIT` ikisini de ölçer.
4. **Dört servis için.** Araçlar platform-starter'ın testFixtures'ında. Her serviste tek satırlık `SqlInspectionIT`
   araçların çalıştığını sınar. Henüz tablosu olmayan serviste Flyway'in geçmiş tablosuyla sınar.

## Öğrenilecekler

* **N+1 testlerde görünmez.** Liste bir sorguyla okunur, sonra her satır için bir sorgu daha atılır. Sonuç doğrudur,
  yavaşlık ancak veri büyüyünce fark edilir. Sorgu sayısını sınayan bir test onu ilk gün yakalar. Bugün etkinliğe bağlı
  veri yok, N+1 de yok. Koltuklar ve kategoriler geldiğinde `EventQueryCountIT` onları da sayacak.
* **Plan verinin miktarına bağlıdır.** Aynı sorgu 5 satırlık tabloda `Seq Scan` ve `Sort` seçer; 100 bin satırda
  indeksi. Küçük tabloda baştan sona okumak gerçekten daha ucuzdur. Plan testi gerçekçi veri ister.
* **`ANALYZE` olmadan planlayıcı tahmin eder.** İstatistikleri tablonun sahibi günceller. Uygulamanın rolü denerse
  PostgreSQL yalnızca uyarır: "permission denied to analyze". Sahip ayrı bir bağlantıdır ve yalnızca commit edilmiş
  satırları görür. Plan testi bu yüzden işlem açmaz ve bitince tabloyu boşaltır.
* **Genel plan, en kötü durumdur.** Hazırlanmış bir sorguyu PostgreSQL ilk beş kez parametre değerine özel bir planla
  çalıştırır. Sonra değerden bağımsız bir plana geçebilir. `EXPLAIN (GENERIC_PLAN)` o planı gösterir. Test onu sınarsa,
  hangi değerle çalışırsa çalışsın kötü plan çıkmaz.
* **JDBC sürücüsü düz `Statement`'ı da "extended" protokolle gönderir.** `$1` içeren bir `EXPLAIN` o zaman reddedilir:
  "bind message supplies 0 parameters". `QueryPlan` bağlantısını `preferQueryMode=simple` ile açar.
* **Keyset sayfalama indeksin içinde arar.** `id > $1` planda `Index Cond` olarak görünür: PostgreSQL imlece doğrudan
  atlar, önceki sayfaları okuyup atmaz. `OFFSET` ile sayfalama ise atlanan satırları da okur.
* **İşaretli ve işaretsiz karşılaştırma.** `UUID.compareTo` iki yarıyı `long` olarak, işaretli karşılaştırır.
  PostgreSQL ise baytları işaretsiz karşılaştırır. UUID v7'de iki yarının işaret biti de sabittir, sonuç aynıdır. v4'te
  işaret biti rastgeledir, iki sıra ayrılır.
* **Bellekte sayfalama sessiz bir tuzaktır.** Koleksiyonu `join fetch` ile okuyan bir sorgu sayfalanırsa SQL'de
  `LIMIT` yazılamaz. Hibernate o zaman tüm satırları okur ve sayfayı bellekte keser, yalnızca bir uyarı loglar.
  Platform bunu hataya çevirdi.

## Kendin dene

Testleri çalıştırın:

```powershell
cd event-service; ./gradlew integrationTest --tests '*EventQueryPlanIT' --tests '*EventQueryCountIT' --tests '*UuidOrderIT'
```

Planı elle görün. PostgreSQL'i açın, etkinlik tablosuna uygulamanın rolüyle 100 bin satır yazın. İstatistikleri sahibiyle
güncelleyin:

```powershell
docker compose up -d --wait postgres
docker compose exec postgres psql -U event -d ticketing -c "insert into event (id, organizer_id, name, venue, starts_at, capacity, status) select uuidv7(), gen_random_uuid(), 'Deneme ' || g, 'Salon', now() + interval '30 days', 100, case when g % 5 = 0 then 'DRAFT' else 'PUBLISHED' end from generate_series(1, 100000) g"
docker compose exec postgres psql -U event_owner -d ticketing -c "analyze event.event"
```

Hibernate'in liste sorgusu, `?` yerine `$1`, `$2`, `$3` ile:

```powershell
docker compose exec postgres psql -U event -d ticketing -c "explain (generic_plan) select ee1_0.id,ee1_0.name from event ee1_0 where ee1_0.status<>'DRAFT' or ee1_0.organizer_id=`$1 or `$2=true order by ee1_0.id fetch first `$3 rows only"
```

```text
 Limit  (cost=0.42..642.91 rows=8996 width=28)
   ->  Index Scan using event_pkey on event ee1_0  (cost=0.42..6425.44 rows=89961 width=28)
         Filter: (((status)::text <> 'DRAFT'::text) OR (organizer_id = $1) OR $2)
```

Aynı sorguyu `order by ee1_0.name` ile deneyin:

```text
 Limit  (cost=7368.18..8393.46 rows=8996 width=28)
   ->  Gather Merge  (cost=7368.18..17621.09 rows=89961 width=28)
         Workers Planned: 1
         ->  Sort  (cost=6368.17..6500.46 rows=52918 width=28)
               Sort Key: name
               ->  Parallel Seq Scan on event ee1_0  (cost=0.00..2216.36 rows=52918 width=28)
                     Filter: (((status)::text <> 'DRAFT'::text) OR (organizer_id = $1) OR $2)
```

`name`'de indeks yok. PostgreSQL tüm tabloyu paralel okur (ana süreç ve bir işçi), sıralar, iki sıralı akışı birleştirir ve ancak sonra ilk
satırları verir. Maliyet 642'den 8393'e çıkar.
`EventJpaRepository`'de sorguyu böyle değiştirirseniz `EventQueryPlanIT` bu planı mesajında göstererek kırılır.

Satırları silin ve istatistikleri yeniden alın. Uygulamanın rolüyle `analyze` deneyin, sonra sahibiyle:

```powershell
docker compose exec postgres psql -U event -d ticketing -c "delete from event where name like 'Deneme %'"
docker compose exec postgres psql -U event -d ticketing -c "analyze event"         # WARNING: permission denied to analyze "event", skipping it
docker compose exec postgres psql -U event_owner -d ticketing -c "analyze event.event"
```

## Alıştırmalar

1. **N+1 yazın.** `JpaEventRepository.findAfter`'ı önce yalnızca kimlikleri okuyacak, sonra her etkinliği
   `findById` ile yükleyecek şekilde değiştirin. `EventQueryCountIT` hangi sayıyla kırılıyor? `limit=1` için neden
   2 değil de 3? (İpucu: `EventController` sonraki sayfa var mı diye kaç satır istiyor?)
2. **Küçük tablo.** `EventQueryPlanIT`'te `ROWS`'u 5 yapın. Plan ne olur? Sorgu mu kötüleşti, yoksa test mi yanlış
   bir şeyi sınıyor?
3. **`ANALYZE`'ı unutun.** `fillTheTable`'dan `TicketingPostgres.analyze` satırını silin. Plan değişiyor mu? PostgreSQL
   istatistiği olmayan bir tablonun satır sayısını nereden tahmin ediyor?
4. **Değere özel plan.** `prepare p(uuid, boolean, int) as ...` ile sorguyu hazırlayın ve
   `explain (analyze) execute p(..., true, 20)` çalıştırın. `$2 = true` (yönetici) olunca `Filter` satırı nasıl
   değişiyor? Genel planda neden değişmiyor?
5. **En kötü durum.** Satırların %99,9'unu başkasının taslağı yapın ve Zeynep olarak ilk sayfayı isteyin.
   `explain (analyze)` çıktısında "Rows Removed by Filter" kaç? Kısmi indeksle (`where status <> 'DRAFT'`) sorguyu
   nasıl yazardınız?
6. **UUID v4 ile sayfalama.** `UuidOrderIT.javaAndPostgresOrderRandomUuidsDifferently` neden kırılmıyor da geçiyor?
   Sahte depo kimliği v4 olan bir tabloyu sayfalasaydı birim testi ile uygulama hangi durumda farklı sayfa dönerdi?

## Sonraki adım

`step-02.5`: hata kataloğunun veritabanı katmanı. `error_message` tablosu, deploy etmeden mesaj ekleme ve değiştirme,
zincir: veritabanı → classpath.
