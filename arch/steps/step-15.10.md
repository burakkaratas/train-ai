# step-15.10: Saklama süresi dolan kayıtlar

**Konu:** Veriyi ne kadar tutacağını bilmek yetmez, süresi dolanı silen bir şey de gerekir. Silmenin yönü tek: hata erken değil geç silmeli.
**ADR:** [ADR-0109](../adr/0109-saklama-suresi-dolan-kayitlar.md). **Issue:** #98. **Önceki:** [step-15.9](step-15.9.md).

## Bu adımda ne yaptık?

1. **platform-starter:** günlük saklama işi (`RetentionPurge`). Sınırı, partileri ve açma kapamayı o yürütür.
2. **booking, payment, saga, membership, inventory:** tablo başına bir `RetentionRule`.
3. **booking:** `updated_at` (`V16`); süre ondan sayılır.

Silme **kapalı** gelir. Süreleri bir hukukçu onaylayınca açılır:

```yaml
reservation:
  retention:
    enabled: true
```

## Öğrenilecekler

### On yıl ne zaman başlar?

Kaydın gününden değil, takvim yılının bitişinden (TTK m.82/6). 2026'nın bütün kayıtları 1 Ocak 2037'de birlikte silinebilir. Yılın hangi
saat diliminde bittiği önemli: Türkiye'de 1 Ocak 01:00, UTC'de hâlâ 31 Aralık'tır. UTC kullanılsaydı o kayıt bir yıl erken silinirdi.

### Oluşturma anı yanıltır

Aralık'ta açılan rezervasyon Şubat'ta iade edilebilir. Süre son değişiklikten sayılır. booking bu anı tutmuyordu; var olan satırlara göçün
anı yazıldı, çünkü gerçek an bilinmiyor ve bir yıl geç silmek bir yıl erken silmekten iyidir.

### Ayar hatası veri silmemeli

`business-record-years: 1` yazmak bütün geçmişi götürürdü. Yasal alt sınırın altındaki değerle servis açılmaz.

### Boş taramayı ucuza getirmek

İş her gün çalışır, yılda bir gerçekten siler. Kimlikler UUIDv7, yani zamana göre sıralı: sorgu birincil anahtardan "sınırdan önce
oluşanlar" diye başlar. Öyle kayıt yoksa tablo okunmaz, ek indeks de gerekmez.

## Kendin dene

```bash
./gradlew -p platform-starter test --tests '*RetentionPurgeTest' integrationTest --tests '*RetentionPurgeIT'
./gradlew -p booking-service integrationTest --tests '*RetentionIT'
```

## Kır ve gör

Her deney tek değişiklik (2027-01-02), beşi de düştü:

1. **Yıl sınırını UTC yap.** `RetentionPurgeTest`.
2. **Rezervasyon değişince `updated_at`'i yazma.** `BookingVersionIT`.
3. **Açık rezervasyonu da sil.** booking `RetentionIT`.
4. **Koruma satırını (`booking_hold`) bırak.** booking `RetentionIT`.
5. **Satışı silerken slotun bağını boşaltma.** inventory `RetentionIT`; yabancı anahtar silmeyi durdurur.

**CI sonucu:** `f4e3864` (koşu 53299832105) yeşil, ilk denemede; göç ve saklama işi compose'da ve kind'da açılan servislerde.
