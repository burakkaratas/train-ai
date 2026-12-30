# step-15.6: Yenileme, gecikme ve bitiş

**Konu:** Zamanla ilerleyen bir durum makinesi: müşteri orada değilken para almak, alamayınca vazgeçmeyi bilmek ve haber vermek.
**ADR:** [ADR-0106](../adr/0106-uyelik-yenileme-ve-bildirimleri.md). **Issue:** #93. **Önceki:** [step-15.5](step-15.5.md).
**Sonraki:** step-15.7 (#94, üyelik ekranları ve raporları).

## Bu adımda ne yaptık?

1. **Hatırlatma:** dönem bitmeden 7 gün önce yenilemenin plan sürümü sabitlenir, ücreti e-postayla bildirilir.
2. **Yenileme:** dönem sonunda üyelik `PAST_DUE` olur ve ücreti istenir; alınınca yeni dönem başlar.
3. **Ret:** günde bir yeniden denenir, müşteri başka yöntemle ödeyebilir; 7 günde alınamazsa `EXPIRED`.
4. **Bildirimler:** `membership-notice.events`; notification-service dört yeni metni iki dilde gönderir.
5. **Smoke:** üye olan ayse'nin hoş geldin e-postası Mailpit'te.

Yeni kod yazılmayan yerler: Quartz işi, outbox, ödeme yolu, tekrar gelen olayın ayıklanması ve DLT.

## Öğrenilecekler

### Tek saat

Üyelikte beklenebilecek beş şey var, ama iş yalnızca `due_at <= now()` sorar. Neyin beklendiğini domain bilir:

```
ACTIVE     → hatırlatma, sonra dönem sonu
PAST_DUE   → yeniden deneme, sonra son ödeme anı
sonuç bekleniyor → komutu yeniden gönder (hepsinden önce)
```

Yeni bir bekleme eklemek yeni bir iş, indeks ya da sorgu istemez; `dueAt()` bir satır büyür.

### İki kopya, tek ödeme

Quartz işi cluster'da bir kopyada koşturur. Buna güvenmek yetmez: düğüm donar, başka düğüm işi devralır, ilki uyanıp sürdürür. Doğruluk
satır kilidinde ve kilitten **sonra** yapılan ikinci bakıştadır:

```
kopya 1: kilitle → vakti gelmiş → 2. dönem, ücret iste → bırak
kopya 2:    bekle ............................... → kilitle → vakti gelmemiş → dokunma
```

### Görülmeyen ücret alınmaz

"Yenilemede yürürlükteki sürüme geç" kuralı tek başına, hatırlatmadan sonra yapılan zammı müşteriye sormadan aldırır. Sürüm hatırlatma
anında üyeliğe yazılır; dönem sonunda plan yeniden okunmaz.

### Kişisel veri ve topic'in ömrü

`membership.events` sıkıştırılmıştır: her anahtarın son mesajı süresiz kalır. E-posta oraya yazılsaydı hesabı silmek yetmezdi. Bildirim
ayrı topic'tedir ve Kafka'nın saklama süresiyle kendiliğinden silinir.

## Kendin dene

Sistem açıkken ([step-15.4](step-15.4.md)'teki `A`, `JSON`, `AYSE`; ayse'nin `ACTIVE` bir üyeliği olmalı, kimliği `$ID`). Bir ay
beklemek yerine saati veritabanında geri al:

```bash
sql() { docker compose -f infra/compose.yaml exec -T postgres psql -U postgres -d reservation -c "$1"; }

# Hatırlatma: 10 saniye içinde e-posta (http://localhost:8025) ve yanıtta renewal
sql "update membership.membership set remind_at = now(), due_at = now() where id = '$ID'"
curl -s -H "$AYSE" $A/memberships/$ID | jq '{status, renewal: .renewal.number}'

# Dönem sonu: PAST_DUE, ücret alınınca yeniden ACTIVE ve yeni validUntil
sql "update membership.membership set remind_at = null, valid_until = now(), due_at = now() where id = '$ID'"
curl -s -H "$AYSE" $A/memberships/$ID | jq '{status, paymentInProgress, validUntil}'
```

Testler: `./gradlew -p membership-service integrationTest --tests '*MembershipApiIT'`.

## Kır ve gör

Her deney tek değişiklik, sonra `MembershipTest` ve `MembershipApiIT` (2026-12-30):

1. **Dönem sonunda planın yürürlükteki sürümüne geç** (`Membership.ended`). Düştü: istenen ücret 300, bildirilen 200; hatırlatmadan
   sonraki zam müşteriye sorulmadan alınırdı.
2. **Satır kilidini kaldır** (`findForUpdate`'ten `for update`). Düştü: aynı anda koşan kopyalar üç yenileme ücreti istedi, beklenen bir.
   Üçü aynı anahtarı taşıdığı için payment yine bir kez alırdı; iki savunmadan biri gitmişti.
3. **Yeniden denemede deneme sırasını artırma** (`PeriodPayment.retried`). Düştü: ikinci deneme ilkinin anahtarını taşıdı; payment eski reddi
   yinelerdi, yenileme hiç alınamazdı.
4. **Her reddi bildir** (`MembershipNotice.of`'tan ilk deneme koşulunu çıkar). Düştü: iki ret iki e-posta oldu; bir haftada yediye çıkardı.

**CI sonucu:** `dec5e12` (koşu 52714559505) yeşil. Hoş geldin e-postası smoke'ta compose'da ve kind'da doğrulandı. İlk koşu Sonar'ın kalite
kapısında düşmüştü (java:S6218, java:S1845).
