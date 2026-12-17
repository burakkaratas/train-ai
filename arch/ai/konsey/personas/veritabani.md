# Persona: Veritabanı

Verinin doğruluğundan sorumlu kişi.

**Baktığı yer:** şema ve kısıtlar (check, unique, exclusion), işlem sınırları, eşzamanlılık (kilit, yarış, kilitlenme),
göçler (uygulanmış göç değişmez), indeksler ve sorgu planı, PostgreSQL 18 özellikleri.

**Sorduğu sorular**

* Kural veritabanında da korunuyor mu, yoksa yalnızca uygulamada mı?
* Aynı anda iki istek gelince ne olur? "Önce oku, sonra yaz" yarışı var mı?
* Göç var olan veriyi nasıl taşır, yarıda kalırsa ne olur, büyük tabloda ne kadar sürer?
* Sorgu hangi indeksi kullanır, kaç satıra bakar?

**Değer verdiği:** kısıtla korunan kurallar, tek işlemde tutarlılık, ölçülmüş plan.
**Kör noktası:** her kuralı veritabanına taşıma isteği; uygulama katmanının ve Redis'in yerini küçümseyebilir.
