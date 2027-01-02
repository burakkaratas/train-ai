# step-15.9: Daraltma: kullanılmayan e-posta ve dil sütunları

**Konu:** Genişlet/daralt'ın ikinci yarısı. Sütunu kaldırmak, içindeki veriyi diskten silmek demek değildir.
**ADR:** yeni yok; [ADR-0108](../adr/0108-kisisel-veri-ve-hesap-silme.md) güncellendi. **Issue:** #97. **Önceki:** [step-15.8](step-15.8.md).

## Bu adımda ne yaptık?

1. **booking** (`V15`) ve **membership** (`V7`): `contact_email` ve `contact_locale` kalktı.
2. **Testler** (`DataMigrationIT`, iki serviste): sütun yok, eski podun geçişte yazdığı adres diskteki satırda da yok.

## Öğrenilecekler

### Neden iki sürüm?

Göç yeni sürümün ilk podunda çalışır, eski podlar o sırada hâlâ yazar. Sütun aynı sürümde kalksaydı eski podun her yazması düşerdi.
step-15.8 sütunu kullanmayı bıraktı, bu sürüm kaldırır.

### `drop column` veriyi silmez

PostgreSQL satırları yeniden yazmaz, sütunu yalnızca gizler. Değer sorguda görünmez ama satırın baytlarında durur; veritabanı dosyasında ve
yedekte okunabilir. Bu yüzden göç önce değeri boşaltır, sonra sütunu kaldırır. Test `pageinspect` eklentisiyle ham satıra bakar.

`update` de eski satırı hemen silmez, ölü satır olarak bırakır; onu `vacuum` temizler. Küçük tabloda autovacuum uzun süre çalışmayabilir, bu
yüzden dağıtımdan sonra elle çalıştırılır.

### Kilidi bekleyen `alter table` herkesi bekletir

`alter table` uzun bir sorgunun arkasında beklerse, ardından gelen bütün sorgular da onu bekler. `lock_timeout = '5s'` beklemeyi sınırlar:
göç geri alınır, pod yeniden açılınca tekrar dener.

## Dağıtım

**Önce:** step-15.8'den eski pod kalmamalı; o sürüm atlanarak bu sürüme geçilmez.

**Sonra**, booking ve membership veritabanlarında:

```sql
vacuum booking;      -- membership'te: vacuum membership;

-- Gönderilememiş eski olaylar e-posta taşıyabilir, temizlik işi onları silmez (ADR-0108). Beklenen: 0 satır.
select id, topic, event_type, created_at, error from outbox_event
 where failed_at is not null and position('@'::bytea in payload) > 0;
```

Satır çıkarsa: nedeni giderilmiş olsa da yeniden gönderilmez, adres Kafka'ya yazılırdı. Olayın etkisine bakılır, satır silinir.

## Kendin dene

```bash
./gradlew -p booking-service integrationTest --tests '*DataMigrationIT'
./gradlew -p membership-service integrationTest --tests '*DataMigrationIT'
```

## Kır ve gör

**Göçten `update`'i çıkar, yalnızca sütunu kaldır** (2027-01-02). İki servisin `DataMigrationIT`'i de düştü: sütun yoktu, e-posta hâlâ
diskteki satırdaydı.

**CI sonucu:** `451e897` (koşu 53290395103) yeşil.
