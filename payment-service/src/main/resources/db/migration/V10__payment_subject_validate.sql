-- step-15.4 (ADR-0104): V8'in kısıtı var olan ödemelerde de doğrulanır. Ayrı göçte: aynı işlemde olsaydı V8'in ACCESS
-- EXCLUSIVE kilidi tarama boyunca tutulurdu. VALIDATE yalnızca SHARE UPDATE EXCLUSIVE alır, okuma ve yazma sürer.
--
-- Bu dosya uygulandıktan sonra DEĞİŞTİRİLMEZ; değişiklik yeni bir dosyayla yapılır (V11__...).
alter table payment validate constraint payment_subject_check;
