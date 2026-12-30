-- step-15.6 (ADR-0106): yenileme ve bildirimler.
--
-- Bu dosya uygulandıktan sonra DEĞİŞTİRİLMEZ (ADR-0023); değişiklik yeni bir dosyayla (V4__...).
--
-- Genişletme: sütunların hepsi boş olabilir, eski sürümün podları yazmaya devam eder; yalnızca katalog değişir.

-- Yenileme hatırlatmasının gideceği an; gittiyse boş.
alter table membership add column remind_at timestamptz;
-- Hatırlatmada bildirilen, dönem sonunda geçilecek plan sürümü. Yabancı anahtar yok: numara plan_version'dan okunup
-- yazılır, orada satır silinemez (V1); kısıt her üyelik yazmasında bir denetim daha olurdu.
alter table membership add column renewal_version integer;
-- Alınamayan yenileme ücretinin kendiliğinden yeniden deneneceği an.
alter table membership add column payment_retry_at timestamptz;
-- Bildirimlerin alıcısı, üye olurken token'dan. Kişisel veri; hesap silinince temizlenir (step-15.8).
alter table membership add column contact_email varchar(320);
alter table membership add column contact_locale varchar(35);

-- step-15.4'te dönemi bitince PAST_DUE kalan üyeliklerin ücreti hiç istenmedi ve bakacakları bir an yok. İş onları bir kez
-- alır: ödeme süreleri çoktan geçtiği için EXPIRED olur, müşteri yeniden üye olabilir.
update membership set due_at = now() where status = 'PAST_DUE' and due_at is null;
