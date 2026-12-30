# step-15.7: Üyelik ekranları ve raporları

**Konu:** Bir özelliği üç kullanıcıya göstermek: müşteri kendininkini, sağlayıcı üyelerini, yönetici hepsini. Her biri yalnızca işine
yarayanı görür.
**ADR:** [ADR-0107](../adr/0107-uyelik-ekranlari-ve-raporlari.md). **Issue:** #94. **Önceki:** [step-15.6](step-15.6.md).
**Sonraki:** step-15.8 (#95, kişisel veri).

## Bu adımda ne yaptık?

1. **Müşteri:** planlar, üye olma, Üyeliklerim, yeniden ödeme, iptal; tutma özetinde "Üyelik indirimi".
2. **Sağlayıcı:** planlar, yeni sürüm, kapatma, planın üyeleri; raporlarda üyelik bölümü.
3. **Yönetici:** backoffice'te "Üyelikler" görünümü.
4. **reporting-service:** iki yeni topic, iki tablo, iki uç nokta: üye sayıları ve plan geliri.
5. **membership-service:** `GET /api/v1/plans/{id}/members`.
6. **Bulunan hata:** etkinlik sayfası tutmanın toplamını liste fiyatından kendisi hesaplıyordu. step-15.5'ten beri indirimli tutar
   sunucudan geliyordu, ama ekranda görünmüyordu.

Yeni kod yazılmayan yerler: toplu dinleyici, DLT, satır politikası, rapor önbelleği, ödeme yöntemi seçimi ve 202 + sorgu kalıbı.

## Öğrenilecekler

### Tek satırdan geçmiş

Üye sayısı için her değişikliği saklamak gerekmez. Üyelik bir aralıktır; başı ve sonu satırdaysa geçmişin her anı sorulabilir:

```
            10 Aralık            20 Aralık
üye A   ───────┼────────────┤        │        başta üye, dönemde ayrıldı  → pay ve payda
üye B   ───────┼────────────────────┼──────   başta üye, sürüyor         → payda
üye C          │   ├────────┤       │        dönemde geldi ve gitti     → "ayrılan"da, oranda yok
```

Saklanmayan şey aradaki durumlardır: C'nin ücreti bir ara gecikmiş miydi, bu tablodan bilinmez.

### Sıfır ile bilinmeyen

Başta üyesi olmayan planın ayrılma oranı 0 değil, yoktur. Payda sıfırken 0 yazmak "kimse ayrılmadı" demektir. API `null` döner, ekran
"Dönem başında üye yoktu" yazar.

### Ne göstermediğimiz

Sağlayıcının üye listesinde ad ve e-posta yok. Sonradan gizlemek değil, hiç göndermemek: alan yanıtta olsa ekranda çizilmese bile
sağlayıcıya ulaşmış olurdu. Hesap silmenin (step-15.8) temizleyeceği yer de böylece azalır.

### Tutar tek yerde hesaplanır

Ekran toplamı kendisi hesaplarsa sunucunun kuralı değiştiğinde sessizce yanlış kalır. Artık ödenecek tutar yanıttan okunur; ekranın
hesabı yalnızca indirim satırındadır ve sunucu gibi iki haneye yuvarlanır (33,333 ile 33,33'ün farkı indirim değildir).

## Kendin dene

Sistem açıkken (`docker compose -f infra/compose.yaml -f infra/compose.apps.yaml up -d --wait`):

1. http://localhost:8088/provider/plans: `orhan` / `test` ile plan aç, indirim ver.
2. Başka bir tarayıcı profilinde `ayse` ile http://localhost:8088/plans: üye ol. Önce "Bakiyesi yetersiz kart"ı dene.
3. orhan'ın bir etkinliğinde yer tut: özette indirim satırı ve indirimli toplam.
4. orhan'da planın sayfası ve Raporlar: üye numarasıyla listede; en çok bir dakika içinde raporda.
5. `zeynep` ile orhan'ın planının adresini aç: plan görünür (herkese açık), üyeleri görünmez.
6. http://localhost:8087/backoffice/memberships: `ada` / `test`.

```bash
cd web && pnpm e2e -- membership.spec.ts
```

## Kır ve gör

Her deney tek değişiklik (2026-12-30):

1. **Ayrılma oranının payına dönemde gelip gidenleri de kat** (`ClickHouseMembershipReadModel`). Düştü: `MembershipReportIT`, oran 0,25
   yerine 0,5.
2. **`membership_current`'ın satır politikasını her satıra aç** (`V14`). Düştü: `RowPolicyIT`, iki test; sağlayıcı ötekinin satırını da
   okudu.
3. **Üye listesinden sahiplik denetimini kaldır** (`MembershipService`). Düştü: `MembershipApiIT`, 404 yerine 200.
4. **Tutma özetinde toplamı yine ekranda hesapla** (`event.tsx`). Düştü: ₺1.350,00 beklenirken ekranda ₺1.500,00.

Kendiliğinden kırılan bir test de öğretti: `MembershipQueryPlanIT` ilk halinde 20.000 üyeliği tek plana yazıyordu. Planlayıcı yeni indeksi
kullanmadı ve haklıydı; her satır aynı plandaysa birincil anahtarı geriye taramak aynı sayfayı bulur. Plan testi, verinin dağılımı
gerçeğe benziyorsa bir şey kanıtlar.

**CI sonucu:** `d8973a4` (koşu 52740349213) yeşil: Playwright akışı, axe ve üyelik raporu smoke'u (compose ve kind). kind işi ikinci
denemede geçti; nedeni ve düzeltmesi ADR-0107'nin Doğrulama bölümünde.
