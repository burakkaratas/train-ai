-- step-15.10 (ADR-0109): rezervasyonun son değiştiği an. Saklama süresi oluşturmadan değil son değişiklikten sayılır:
-- aralıkta açılıp ertesi yıl iade edilen rezervasyon, açılışına göre bir yıl erken silinirdi.
--
-- Bu dosya uygulandıktan sonra DEĞİŞTİRİLMEZ (ADR-0023); değişiklik yeni bir dosyayla (V17__...).
--
-- Var olan rezervasyonların gerçek anı bilinmiyor, göçün anını alırlar: erken silmek yerine en çok bir yıl geç silmek.
-- now() tablo yeniden yazılmadan doldurulur. Varsayılan kalır: geçişte eski podlar sütunu bilmeden ekler.
alter table booking add column updated_at timestamptz not null default now();
