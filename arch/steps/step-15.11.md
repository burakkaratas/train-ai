# step-15.11: Silinen üyeliğin olayı Kafka'da kalmasın

**Konu:** Kaydı tablodan silmek yetmez; olay olarak yayınlandıysa kopyaları da vardır. Sıkıştırılmış topic'te silmenin yolu tombstone'dur.
**ADR:** [ADR-0109](../adr/0109-saklama-suresi-dolan-kayitlar.md) (güncelleme). **Issue:** #99. **Önceki:** [step-15.10](step-15.10.md).

## Bu adımda ne yaptık?

1. **platform-starter:** outbox boş değer de gönderir. `RetentionRule.withTombstones`, silinen her satır için silme mesajı yazar.
2. **membership:** üyeliğin saklama kuralı `membership.events`'e silme mesajı bırakır.
3. **inventory:** boş değer gelince üyeliği kopyasından siler.
4. **reporting:** boş değeri atlar. Rapor satırında müşteri kimliği yok, geçmiş raporlar değişmez.
5. **Topic:** Kafka en geç 7 gün sonra sıkıştırmaya başlar. Ayar, önceden açılmış topic'e de uygulanır.

Saklama işi hâlâ **kapalı**; açılması için sürelerin hukukçu onayı gerekir.

## Öğrenilecekler

### Tombstone nedir?

`membership.events` sıkıştırılmış bir topic'tir: Kafka her anahtarın son mesajını süresiz tutar. Aynı anahtara boş değer yazılınca son
mesaj "silindi" olur; sıkıştırma önce eski olayları, bir gün sonra boş mesajı da kaldırır. Topic'i baştan okuyan servis ya hiçbir şey
görmez ya da önce üyeliği, sonra silindiğini görür. İki durumda da üyelik geri gelmez.

### Silme ve mesaj tek cümlede

```sql
with gone as (delete from membership where ... returning id)
insert into outbox_event (...) select ... from gone
```

Ayrı işlemlerde olsaydı arada düşen pod üyeliği siler, mesajı hiç göndermezdi. Bir daha da bulunamazdı, çünkü satır artık yok.

### Boş değer iki anlama gelebilir

Okunamayan (bozuk) olayın değeri de dinleyicide boş görünür; farkı başlıktaki hatadır. Ayırmayan tüketici bozuk bir mesajla geçerli bir
üyeliği silerdi. inventory'de ayrımı Spring Kafka dinleyiciden önce yapar, reporting'de `EventBatch`.

### Sıkıştırma kendiliğinden gelmeyebilir

Kafka varsayılanda topic'in yarısı eskiyince sıkıştırır. Yılda bir silinen kayıt için bu eşik hiç dolmayabilir. `max.compaction.lag.ms`
süreye bağlar. Kafka yazılmakta olan son dosyayı (segment) sıkıştırmaz; yenisine ancak yeni bir mesaj gelince geçer. Hiç yazılmayan
bölümde eski olay bu yüzden daha uzun kalabilir.

## Kendin dene

```bash
./gradlew -p platform-starter integrationTest --tests '*OutboxRelayIT'
./gradlew -p membership-service integrationTest --tests '*RetentionIT'
./gradlew -p inventory-service integrationTest --tests '*MembershipHoldIT'
```

## Kır ve gör

Her deney tek değişiklik (2027-01-02), altısı da düştü:

1. **Yayınlayıcı boş yükü olay gibi okusun.** `OutboxRelayIT`; satır kenara konur, mesaj gitmez.
2. **Silerken mesajı yazma.** membership `RetentionIT`.
3. **Sıkıştırmanın süre sınırını kaldır.** `ReservationTopicsTest`.
4. **inventory boş değeri yok saysın.** `MembershipHoldIT`; kopya kalır.
5. **reporting boş değeri bozuk saysın.** `ReadModelIngestIT`; silme mesajı DLT'ye düşer.
6. **reporting başlıktaki hataya bakmadan atlasın.** `EventBatchTest`; bozuk olay sessizce kaybolur.
