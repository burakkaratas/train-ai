# step-15.8: Kişisel veri, hesap silme ve dışa aktarma

**Konu:** Kişisel veriyi silebilmek. Silmenin zor yanı silmek değil, verinin nerelere kopyalandığını bilmektir; en kolay silinen kopya hiç
yazılmamış olandır.
**ADR:** [ADR-0108](../adr/0108-kisisel-veri-ve-hesap-silme.md). **Issue:** #95. **Önceki:** [step-15.7](step-15.7.md).

## Bu adımda ne yaptık?

1. **notification-service:** alıcının adresini ve dilini gönderirken Keycloak'tan okur.
2. **booking ve membership:** e-posta ve dil tablolardan ve olaylardan çıktı; eski değerleri göç siler.
3. **platform-starter:** denetim kaydına e-posta biçimindeki ad yerine kullanıcı kimliği yazılır.
4. **Keycloak:** kayıtta koşulların kabulü zorunlu, kabul anı saklanır.
5. **membership-service:** `GET` ve `DELETE /api/v1/account`, silmeyi yürüten iş.
6. **Müşteri uygulaması:** Hesabım: kişisel veri, indirme, silme.

## Öğrenilecekler

### Kopyayı silmek yerine kopyalamamak

Kafka'da tek kayıt silinemez. Olay e-posta taşıyorsa silme ancak süreyle olur. Olay yalnızca `customerId` taşırsa Keycloak'taki tek satır
silinince bütün olaylar kimsesiz kalır. Bedeli: bildirim gönderirken Keycloak'a ulaşmak gerekir.

### Üç yerde olan iş tek işlem olamaz

```
istek satırı ──► açık üyelikler biter ──► Keycloak kullanıcısı silinir ──► istek tamamlandı
                 (ücret sürüyorsa bekle)   (404: zaten silinmiş)
```

Her parça tekrarlanabilir, yarıda kalan istek baştan yürür. Sıra önemli: kullanıcı önce silinseydi, arada düşen iş sahibi olmayan ve her ay
ücret isteyen bir üyelik bırakırdı.

### Silinmiş kullanıcının token'ı

Servisler token'ı imzasıyla doğrular, Keycloak'a sormaz. Kullanıcı silinince token 5 dakika daha geçerlidir. Bu yüzden silme isteğinin
satırı kalır ve üye olmayı engeller.

### Zorunlu kutu, kayıt demek değil

Koşul kutusu işaretlenmeden hesap açılmıyordu, form testi yeşildi. Ama Keycloak kabul anını yalnızca `TERMS_AND_CONDITIONS` eylemi
açıksa yazar; kapalıydı ve hiçbir şey saklanmıyordu. Dışa aktarma alanı boş gelince görüldü. Kuralın çalıştığını değil, kaydın var
olduğunu sınamak gerekir.

## Kendin dene

Realm değişti ve yalnızca boş Keycloak'a yüklenir. Önce yereldeki Keycloak veritabanını sıfırla (yerelde kaydolmuş kullanıcılar gider):

```bash
docker compose -f infra/compose.yaml -f infra/compose.apps.yaml down
docker volume ls | grep keycloak-db-data   # adını gör, sonra: docker volume rm <ad>
docker compose -f infra/compose.yaml -f infra/compose.apps.yaml up -d --wait
```

1. http://localhost:8088: "Kayıt ol". Kutuyu işaretlemeden dene; sonra işaretle. Doğrulama e-postası http://localhost:8025'te.
2. Bir plana üye ol, Hesabım'dan verini indir.
3. Hesabını sil, 10 saniye kadar sonra aynı e-postayla girmeyi dene.
4. `orhan` / `test` ile silmeyi dene: sağlayıcı olduğu için reddedilir.

```bash
./gradlew -p membership-service integrationTest --tests '*AccountApiIT'
./gradlew -p platform-starter integrationTest --tests '*SelfRegistrationIT'
cd web && pnpm e2e -- account.spec.ts
```

## Kır ve gör

Her deney tek değişiklik (2027-01-02):

1. **Ücretin sonucu beklenirken de sil** (`AccountService`). Düştü: `AccountApiIT`.
2. **Silinmesi istenmiş hesap yeni üyelik açabilsin** (`MembershipService`). Düştü: `AccountApiIT`.
3. **E-postayı eski sürümün podu gibi `membership.contact_email`'e yaz.** Düştü: `AccountApiIT`. Test sütun adı saymaz, şemadaki her
   tablonun her satırında e-postayı arar.
4. **Realm'de `TERMS_AND_CONDITIONS` eylemini kapat.** Düştü: `SelfRegistrationIT`; onay kutusu hâlâ zorunluydu.

Önceki parçanın deneyleri (2026-12-30): Keycloak'ın 404'ü "hesap yok" sayılmazsa, her hata "hesap yok" sayılırsa ve
`kc-admin-api` kapsamı istenmezse notification-service testleri düşer; prod'da sabit Admin API adresi `check-charts.sh`'te düşer.

**CI sonucu:** `7eecf4a` (koşu 53276059185) yeşil, ilk denemede: hesap silme akışı Playwright'ta, hesap uçları smoke'ta; ikisi de compose'da ve
kind'da.
