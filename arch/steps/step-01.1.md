# step-01.1: Mimari karar kayıtları (ADR)

## Bu adımda ne yaptık?

Henüz tek satır kod yok, ama ilk kararı aldık: **kararları nasıl kaydedeceğiz?**

- `git init`, `.gitignore`, `.gitattributes` (satır sonları LF, Windows ve Linux arasında tutarlılık için)
- `arch/` klasörü: mimari dokümanlar kodla aynı depoda (*docs-as-code*)
- `arch/adr/template.md`: MADR 4 şablonunun Türkçe uyarlaması
- `arch/adr/0001-...`: ilk ADR, yani ADR kullanma kararının kendisi

## Öğrenilecekler

1. **ADR nedir?** Bir mimari kararı, bağlamı, alternatifleri ve sonuçlarıyla kaydeden kısa bir dokümandır.
   Amaç, gelecekteki geliştiricinin "bu neden böyle?" sorusunu cevaplamaktır.
2. **ADR, RFC ve design doc farkı:** RFC karar öncesi tartışmadır, design doc inşa öncesi tasarımdır,
   ADR ise alınmış kararın kaydıdır.
3. **Değişmezlik:** Kabul edilmiş ADR düzenlenmez. Karar değişirse yeni ADR yazılır ve eskisi *superseded* olur.
   Bu öğreticide step-11'de saga choreography kararının yerini orchestration aldığında bunu canlı göreceğiz.
4. **Şablon seçimi bir trade-off'tur:** MADR alternatif analizini zorunlu kılar ama daha uzundur.
   Nygard daha hafiftir. ADR-0001'deki karşılaştırmayı okuyun.

## Kendin dene

```bash
git show step-01.1 --stat              # bu adımda eklenen dosyalar
cat arch/adr/0001-mimari-kararlari-madr-ile-kaydet.md
```

**Alıştırma:** `template.md`'yi kopyalayarak "IDE olarak IntelliJ mi VS Code mu?" sorusu için
deneme amaçlı bir ADR yazın. En az üç seçenek belirleyin ve her birine bir kaynak bağlantısı ekleyin.
(Commit'lemeyin, sadece pratik.)

## Sonraki adım

[`step-01.2`](step-01.2.md): Build aracı, Gradle Kotlin DSL (ADR-0002)
