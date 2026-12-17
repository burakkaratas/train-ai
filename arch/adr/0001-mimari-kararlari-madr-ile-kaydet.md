---
status: "accepted"
date: 2026-12-14
decision-makers: [proje ekibi]
---

# Mimari kararları depoda MADR formatında ADR olarak kaydet

## Bağlam ve Problem

Bu proje bir öğreticidir. Okuyucu yalnızca kodun *ne* yaptığını değil, *neden* böyle yapıldığını
ve hangi alternatiflerin neden seçilmediğini de öğrenmelidir. Projede çok sayıda teknoloji kararı var
(Spring Boot 4, Kafka, Redis, saga, outbox, resilience, gözlemlenebilirlik, kalite araçları).
Bu kararlar kayda geçmezse birkaç ay sonra "bunu neden böyle yaptık?" sorusunun cevabı kaybolur.

Kararları nerede ve hangi formatta kaydetmeliyiz?

## Karar Etkenleri

* **Alternatif karşılaştırması:** Öğretici amacı gereği her karar, seçilmeyen seçenekleri artı/eksileriyle göstermeli.
* **Kodla birlikte versiyonlanma:** `git checkout step-XX` yapan okuyucu o anki kararları görebilmeli.
* **Düşük sürtünme:** Yazması kolay olmalı; yoksa yazılmaz.
* **Araçsız okunabilirlik:** GitHub, IDE veya düz metin editöründe okunabilmeli.
* **Kararların evrimi:** Bir karar sonradan değiştiğinde eskisi silinmeden izlenebilmeli (ör. saga choreography → orchestration).

## Değerlendirilen Seçenekler

* Resmi kayıt tutmamak (commit mesajları ve PR açıklamaları yeterli)
* Wiki / Confluence sayfaları
* RFC / Design Doc süreci
* ADR: Nygard formatı
* ADR: MADR formatı
* ADR: Y-statement formatı
* ADR: Tyree & Akerman formatı
* arc42 dokümantasyonunun 9. bölümü (Architecture Decisions)

## Karar

Seçilen seçenek: **"ADR: MADR formatı"**, depoda `arch/adr/` altında, Markdown ve Türkçe olarak.

