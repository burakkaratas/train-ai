-- step-16.1 (ADR-0094): satışın geri alınması ve kaynağın kapatılması.
--
-- sale.released_at: satış geri alındı (iptal). Satır silinmez: tekrar gelen komut aynı sonucu bulur ve yeniden
-- yayınlar; türün izi (slotlar AVAILABLE, havuzun satılanı düşer, aralığın doluluk satırı silinir) geri alınır.
-- resource.closed_at: kaynak kapatıldı; kapalı kaynakta yeni aralık tutması ve yeni etkinlik yok. Yeniden açılmaz.
--
-- Varsayılansız ve boş olabilen sütunlar: tablolar yeniden yazılmaz.
-- Bu dosya uygulandıktan sonra DEĞİŞTİRİLMEZ (ADR-0023); değişiklik yeni bir dosyayla (V14__...).
alter table sale add column released_at timestamptz;
alter table resource add column closed_at timestamptz;
