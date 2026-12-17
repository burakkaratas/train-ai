# AI ile çalışma yöntemleri

ADR'ler ([ADR-0000](../adr/0000-proje-ilkeleri-ve-indeks.md)) sistemin kararlarını kaydeder. Bu klasör, kodu bir AI
kodlama asistanıyla (Claude Code) geliştirirken izlediğimiz yöntemleri kaydeder. ADR'lerle aynı düzeyde: kural değişirse
burası güncellenir.

| Belge | Ne |
|---|---|
| [Konsey](konsey/README.md) | "Konseye sor": altı persona bir durumu ayrı ayrı yorumlar, adsız fikirleri puanlar |
| Bu sayfa | Her adımda uyulan çalışma kuralları ve denenebilecek diğer yöntemler |

## Çalışma kuralları

1. **Önce keşfet, sonra planla, sonra yaz, en son doğrula ve commit et.** Kod okunmadan plan yapılmaz; plan
   onaylanmadan büyük değişiklik yapılmaz. Bir adım ters giderse yamamak yerine plana geri dönülür.
   ([Claude Code best practices](https://code.claude.com/docs/en/best-practices))
2. **Kararı insan verir.** Asistan seçenekleri araştırır, kaynaklarını gösterir, bir öneri yapar; kullanıcının vereceği
   kararlar (kapsam, adlar, API'yi kırmak) soru olarak sorulur. Seçilen yol ADR'ye yazılır.
3. **Çalıştırmadan "bitti" yok.** Her alıştırma gerçekten çalıştırılır: derleme, testler, elle uç uca senaryo.
   **Yük testi her adımda koşulmaz:** yalnızca adım yeni bir simülasyon getiriyor ya da eşzamanlılık ve performans
   açısından kritik bir yolu (tutma, kilit, bağlantı kullanımı) değiştiriyorsa ya da istenirse. Diğer adımlarda
   load-tests yalnızca derlenir; gerilemeyi gecelik koşu yakalar. "Kır ve gör" deneyleri kuralın neyi koruduğunu
   gösterir. Sonuçlar ADR'nin "Doğrulama" bölümüne yazılır; beklendiği gibi çıkmayan deney de yazılır.
4. **Bağlam sınırlı bir kaynaktır.** Bağlam penceresi doldukça kalite düşer. Geniş arama ve araştırma alt ajanlara
   verilir, ana oturumda yalnızca sonuç kalır. Uzun dosyalar parça parça okunur.
5. **Zorunlu olan otomatikleşir.** Her seferinde olması gereken (biçimlendirme, statik analiz, mimari kurallar, göçlerin
   değişmezliği, API kırılması) talimatla değil araçla korunur: Spotless, Error Prone, ArchUnit, CI betikleri. Talimat
   unutulabilir; build unutmaz.
6. **Mekanik değişiklik betikle, düzeltme elle.** Toplu yeniden adlandırma sıralı bir betikle yapılır; korunacak
   ifadeler (uygulanmış göçler, eski ad tabloları, dosya adları) önceden ayrılır. Sonra diff gözden geçirilir ve
   anlamı bozulan cümleler elle düzeltilir (ADR-0035, ADR-0038).
7. **Dışarıya giden iş onaysız yapılmaz.** Push, PR, yayın ve silme gibi geri alınması zor işler her seferinde ayrıca
   sorulur.
8. **Commit geçmişi sade.** Commit mesajlarında, kod yorumlarında ve ADR'lerde asistandan söz edilmez; yöntem yalnızca
   bu klasörde anlatılır.

## Denenebilecek diğer yöntemler

Konsey bunlardan ilk ikisinin birleşimi. Diğerleri yerine göre kullanılabilir.

| Yöntem | Ne yapar | Ne zaman | Kaynak |
|---|---|---|---|
| **Çok ajanlı tartışma** (multiagent debate) | Birkaç model ayrı ayrı yanıtlar, sonra birbirinin yanıtını okuyup birkaç turda yanıtını düzeltir | Doğruluğu önemli, tek yanıtın yanılabileceği sorular | [Du ve diğ., ICML 2024](https://arxiv.org/abs/2305.14325) |
| **LLM konseyi** (adsız eş değerlendirme) | Modeller yanıt verir, birbirinin adsız yanıtlarını sıralar, bir başkan sentezler | Birden çok makul seçenek olan tasarım soruları | [karpathy/llm-council](https://github.com/karpathy/llm-council), [Language Model Council](https://arxiv.org/abs/2406.08598) |
| **Öz tutarlılık** (self-consistency) | Aynı soru birkaç kez çözülür, en sık çıkan yanıt alınır | Tek doğru yanıtı olan akıl yürütme (hesap, sorgu planı, sınır değerleri) | [Wang ve diğ., 2022](https://arxiv.org/abs/2203.11171) |
| **Ön ölüm analizi** (pre-mortem) | "Altı ay sonra bu karar başarısız oldu; neden?" diye geriye çalışılır | Karar verilmeden hemen önce, riskleri görmek için | [Klein, HBR 2007 (özet)](https://en.wikipedia.org/wiki/Premortem) |
| **Hakem önyargısını azaltma** | Değerlendirmede adlar gizlenir, sıra her hakemde karıştırılır; tutarsız sonuç berabere sayılır | Konseyin puanlaması, iki seçeneğin karşılaştırılması | [LLM-as-a-judge önyargıları](https://arxiv.org/abs/2604.23178) |
| **Ajan talimat dosyası** (`AGENTS.md`, `CLAUDE.md`) | Build, test, kurallar gibi ajanın bilmesi gerekenler kısa bir dosyada | Kalıcı proje kuralları; kısa tutulur, zorunlular araca taşınır | [agents.md](https://agents.md/) |
| **Plan modu ve alt ajanlar** | Okuma ile yazma ayrılır; araştırma ayrı bağlamda yapılır | Birden çok dosyaya dokunan her değişiklik | [Claude Code best practices](https://code.claude.com/docs/en/best-practices) |

Bilinen sınırlar: tartışma ve konsey her soruda daha iyi değildir. Ajanlar birbirini yanlış yöne de ikna edebilir ve
maliyet ajan sayısıyla artar. Konsey, tek doğru yanıtı olmayan ve yanlış kararın pahalı olduğu sorular için ayrılır.
