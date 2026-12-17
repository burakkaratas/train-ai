# Konsey

"**Konseye sor: ...**" denince bir durum altı personaya sorulur. Her biri kendi açısından bakar ve önerisini yazar.
Öneriler adsızlaştırılır, karıştırılır ve aynı altı persona onları puanlar. Sonuçta en yüksek puanı alan öneri ve
diğerleri, puanlarıyla birlikte sunulur. **Hangi önerinin hangi personadan geldiği söylenmez.**

Neden: tek bir bakış açısı bir riski kolayca atlar. Ayrı ayrı düşünen ve birbirini görmeden puanlayan altı bakış,
gözden kaçanı ortaya çıkarır ([çok ajanlı tartışma](https://arxiv.org/abs/2305.14325),
[LLM konseyi](https://github.com/karpathy/llm-council)). Adsızlık, puanın fikre verilmesini sağlar: "minimalist yine
karşı çıkıyor" diye bir öneri küçümsenmez.

Komut: [`.claude/skills/konsey/SKILL.md`](../../../.claude/skills/konsey/SKILL.md) (`/konsey <soru>` ya da "konseye sor").

## Personalar

| Persona | Baktığı yer | Sorduğu soru |
|---|---|---|
| [Geliştirici](personas/gelistirici.md) | Kod, test, okunabilirlik, mevcut kalıplar | "Bunu yazar, test eder, altı ay sonra değiştirebilir miyiz?" |
| [Analist](personas/analist.md) | İş kuralı, kullanıcı, kapsam, kabul ölçütü | "Gerçek ihtiyaç bu mu, hangi durum eksik?" |
| [Altyapı](personas/altyapi.md) | Dağıtım, ölçek, gözlemlenebilirlik, güvenlik, maliyet | "Üretimde, yük altında, bir parça çökünce ne olur?" |
| [Veritabanı](personas/veritabani.md) | Şema, kısıt, işlem, eşzamanlılık, göç, sorgu planı | "Veri doğru kalır mı, aynı anda iki istek gelince?" |
| [Minimalist](personas/minimalist.md) | Gereksiz karmaşıklık, en küçük çalışan adım | "Bunun yarısıyla aynı sonuç alınır mı?" |
| [Karşıt](personas/karsit.md) | Varsayımlar, başarısızlık senaryoları, alternatifler | "Bu neden kötü bir fikir? Ya tam tersini yapsaydık?" |

## Süreç

1. **Brif.** Soru tek paragrafta yazılır; ilgili kod, ADR ve kısıtlar (proje ilkeleri, ADR-0000) eklenir. Altı persona
   aynı brifi alır.
2. **Görüşler (1. tur).** Altı persona birbirini görmeden, aynı anda yazar. Her biri en çok iki öneri verir; öneri,
   gerekçe, risk ve "ne zaman yanlış olur". Kendi adını ya da rolünü yazmaz.
3. **Adsızlaştırma.** Öneriler tek listede toplanır, aynı olanlar birleştirilir, rol izi bırakan ifadeler ("bir DBA
   olarak") silinir, sıra karıştırılır ve öneriler `A`, `B`, `C` ... diye etiketlenir. Kimin ne yazdığı yalnızca bu adımda
   bilinir ve hiçbir yere yazılmaz.
4. **Puanlama (2. tur).** Altı persona bütün önerileri puanlar: **olabilirlik** 1-10 (bu bağlamda işe yarar ve
   uygulanabilir mi?) ve tek cümle gerekçe. Her persona listeyi farklı bir sırayla görür (sıra önyargısı). Kendi önerisini
   tanısa da tanımamış gibi puanlar.
5. **Sonuç.** Ortalama puana göre sıralanır; puanların dağılımı (en düşük-en yüksek) da verilir. Sunulanlar:
   * **Kazanan**: en yüksek ortalama; öneri, en güçlü gerekçeler, en ciddi itiraz.
   * **Diğer öneriler**: puan sırasıyla, her biri bir iki cümleyle.
   * **Görüş ayrılığı**: puanları en çok dağılan öneri (biri 9, biri 2 verdiyse orada konuşulmamış bir varsayım vardır).
   * Eşitlikte dağılımı dar olan önde; yine eşitse ikisi birlikte sunulur.
6. **Karar insanın.** Konsey öneri verir, karar vermez. Seçilen yol gerekiyorsa ADR'ye yazılır; ADR'de konseyden söz
   etmek gerekmez, gerekçe yeter.

## Ne zaman

* Birden çok makul yolu olan, yanlışı pahalı kararlar: model, şema, dağıtım, API biçimi.
* Tek doğru yanıtı olan sorularda değil (bir sorgunun planı, bir derleme hatası): orada çalıştırıp bakmak daha ucuz.
* Maliyet: bir soru 12 ajan çağrısı (6 görüş, 6 puanlama). Küçük sorular için kullanılmaz.
