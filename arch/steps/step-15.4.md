# step-15.4: Üye olma ve ücret

**Konu:** Var olan bir servise ikinci bir iş vermek: payment artık üyelik ücretini de alır, rezervasyon tarafı bunu fark etmez.
**ADR:** [ADR-0104](../adr/0104-uyelik-ve-ucreti.md). **Issue:** #91. **Önceki:** [step-15.3](step-15.3.md).
**Sonraki:** step-15.5 (#92, rezervasyona etkisi).

## Bu adımda ne yaptık?

1. **payment'ın konusu:** `PaymentSubject` (rezervasyon ya da üyelik dönemi), üç parçalı göç (V8, V9, V10).
2. **Ücretin yolu:** `membership-payment.commands` ve `membership-payment.events`; iki yönde sözleşme testi.
3. **Üyelik:** durum makinesi, `POST /api/v1/memberships`, `/{id}/payment`, `/{id}/cancel`, listeleme ve okuma.
4. **Saat:** `MembershipDeadlineJob`; ödeme komutunu yeniden gönderir, ödenmeyen üyeliği düşürür, dönemi biteni kapatır.
5. **`membership.events`:** üyeliğin son hali, sıkıştırılmış topic'te (step-15.5'te inventory okuyacak).
6. **Smoke:** ret, yeniden ödeme, ikinci üyelik 409, iptal.

Yeni kod yazılmayan yerler: outbox, DLT, idempotency anahtarı ve zamanlayıcı platformdan.

## Öğrenilecekler

### Parayı bir kez almak

Tekrar her katmanda olabilir: müşteri iki kez basar, Kafka mesajı yeniden verir, zamanlanmış iş komutu yeniden gönderir. Hiçbiri tek
yerde durdurulamaz. Her biri kendi katmanında durur:

```
istek   → Idempotency-Key            aynı yanıt
üyelik  → membership_open_key        bir açık üyelik
komut   → payment.request_key        aynı sonuç yeniden yayınlanır
dönem   → payment_active_membership  bir etkin ödeme
sonuç   → durum makinesi             ACTIVE üyelikte yok sayılır
```

### Ret ile alınan para aynı kurala uymaz

Müşteri iki kez dener. İlk denemenin reddi Kafka'dan ikinci kez gelirse, süren ikinci deneme "reddedildi" görünür. Bu yüzden ret yalnızca
süren denemenin anahtarını taşıyorsa sayılır. Para alındıysa anahtara bakılmaz: hangi denemede alındığı müşteri için fark etmez, yok
sayılırsa ödediği üyelik açılmaz.

### `NOT NULL`'u gevşetmek

`booking_id` artık boş olabilir, ama boş olmasının anlamı "üyelik ücreti" olmalı. `CHECK` bunu söyler:

```sql
num_nonnulls(booking_id, membership_id) = 1
```

Dolu tabloda kısıt iki göçte gelir. `NOT VALID` yeni satırları hemen denetler, eskileri taramaz; `VALIDATE` tarar ama yazmayı
kilitlemez. Aynı göçte olsalardı ilkinin güçlü kilidi tarama bitene kadar tutulurdu.

### Başka bir okuyucu: mutabakat

Reporting her gün payment'ın toplamını kendi kopyasıyla karşılaştırır ([ADR-0087](../adr/0087-okuma-modeli-tazelik-ve-mutabakat.md)).
Üyelik ücretinin olayı reporting'e gitmediğinden toplamda sayılsaydı mutabakat her gün sapma bildirirdi. Tabloya yeni tür satır eklemek,
o tabloyu okuyan her sorguyu gözden geçirmeyi gerektirir.

## Kendin dene

```bash
docker compose -f infra/compose.yaml up -d --wait
(cd payment-service && ./gradlew bootRun) &
cd membership-service && ./gradlew bootRun
```

```bash
token() { curl -s -d grant_type=password -d client_id=reservation-dev-cli -d username=$1 -d password=test \
  http://localhost:8180/realms/reservation/protocol/openid-connect/token | jq -r .access_token; }
A=http://localhost:8089/api/v1; JSON='Content-Type: application/json'
PLAN=$(curl -s -H "Authorization: Bearer $(token orhan)" -H "$JSON" $A/plans \
  -d '{"name":"Altın","terms":{"amount":149.90,"currency":"TRY","periodMonths":1,"discountPercent":10}}' | jq -r .id)
AYSE="Authorization: Bearer $(token ayse)"
ID=$(curl -s -H "$AYSE" -H "$JSON" -H 'Idempotency-Key: uye-1' $A/memberships \
  -d "{\"planId\":\"$PLAN\",\"planVersion\":1,\"paymentMethod\":\"card-insufficient\"}" | jq -r .id)
sleep 2; curl -s -H "$AYSE" $A/memberships/$ID | jq '{status, paymentFailure}'     # PENDING_PAYMENT, INSUFFICIENT_FUNDS
curl -s -H "$AYSE" -H "$JSON" -H 'Idempotency-Key: ode-1' $A/memberships/$ID/payment -d '{"paymentMethod":"card"}' > /dev/null
sleep 2; curl -s -H "$AYSE" $A/memberships/$ID | jq '{status, validUntil}'         # ACTIVE
curl -s -X POST -H "$AYSE" $A/memberships/$ID/cancel | jq '{status, cancelRequestedAt}'   # hâlâ ACTIVE
```

Testler: `./gradlew -p membership-service integrationTest --tests '*MembershipApiIT'` ve
`./gradlew -p payment-service integrationTest --tests '*MembershipPaymentsIT'`.

## Kır ve gör

Her deney tek değişiklik, sonra yanındaki test (2026-12-29):

1. **Günlük toplamdan `booking_id is not null` koşulunu çıkar** (`DailyTotalsIT`). Düştü: alınan ödeme 2 yerine 3; mutabakat sapma
   bildirirdi.
2. **`membership_open_key`'i tekil olmaktan çıkar** (`MembershipApiIT`). Düştü: aynı anda gelen altı istek altı üyelik açtı, altı ücret
   istedi (`202, 202, 202, 202, 202, 202`).
3. **Anahtardan deneme sırasını çıkar** (`MembershipApiIT`). Düştü: yeniden deneme ilk denemenin anahtarını taşıdı; payment eski reddi
   yinelerdi, müşteri hiç ödeyemezdi.
4. **`paymentFailed`'da anahtar denetimini kaldır** (`MembershipApiIT`). Düştü: `INSUFFICIENT_FUNDS`, beklenen
   `provider-unreachable`; ilk denemenin tekrar gelen reddi süren ikinci denemeyi bitirdi.

Dördüncü deney önce **düşmedi**. Test gecikmiş retten sonra parayı alıyordu ve alınan para her durumda üyeliği başlatıyor: bozuk kod da
doğru yerde bitiyordu. Şimdi ikinci deneme farklı bir nedenle bitiyor; bozuk kodda müşteri ilk denemenin nedenini görür. Son durumu
doğru olan bir test, yolun doğru olduğunu kanıtlamaz.

**CI sonucu:** `75f01ef` smoke'un outbox denetiminde düştü (dört yayıncı bekleniyordu, `membership-service` beşinci); `201cd08`
(koşu 52549804003) yeşil. Üyelik senaryosu smoke'ta compose'da ve kind'da geçti.
