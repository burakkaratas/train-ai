# step-02.1: PostgreSQL, servis başına şema

Karar: [ADR-0022](../adr/0022-postgresql-servis-basina-sema.md)

## Bu adımda ne yaptık?

step-02 veritabanını getiriyor; altı alt adımın ilki veritabanının kendisi. Henüz tablo yok: bu adım sunucuyu,
servislerin verisinin nasıl ayrıldığını ve servislerin nasıl bağlandığını kuruyor. Tablolar göçlerle (step-02.2),
kalıcılık kodu step-02.3'te gelir.

```text
compose.yaml                       postgres: PostgreSQL 18.7, localhost:5432, veritabanı "ticketing"
postgres/init/10-service-schemas.sh  her servise bir rol ve o role ait şema; başka şemaya erişim yok
platform-starter/
├── .../persistence/PersistenceDefaultsEnvironmentPostProcessor   bağlantı varsayılanları
└── src/testFixtures/
    ├── TicketingPostgres                              testlerde PostgreSQL (aynı hazırlık betiği)
    ├── TicketingPostgresContextCustomizerFactory      her Spring testine kendiliğinden
    └── AbstractPostgresIsolationIT                    veritabanı sınırının testi
build-logic/.../ticketing.persistence.gradle.kts      JDBC + sürücü; dört servis uygular
<servis>/src/main/resources/application.yaml          ticketing.persistence.schema: <servis>
```

1. **Tek veritabanı, servis başına rol ve şema.** `event` rolü yalnızca `event` şemasının sahibidir. `booking`'in
   tablosunu okumaya ya da public'e yazmaya çalışınca `permission denied for schema` alır.
2. **Servis yalnızca şemasının adını verir.** Adres, kullanıcı, şema ve havuz adı platform-starter'dan gelir.
   Üretimde `SPRING_DATASOURCE_URL` ve `SPRING_DATASOURCE_PASSWORD` ortamdan; parola varsayılanı yalnızca `local`
   profilinde.
3. **Dört servis, gateway yok.** Gateway durumsuz kalır.
4. **Testler hiçbir şey yazmaz.** Veritabanı olan servisin her Spring testi aynı hazırlık betiğiyle açılmış bir
   PostgreSQL container'ına, servisin kendi rolüyle bağlanır.

## Öğrenilecekler

* **Sınırı veritabanı zorlasın.** "Servisler birbirinin tablosunu okumaz" kuralı belgede kalırsa ilk acil işte
  çiğnenir. Rol ve şema yetkisiyle yanlış sorgu çalışmaz; sınırın kendisi de testli.
* **`search_path` ve `$user`.** PostgreSQL'in varsayılan arama yolu `"$user", public`. Rolün adı şemanın adıyla
  aynıysa tablo adını şemasız yazmak kendi şemasına gider. PostgreSQL belgesi bunu "güvenli şema deseni" diye anlatır.
* **PostgreSQL 15'te değişen varsayılan.** Eskiden herkes public şemasına tablo açabilirdi; 15'ten beri açamaz.
  Ama bakım veritabanına (`postgres`) bağlanma hâlâ herkese açık: bunu ancak denerken gördük ve kapattık.
* **Testteki kullanıcı, üretimdeki kullanıcı olsun.** Hazır entegrasyonlar (`@ServiceConnection`) container'ın
  yönetici kullanıcısıyla bağlanır; yetki hatası testte görünmez. Burada test, servisin rolüyle bağlanır.
* **Bir testin işe yaradığını görmenin yolu onu kırmaktır.** Hazırlık betiğine geçici bir `GRANT` eklendiğinde
  `cannotWriteToPublic` kırıldı.

## Kendin dene

```powershell
docker compose up -d --wait postgres
docker compose logs postgres | Select-String "10-service-schemas|CREATE|GRANT"
```

Servis rolüyle bağlanın (host'tan, port üzerinden; parola rolün adı):

```powershell
docker run --rm -it -e PGPASSWORD=event postgres:18.7 psql -h host.docker.internal -U event -d ticketing
```

```sql
select current_user, current_schema();      -- event | event
create table t (id int);                     -- çalışır: kendi şeması
create table booking.t (id int);             -- ERROR: permission denied for schema booking
create table public.t (id int);              -- ERROR: permission denied for schema public
drop table t;
```

Servisi çalıştırın ve sağlık denetiminde veritabanını görün:

```powershell
cd booking-service; ./gradlew bootRun
# başka bir terminalde
curl http://localhost:8082/actuator/health      # {"status":"UP"}
docker compose stop postgres                     # birkaç saniye sonra: {"status":"DOWN"}
docker compose start postgres
```

Hazırlık betiğini değiştirdiyseniz yeniden çalışması için veri klasörünü silin: `docker compose down -v postgres`.

> **Bilinen:** Kökteki `buildAll` beş servisi paralel derler. Bunlar Keycloak ve PostgreSQL container'larını da birlikte
> açar. Az belleği olan bir makinede bu "paging file is too small" ya da "Could not find a valid Docker environment"
> hatasıyla kırılabilir. Kırılan projeyi tek başına derleyin (`cd payment-service && ./gradlew build`). CI'da her proje
> ayrı makinede çalışır.

## Alıştırmalar

1. **Yetkiyi bozun.** `postgres/init/10-service-schemas.sh`'a geçici olarak `GRANT USAGE ON SCHEMA booking TO event;`
   ekleyin ve `cd event-service && ./gradlew integrationTest --tests '*PostgresIsolationIT'` çalıştırın. Hangi test
   kırılıyor, neden yalnızca o? (`USAGE` şemaya erişim, `CREATE` tablo açma yetkisidir.)
2. **Parolasız üretim.** `bootRun` yerine `java -jar build/libs/booking-service-*.jar` ile, profil vermeden açın.
   Neden bağlanamıyor? `SPRING_DATASOURCE_PASSWORD=booking` ile tekrar deneyin.
3. **Yanlış şema adı.** `application.yaml`'da şemayı `Booking` yapın. Uygulama nasıl bir hatayla açılmıyor? PostgreSQL
   tırnaksız `Booking`'i hangi ada çevirir?
4. **Gateway.** api-gateway'in testleri neden PostgreSQL container'ı başlatmıyor? Hangi satır buna karar veriyor?
5. **Ayrı sunucu.** booking'i üretimde ayrı bir PostgreSQL sunucusuna taşımak için neleri değiştirmek gerekir?
   Hangilerini değiştirmek gerekmez?
6. **Tek container, dört servis.** event-service'te uzun süren bir sorgu (`select pg_sleep(60)`) diğer servisleri
   nasıl etkileyebilir? Ayrı sunucu bunu nasıl değiştirir?

## Sonraki adım

`step-02.2`: şema göçleri (Flyway). Tablolar sürümlü SQL dosyalarıyla açılır; her servisin göç geçmişi kendi
şemasında.
