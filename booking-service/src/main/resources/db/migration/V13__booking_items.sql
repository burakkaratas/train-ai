-- step-17.4 (ADR-0099): rezervasyonun içeriği (yerler, adet ya da aralık), inventory'nin teklifinden. Tutma satıştan ya
-- da süresinden sonra silinir; "Rezervasyonlarım" ne alındığını bu sütundan gösterir. Yalnızca rezervasyonla birlikte
-- okunur, içinde arama yapılmaz: indeks yok. Biçimi HeldItemsJson.
--
-- Bu dosya uygulandıktan sonra DEĞİŞTİRİLMEZ (ADR-0023); değişiklik yeni bir dosyayla (V14__...).

-- Varsayılansız ve boş olabilen sütun: tablo yeniden yazılmaz. Önceki rezervasyonlarda boş kalır.
alter table booking add column items jsonb;
