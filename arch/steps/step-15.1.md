# step-15.1: Üyelik kararı

**Konu:** Üyeliğin sahibi, kayıt yolu, servis, indirimin yeri ve ücret; kod yok.
**ADR:** [ADR-0101](../adr/0101-uyelik-modeli.md). **Issue:** #88 (üst issue #47). **Önceki:** [step-17.6](step-17.6.md).
**Sonraki:** step-15.2 (#89, kayıt).

## Bu adımda ne yaptık?

Önce tarama: üyelikle ilgili kod yok; outbox, Quartz, Avro olayları, bildirim ve sahiplik modeli hazır. Eksik olan kayıt akışı,
plan ve üyelik kaydı, üyeliğin fiyata ve kotaya etkisi, üyelik ücreti.

1. **Sahip:** planı sağlayıcı tanımlar. İndirimi veren, bedelini de öder.
2. **Kayıt:** Keycloak self-registration. Kişisel veri Keycloak'ta kalır.
3. **Servis:** ayrı `membership-service`; planlar sürümlü.
4. **Etki:** inventory üyeliğin yerel kopyasını tutar, bitişi saatle denetler, indirimi tutma anında sabitler.
5. **Ücret:** payment'tan, ayrı komut ve olay şemalarıyla.
6. step-15.2…15.8'in kapsamları kesinleşti (#89…#95).

## Öğrenilecekler

### Fiyat neden tutma anında sabitlenir?

Slot ve adet satışı bugün fiyatı onayda yeniden hesaplıyor. Etkinliğin fiyatı değişmediği için sonuç hep aynı. İndirim ise zamana
bağlı: üyelik 12:00'de bitiyorsa, 11:58'de indirimli tutan müşteri 12:03'te onaylandığında satış indirimsiz tutarı yazar. Müşterinin
ödediği ile satış kaydı ayrışır. Aralık tutması bunu zaten doğru yapıyor: fiyat tutmada duruyor.

### Bitiş neden olayla beklenmez?

"Üyelik bitti" olayı gecikebilir. Kopya bitiş anını (`validUntil`) taşırsa kural yalnızca saate bakar. Olay kaybolsa da süresi dolan
üyelik indirim almaz. Olayın bildirdiği şey geleceğe dair bir sınırsa, sınırı önceden vermek sonradan haber vermekten sağlamdır.

### Sıkıştırılmış topic ve kişisel veri

Sıkıştırılmış topic her anahtarın son kaydını süresiz saklar; kopya baştan kurulabilir. Aynı özellik kişisel veri için sakıncalı:
olayda e-posta olsaydı hesap silindikten sonra da orada kalırdı. Bu yüzden durum olayı yalnızca kimlik taşır.

## Kendin dene

Repo dışında bir klasörde; realm dosyasının kopyasında kaydı açıp Keycloak'ı ayrı portta başlat:

```bash
mkdir -p kc-exp/a && cd kc-exp
node -e 'const fs=require("fs");const r=JSON.parse(fs.readFileSync(process.argv[1]));r.registrationAllowed=true;
fs.writeFileSync("a/realm.json",JSON.stringify(r))' ../train/infra/keycloak/reservation-realm.json
# Git Bash'te klasör yolu pwd -W ile verilir; $PWD (/c/...) boş bir klasör bağlar ve realm yüklenmez.
MSYS_NO_PATHCONV=1 docker run --rm -d --name kc-exp -p 18181:8080 -e KC_HOSTNAME=http://localhost:18181 \
  -v "$(pwd -W)/a:/opt/keycloak/data/import:ro" quay.io/keycloak/keycloak:26.8.2 start-dev --import-realm
docker logs -f kc-exp        # "Realm 'reservation' imported"
```

Giriş sayfasındaki kayıt bağlantısından bir kullanıcı oluştur, token'ın `realm_access.roles` alanına bak. Bitince `docker rm -f kc-exp`.

## Kır ve gör

Keycloak 26.8.2 ve Mailpit ile, 2026-12-29:

1. **Yalnızca kaydı aç.** Kullanıcı e-postasını doğrulamadan token aldı (`email_verified: false`) ve `CUSTOMER` rolü gelmedi. Kayıt
   çalışıyor görünür, ama kullanıcı rezervasyon yapamaz.
2. **Şifre politikasını tohum kullanıcılarla birlikte ekle.** Keycloak açılmadı: `ERROR: invalidPasswordMinLengthMessage`. Politika realm
   dosyasındaki `test` şifresine de uygulanıyor. Şifreler `pbkdf2-sha512` hash'iyle yazılınca realm yüklendi ve `ayse` / `test` girdi.
3. **E-posta doğrulamayı aç.** Kayıt formundan şifre alanları kalktı; şifre, doğrulama bağlantısından sonra belirleniyor. Kayıt testi
   (step-15.2) bu sırayı izlemeli.

**CI sonucu:** `dd3ffc3` (koşu 52451696250) yeşil.
