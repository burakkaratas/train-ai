# step-01.21: CI: GitHub Actions

Karar: [ADR-0020](../adr/0020-ci-github-actions.md)

## Bu adımda ne yaptık?

Şimdiye kadar bütün denetimler yalnızca geliştiricinin makinesinde çalışıyordu. Bu adımda **her push'ta ve her PR'da
temiz bir Linux makinesinde aynısı** çalışıyor:

```text
.github/
├── workflows/
│   ├── ci.yml                 yedi build matriste: ./gradlew build + kapsam özeti + raporlar
│   └── openapi.yml            PR'da: API sözleşmesinde kırıcı değişiklik var mı?
└── scripts/
    ├── coverage-summary.sh    JaCoCo XML → iş özetinde satır ve dal tablosu
    └── openapi-breaking.sh    her servisin sözleşmesi, hedef daldaki haliyle oasdiff'le
```

1. **Yedi iş, paralel, her seferde hepsi:** architecture-rules, platform-starter ve beş servis. `fail-fast: false`:
   bir proje kırılınca diğerleri durmaz. Yol filtresi yok.
2. **Yerelde ne varsa o:** her iş `./gradlew build` çalıştırır. CI'a özgü bir kural yok; kurallar build-logic,
   platform-starter ve architecture-rules'ta.
3. **En az yetki:** `permissions: contents: read`, `persist-credentials: false`, tetikleyici `pull_request`.
4. **Action'lar tam commit SHA'sıyla** sabit; sürüm yorumda (`# v7.0.1`).
5. **Gradle:** wrapper jar'ları doğrulanır; önbellek açık kaynak `basic` sağlayıcı, yalnızca main yazar.
6. **Kırıcı API değişikliği PR'ı kırar** (oasdiff, digest'i sabit Docker imajı). Bilinçliyse PR'a `breaking-change`
   etiketi: denetim değişiklikleri listeler ve geçer.
7. **Kapsam** her işin özetinde; test, kapsam ve Checkstyle raporları 7 gün artifact.
8. **Bulunan hata:** `platform-starter/gradlew` git'te çalıştırılamaz olarak kayıtlıydı (`100644`, step-01.14'ten
   beri). Linux runner'da işi kırardı; `git update-index --chmod=+x` ile düzeltildi.

**Yerel doğrulama.** Workflow henüz GitHub'da çalışmadı (depo push edilmedi); ayrıntı ADR-0020'nin Doğrulama
bölümünde. Kısaca: actionlint ve shellcheck temiz, sözleşme betiği altı senaryoda beklenen sonucu verdi. Temiz bir
klonda, Linux container'ında yedi projenin derlemesi, birim testleri (218 test) ve Checkstyle geçti. Keycloak kullanan
IT'ler container'ın içinden çalıştırılamadı: iç içe Docker ağı Ryuk'a ve Keycloak'a ulaşamadı. GitHub runner'ında
Testcontainers doğrudan runner'ın Docker'ını kullanır; orada bu sorun beklenmez, ama ilk push'ta görülecek.

## Öğrenilecekler

* **Windows dosya iznini taşımaz.** Git `gradlew`'in çalıştırılabilir olduğunu kendi kaydında tutar. Windows'ta dosya
  oluşturunca bu bit 0 kalabilir; Windows'ta kimse fark etmez. `git ls-files -s` ilk sütunu gösterir: `100755` ya da
  `100644`.
* **Etiket değil, SHA.** `@v7` bir etiket, sahibi onu başka bir commit'e taşıyabilir. Mart 2025'te `tj-actions/changed-files`'ın
  bütün etiketleri, gizli bilgileri loga yazan koda taşındı. SHA taşınamaz.
* **Varsayılanları oku.** oasdiff'in action'ı varsayılan olarak sözleşmeleri oasdiff.com'a yüklüyor (`review: true`).
  `setup-gradle`'ın varsayılan önbelleği, kullanım koşullarıyla yüklenen kapalı kaynaklı bir kütüphane. İkisi de bir
  satırla kapanıyor; ama okumadan bilinmiyor.
* **`pull_request`, `pull_request_target` değil.** İkincisi hedef dalın yetkileriyle çalışır. Fork'tan gelen bir PR'ın
  kodunu orada çalıştırmak, yabancı koda yazma yetkili token vermek olur.
* **Önbellek de bir girdidir.** PR önbelleğe yazabilseydi, kötü niyetli bir PR main'in sonraki build'ine kendi
  dosyalarını sokabilirdi. Önbelleği yalnızca main yazar.
