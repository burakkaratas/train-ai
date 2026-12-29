# step-15.5: Üyeliğin rezervasyona etkisi

**Konu:** Başka bir servisin verisini yerel kopyadan kullanmak ve fiyatı müşterinin gördüğü anda sabitlemek.
**ADR:** [ADR-0105](../adr/0105-uyeligin-rezervasyona-etkisi.md). **Issue:** #92. **Önceki:** [step-15.4](step-15.4.md).
**Sonraki:** step-15.6 (#93, yenileme, gecikme ve bildirimler).

## Bu adımda ne yaptık?

1. **Yerel kopya:** inventory `membership.events`'i dinler; `membership` tablosu yalnızca daha yeni sürümle güncellenir (V15, V16).
2. **İndirim:** tutar üç ayırma türünde tutmayla saklanır; teklif, rezervasyon ve satış onu kullanır. Tutma yanıtında `price` var.
3. **Erken erişim:** etkinlikte `saleOpensAt`, kiralık kaynakta `horizonDays`; ikisi de isteğe bağlı.
4. **Kota:** müşterinin bir sağlayıcıdaki açık tutmaları Redis'te sayılır; taban 20, plan yükseltir.
5. **Sözleşme ve smoke:** `membership.events` için iki yönde sözleşme testi; smoke üyenin %10 indirimini tutmadan rapora kadar izler.

## Öğrenilecekler

### Kopya, saat ve sürüm

Kopya iki soruyu olaysız yanıtlar. "Süresi doldu mu?" sorusunu saat yanıtlar: bitiş olayı gecikse de `valid_until` geçince avantaj biter.
"Bu olay eski mi?" sorusunu sürüm yanıtlar: koşul yazmanın içindedir, iki kopya aynı anda işlese de eski sürüm yenisini ezemez.

```sql
on conflict (id) do update set ... where membership.version < excluded.version
```

### Fiyat ne zaman belli olur?

```
tut (10:00)      üyelik biter (10:03)      öde ve onayla (10:05)
675 TRY sabit                              ödenen 675, satılan 675
```

Slot ve adet satışı fiyatı eskiden onayda yeniden hesaplıyordu. Liste fiyatı değişmediği için fark görünmüyordu; zamana bağlı ilk kural
olan üyelik bunu açığa çıkarır. Hesap bir kez, tutmada yapılır; sonrası okumadır.

### İki sayaç neden tek betikte değil?

Slot tutmasının anahtarı `{etkinlik}`, kotanınki `{müşteri:sağlayıcı}` ile etiketli. Redis Cluster'da bunlar farklı düğümlerde olabilir;
tek Lua betiği ikisine birden dokunamaz. Bu yüzden sıra önemli: önce kotadan yer ayrılır, tutma olmazsa geri verilir. Ters sırada kotası
dolmuş müşteri slotu bir an başkasına kapatırdı.

### Sürümler bir arada

Dağıtım sürerken eski pod tutarı olmayan tutma yazar. Yeni pod onu reddetmez, bugünkü liste fiyatını hesaplar. Tutmalar 10 dakika yaşadığı
için bu yol dağıtımdan kısa süre sonra kendiliğinden kullanılmaz olur.

## Kendin dene

Sistem açıkken ([step-15.4](step-15.4.md)'teki `A`, `JSON`, `AYSE`; ayse orhan'ın %10'luk planında `ACTIVE` olmalı):

```bash
curl -s -H "$AYSE" -H "$JSON" $A/events/$EVENT/sections/SAHA/holds -d '{"quantity":2}' | jq .price    # 2 x 300 yerine 540
```

Testler: `./gradlew -p inventory-service integrationTest --tests '*MembershipHoldIT'`.

## Kır ve gör

Her deney tek değişiklik, sonra `MembershipHoldIT` (2026-12-29):

1. **Süre denetimini kaldır** (`Membership.benefitsAt` ve kopyanın sorgusu). Düştü: üyelik bittikten sonraki tutma 270, beklenen 300;
   bitiş olayı gelmediği için avantaj sürdü.
2. **Slot satışında sabit tutarı yok say** (`SlotSale.priceOf`). Düştü: teklif 1500, beklenen 1350; müşteri tutmada gördüğünden fazlasını
   öderdi.
3. **Saymayı betikten ayır** (`RedisHoldQuota`: önce `ZCARD`, sonra ekleme). Düştü: aynı anda gelen on isteğin onu da tuttu, beklenen 2;
   hepsi kotayı boş gördü.
4. **Sürüm koşulunu çıkar** (`where membership.version < excluded.version`). Düştü: 300, beklenen 240; geç gelen 4. sürüm 5'i ezdi.

Dördüncü deney önce **düşmedi**. Test 5, 4 ve 6. sürümleri gönderiyordu: 6 doğru değeri yeniden yazıp 4'ün hasarını örtüyordu. Şimdi sırayı
başka bir üyeliğin olayı işaretliyor ve bozuk değer yerinde kalıyor. "İşlendi mi?" sorusunu yanıtlayan işaret, ölçülen veriye dokunmamalı.

## Ölçüm

Aynı anda 150 tutmada p95 çoğu turda 1,4 ile 1,8 kat arttı (aynı slot: 434 → 618 ms, üçüncü tur); eşik 1500 ms. Tablo ve yorum
[ADR-0105](../adr/0105-uyeligin-rezervasyona-etkisi.md)'in Doğrulama bölümünde.

**CI sonucu:** `f73a0a3` (koşu 52575432400) yeşil. İndirimli üye senaryosu smoke'ta compose'da ve kind'da geçti.