Gerekçe: Seçenekler arasında alternatif karşılaştırmasını (*Considered Options* ve *Pros and Cons*)
yapısal olarak zorunlu kılan en olgun şablon MADR'dir. Bu, öğreticinin ana amacıyla doğrudan örtüşür.
Bir şablon karşılaştırma çalışmasının özellik analizinde de MADR en yüksek puanı almıştır
(MADR 0.900, Nygard 0.868, bkz. [Ek Bilgiler](#ek-bilgiler)).

Uygulama kuralları:

* Dosya adı `NNNN-kisa-baslik.md`, numaralar sıralı ve asla yeniden kullanılmaz.
* ADR, kararı uygulayan kodla **aynı commit/tag** içinde yer alır.
* Her seçenek için en az bir **kaynak bağlantısı** verilir (resmi doküman, makale, karşılaştırma).
* `accepted` durumdaki bir ADR'nin özü değiştirilmez. Karar değişirse yeni ADR yazılır ve eskisi
  `superseded by ADR-NNNN` olarak işaretlenir. Yazım hatası düzeltmeleri serbesttir.
* Başlangıçta ek bir araç kullanılmaz; ADR'ler elle oluşturulur ve [indeks](0000-proje-ilkeleri-ve-indeks.md) elle güncellenir.

### Sonuçlar

* İyi, çünkü her kararın gerekçesi ve alternatifleri kodun yanında, aynı git geçmişinde durur.
* İyi, çünkü `git diff step-A step-B -- arch/` ile iki adım arasında hangi kararların alındığı görülür.
* İyi, çünkü MADR'nin YAML front matter'ı (status, date) ileride araçlarla işlenebilir.
* Kötü, çünkü MADR, Nygard'a göre daha uzundur ve yazmak daha fazla zaman alır.
  Kontrollü bir deneyde katılımcılar Nygard'ı daha hafif ve zaman baskısı altında daha kolay uygulanabilir bulmuştur.
  Bunu azaltmak için gereksiz opsiyonel bölümler (ör. `consulted`, `informed`) boş bırakılabilir veya silinebilir.
* Kötü, çünkü indeks elle tutulduğu için güncellenmesi unutulabilir.

### Doğrulama

* Code review: Yeni bir teknoloji veya desen getiren her adımda ilgili ADR'nin bulunması kontrol edilir.
* step-01.21 (CI) ile birlikte Markdown dosyaları `markdownlint` ile denetlenebilir. MADR projesi de markdownlint kullanır.

## Seçeneklerin Artı ve Eksileri

### Resmi kayıt tutmamak (commit mesajları ve PR açıklamaları)

* İyi, çünkü ek iş yoktur.
* Kötü, çünkü gerekçeler commit geçmişine dağılır, alternatifler hiç kaydedilmez.
* Kötü, çünkü PR açıklamaları git hosting platformuna bağlıdır, depoyla birlikte taşınmaz.

### Wiki / Confluence sayfaları

* İyi, çünkü zengin içerik (diyagram, yorum) ve kod bilmeyenler için kolay erişim sağlar.
* Kötü, çünkü kodla birlikte versiyonlanmaz. `git checkout step-03` yapan okuyucu o anki kararları göremez.
* Kötü, çünkü zamanla koddan kopar (doküman çürümesi).

### RFC / Design Doc süreci

Kaynaklar bu üçünü farklı aşamaların belgeleri olarak tanımlar. RFC karar *öncesi* tartışmayı
("bunu yapmalı mıyız?"), design doc inşa öncesi tasarımı ("nasıl yapacağız?"), ADR ise *alınmış*
kararı kaydeder. Yaygın bir akış, önce RFC/design doc ile tartışıp sonucu ADR'ye bağlamaktır.
([docmost.com](https://docmost.com/blog/adr-vs-rfc-vs-design-doc/))

* İyi, çünkü büyük ekiplerde geniş katılımlı tartışmayı destekler.
* Kötü, çünkü tek kişilik veya küçük bir öğretici proje için ağır bir süreçtir.
* Nötr, çünkü ADR'nin yerine geçmez, onu tamamlar. İleride gerekirse `proposed` durumundaki bir ADR RFC işlevi görebilir.

### ADR: Nygard formatı

Michael Nygard'ın 2011 tarihli yazısında önerdiği format: Başlık, Durum, Bağlam, Karar, Sonuçlar.
([adr.github.io](https://adr.github.io/adr-templates), [cognitect.com](https://cognitect.com/blog/2011/11/15/documenting-architecture-decisions))

* İyi, çünkü en yaygın ve en sade formattır. `adr-tools` bu formatı kullanır.
* İyi, çünkü kontrollü bir deneyde (33 öğrenci) MADR'ye göre istatistiksel olarak anlamlı şekilde daha yüksek medyan puan almış, daha hafif bulunmuştur.
* Kötü, çünkü alternatifler için ayrı bir bölüm yoktur; karşılaştırma yazara kalmıştır.
  Bu projenin ana amacı olan alternatif analizi şablon tarafından desteklenmez.

### ADR: MADR formatı

*Markdown Any Decision Records*. Nygard'ın yapısına karar etkenleri, değerlendirilen seçenekler,
seçenek bazlı artı/eksi, doğrulama ve meta veri (karar vericiler, tarih) ekler.
Tam ve minimal şablonları, açıklamalı ve boş versiyonları vardır. Güncel sürüm 4.0.0'dır (Eylül 2024).
([github.com/adr/madr](https://github.com/adr/madr), [adr.github.io/madr](https://adr.github.io/madr), [MADR primer, O. Zimmermann](https://ozimmer.ch/practices/2022/11/22/MADRTemplatePrimer.html))

* İyi, çünkü alternatif karşılaştırması şablonun zorunlu bir parçasıdır.
* İyi, çünkü özellik analizinde değerlendirilen beş şablon arasında en yüksek puanı almıştır.
* İyi, çünkü YAML front matter sayesinde araçlarla (Log4brains, Backstage eklentisi) işlenebilir.
* Kötü, çünkü Nygard'dan daha uzundur ve yazım maliyeti daha yüksektir.

### ADR: Y-statement formatı

Olaf Zimmermann'ın önerdiği tek cümlelik format: "*<bağlam>* bağlamında, *<problem>* ile karşılaşınca,
*<kalite>* elde etmek için *<seçenek>* seçildi, *<dezavantaj>* kabul edildi."
([medium.com/olzzio](https://medium.com/olzzio/y-statements-10eb07b5a177))

* İyi, çünkü en kısa formattır; kararın özünü tek cümlede verir.
* Kötü, çünkü alternatiflerin ayrıntılı analizi için yer yoktur.
* Nötr, çünkü MADR ADR'lerinin "Karar" bölümünde bir özet cümle olarak kullanılabilir.

### ADR: Tyree & Akerman formatı

Tyree ve Akerman'ın 2005 tarihli "Architecture Decisions: Demystifying Architecture" (IEEE Software) makalesindeki
kapsamlı şablon: Konu, Karar, Durum, Grup, Varsayımlar, Kısıtlar, Pozisyonlar, Argüman, Etkiler, İlgili kararlar,
gereksinimler, artefaktlar, prensipler, notlar.
([adr.github.io](https://adr.github.io/adr-templates))

* İyi, çünkü en kapsamlı şablondur; kurumsal mimari ve izlenebilirlik gereksinimleri için uygundur.
* Kötü, çünkü alan sayısı fazladır ve küçük bir proje için yazma maliyeti yüksektir.
* Kötü, çünkü Markdown ekosisteminde araç desteği zayıftır.

### arc42 dokümantasyonunun 9. bölümü (Architecture Decisions)

arc42, 12 bölümlük bir mimari dokümantasyon şablonudur. 9. bölüm kararlar içindir ve
genellikle ADR'lere bağlantı verir.
([arc42.org](https://arc42.org/overview))

* İyi, çünkü kararları bağlam, bileşen ve dağıtım görünümleriyle birlikte bütüncül bir mimari dokümanın parçası yapar.
* Kötü, çünkü bir karar formatı değil, bir doküman iskeletidir. Kararlar için yine bir ADR formatı seçmek gerekir.
* Nötr, çünkü ileride `arch/` klasörü arc42 bölümleriyle genişletilirse ADR'ler 9. bölüm olarak bağlanabilir.

## Ek Bilgiler

### Araç desteği (şimdilik kapsam dışı)

* **adr-tools** ve farklı dillerdeki çatalları (Java, Go, Node.js, PowerShell, ...): Komut satırından ADR oluşturur ve supersede eder. Varsayılan olarak Nygard formatını kullanır.
* **Log4brains:** ADR'lerden aranabilir bir statik site üretir, monorepo'da paket bazlı ADR'leri destekler. MADR ile uyumludur.
* **VS Code ADR Manager** ve **Backstage ADR eklentisi** de mevcuttur.
* Liste: [adr.github.io/adr-tooling](https://adr.github.io/adr-tooling), [Log4brains](https://github.com/thomvaill/log4brains)
* Karar: ADR sayısı 20'yi geçtiğinde Log4brains yeniden değerlendirilecektir.
  Araçların güncel bakım durumu o zaman ayrıca kontrol edilmelidir.

### Kaynaklar

* Şablon karşılaştırma çalışması: *One Size Fits All? An Empirical Comparison of ADR Templates regarding Comprehension, Usability, and Ease of Adoption*, [arXiv:2604.27333](https://arxiv.org/pdf/2604.27333).
  Özellik analizi beş şablonu karşılaştırmıştır (Tyree/Akerman, Nygard, arc42, Y-statements, MADR). Kontrollü deney yalnızca Nygard ile MADR arasında ve öğrenci katılımcılarla yapılmıştır; sonuçlar ön bulgu niteliğindedir.
* ADR topluluk sitesi: [adr.github.io](https://adr.github.io)
