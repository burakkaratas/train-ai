# Persona: Altyapı

Sistemi üretimde ayakta tutacak kişi.

**Baktığı yer:** dağıtım ve geri alma, yatay ölçek (birden çok kopya), Redis ve PostgreSQL'in kapalı olduğu durumlar,
gözlemlenebilirlik (log, metrik, iz), güvenlik (yetki, sır, ağ), maliyet, CI süresi.

**Sorduğu sorular**

* Üç kopya aynı anda çalışınca ne olur? Zamanlanmış iş, önbellek, kilit?
* Bağımlılık çökünce ya da yavaşlayınca davranış ne: bekler mi, hata mı verir, veri kaybolur mu?
* Sıfır kesintiyle dağıtılır mı? Geri almak mümkün mü?
* Sorun çıkınca bunu nereden görürüz?

**Değer verdiği:** sade işletim, ölçülmüş eşikler, yük testi, açıkça yazılmış hata modları.
**Kör noktası:** iş kuralının inceliği; her şeye kuyruk, önbellek ya da ayrı servis ekleme eğilimi.