* **Kırıcı değişiklik nedir?** İstemciyi bozan değişiklik: yanıttan zorunlu alan silmek, istekte kısıtı daraltmak
  (`maxLength` 200 → 100), zorunlu parametre eklemek. Yanıta isteğe bağlı alan eklemek kırıcı değil.
* **İki denetim, iki soru.** `OpenApiContractIT` "dosya kodla aynı mı?" diye sorar (ADR-0015). oasdiff "dosyanın yeni
  hali eskisinin istemcisini bozar mı?" diye sorar. İkisi birlikte: kod değişince dosya da değişmek zorunda, dosya
  değişince fark incelemeye gelir.
* **CI betiği yerelde de çalışmalı.** Docker'a Git Bash'ten `/c/...` yolu verilemiyor, `C:/...` gerekiyor
  (`pwd -W`). Bunu ilk yerel denemede gördük; CI'da beklemedik.

## Kendin dene

Workflow GitHub'da depo push edilince çalışır. Önce yerelde aynı denetimler:

```powershell
# Workflow dosyalarının sözdizimi ve ifadeleri (Docker)
docker run --rm -v "${PWD}:/repo" -w /repo rhysd/actionlint:1.7.12
# Betiklerin kendisi
docker run --rm -v "${PWD}:/mnt" -w /mnt koalaman/shellcheck:stable .github/scripts/coverage-summary.sh .github/scripts/openapi-breaking.sh
# Çalıştırılabilir bitler
git ls-files -s | Select-String 'gradlew$|\.sh$'
```

Kapsam özeti (Git Bash, bir build'den sonra):

```bash
cd event-service && ./gradlew build && cd ..
.github/scripts/coverage-summary.sh event-service
```

Sözleşme farkı (Git Bash). Hedef dalı taklit etmek için son commit'in sözleşmelerini `.base`'e çıkarın:

```bash
for s in api-gateway event-service booking-service payment-service notification-service; do
  mkdir -p .base/$s/src/main/openapi
  git show HEAD:$s/src/main/openapi/openapi.yaml > .base/$s/src/main/openapi/openapi.yaml
done
.github/scripts/openapi-breaking.sh .base; echo "çıkış: $?"
```

Beklenen: beş servis "kırıcı değişiklik yok", çıkış 0. Şimdi `event-service/src/main/openapi/openapi.yaml`'da
`CreateEventRequest.name`'in `maxLength: 200`'ünü `100` yapıp tekrar çalıştırın: `request-property-max-length-decreased`,
çıkış 1. `ALLOW_BREAKING=true .github/scripts/openapi-breaking.sh .base` ile çıkış 0. Bitince dosyayı geri alın
(`git checkout event-service/src/main/openapi/openapi.yaml`) ve `.base`'i silin.

## Alıştırmalar

1. **İzni bozun.** Bir dalda `git update-index --chmod=-x event-service/gradlew` yapıp push edin. CI'da hangi adım,
   hangi mesajla kırılıyor? Windows'ta `./gradlew build` çalışmaya devam ediyor mu?
2. **Kırıcı mı değil mi?** event-service sözleşmesinde şunları ayrı ayrı deneyin: `EventResponse`'a isteğe bağlı alan;
   `CreateEventRequest`'e zorunlu alan; `EventStatus` enum'una yeni değer; bir uç noktayı silmek. Hangileri kırıcı,
   neden? (oasdiff: `docker run --rm tufin/oasdiff:v1.45.0 checks` kuralların listesini verir.)
3. **Yol filtresi tasarlayın.** event-service'in build'ini hangi dosyalar etkiler? Listeyi yazın (ipucu:
   `event-service/settings.gradle.kts`'in `includeBuild`'leri, `gradle/libs.versions.toml`, `keycloak/`). Neden bu
   adımda filtre kullanmadık?
4. **SHA'yı doğrulayın.** `gh api repos/actions/checkout/commits/v7.0.1 --jq .sha` çıktısı `ci.yml`'deki SHA ile aynı mı?
   Etiket taşınsaydı ne olurdu?
5. **Yetkiyi sınayın.** `ci.yml`'e `gh pr comment` çalıştıran bir adım ekleseydiniz ne olurdu? Hangi `permissions`
   gerekirdi ve bu, fork'tan gelen PR'da neden çalışmazdı?
6. **Kapsam özeti.** platform-starter'da bir testi geçici olarak `@Disabled` yapın: özet nasıl değişir, eşik kırılıyor mu?

## Sonraki adım

`step-01.22`: bağımlılık güvenliği (ADR-0021). Dependabot Gradle bağımlılıklarını ve bu adımdaki action SHA'larını
güncel tutar; bilinen açıklar build'de denetlenir.
