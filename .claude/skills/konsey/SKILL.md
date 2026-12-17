---
name: konsey
description: Konseye sor - altı persona (geliştirici, analist, altyapı, veritabanı, minimalist, karşıt) bir durumu ayrı ayrı yorumlar, öneriler adsızlaştırılıp karıştırılır, aynı altı persona olabilirliğe göre 1-10 puanlar; en yüksek puanlı öneri ve diğerleri sunulur, kimin ne dediği söylenmez. Kullanıcı "konseye sor", "konsey", "/konsey" dediğinde kullan.
---

# Konseye sor

Süreç ve personalar: `arch/ai/konsey/README.md` ve `arch/ai/konsey/personas/*.md`. Önce ikisini oku. Yanıtı
Türkçe yaz.

Soru: `$ARGUMENTS` (boşsa konuşmadaki son karar sorusunu kullan; o da belirsizse kullanıcıya tek cümleyle sor).

## 1. Brif

Soruyu anlamak için gereken kodu, ADR'leri ve kısıtları kendin oku (az ve öz). Tek bir brif yaz:

* soru, tek paragraf;
* bağlam: ilgili dosyalar (yol ve kısa özet), ilgili ADR'ler, proje ilkeleri (`arch/adr/0000-proje-ilkeleri-ve-indeks.md`);
* bilinen kısıtlar ve kullanıcının daha önce verdiği kararlar.

Kendi tercihini brife yazma: personalar senin cevabını değil soruyu görsün.

## 2. Görüşler (1. tur, paralel)

Tek mesajda altı alt ajan başlat (Agent aracı, `general-purpose`), her persona için bir tane. Her istemde:

* persona dosyasının tam metni;
* brif;
* talimat: "Bu personanın gözünden bak. Birbirinden farklı en çok iki öneri ver. Her öneri için: **Öneri** (bir
  cümle), **Nasıl** (en çok 5 madde), **Gerekçe**, **Risk**, **Ne zaman yanlış olur**. Kendi adını, rolünü ya da
  'bir X olarak' gibi ifadeleri yazma. Kod değiştirme; yalnızca oku ve yaz."

## 3. Adsızlaştırma

Gelen önerileri tek listede topla. Aynı fikri söyleyenleri birleştir (birleşen önerinin metni ikisinin en iyi
gerekçelerini alır). Rol izi bırakan ifadeleri sil, üslubu eşitle. Sırayı karıştır, `A`, `B`, `C` ... diye etiketle.
Hangi önerinin hangi personadan geldiğini hiçbir yere yazma: kullanıcıya da, 2. tura da, dosyaya da.

## 4. Puanlama (2. tur, paralel)

Tek mesajda yine altı alt ajan başlat, her persona için bir tane. Her birine:

* persona dosyası ve brif;
* öneri listesi, **her personaya farklı bir sırayla** (A-B-C sırası değil, karıştırılmış; etiketler aynı kalır);
* talimat: "Her öneriye **olabilirlik** puanı ver: 1-10, bu bağlamda işe yarar ve uygulanabilir mi. Her puana tek
  cümle gerekçe. Hangi önerinin kimden geldiğini tahmin etmeye çalışma; kendi fikrine benzeyeni de ötekiler gibi
  puanla. Yanıtın yalnızca şu biçimde olsun: `A: 7 - gerekçe` satırları."

## 5. Sonuç

Her öneri için ortalama, en düşük ve en yüksek puanı hesapla; ortalamaya göre sırala (eşitlikte dağılımı dar olan önde).
Kullanıcıya şunları yaz:

1. **Kazanan:** öneri, ortalama puan (en düşük-en yüksek), en güçlü iki gerekçe, en ciddi itiraz.
2. **Diğer öneriler:** puan sırasıyla tablo: etiket, öneri, ortalama, aralık, bir cümle.
3. **Görüş ayrılığı:** puanları en çok dağılan öneri ve dağılmanın nedeni (gerekçelerden).
4. **Benim notum:** kazanan bu projede neden uygun ya da değil; konseyin gözden kaçırdığı bir şey varsa.

Gerekçeleri aktarırken kimin yazdığını belli eden ifade kullanma. Karar kullanıcınındır: sonunda hangi öneriyle
ilerlemek istediğini sor. Konseyin çıktısını dosyaya yazma, commit etme.
