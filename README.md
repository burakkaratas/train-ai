# 🎟️ Ticketing: Spring Boot 4 Mikroservis Öğreticisi

Etkinlik ve bilet rezervasyonu alanında, adım adım ilerleyen, interaktif bir öğretici proje.

Her adım küçük **tek bir karar** içerir ve bir git tag'i ile işaretlenir (`step-01.1`, `step-01.2`, ...).
Her kararın gerekçesi, değerlendirilen alternatifler ve kaynaklar ile birlikte bir **ADR** olarak yazılır.

## Nereden başlamalı?

| Doküman | İçerik |
|---|---|
| [arch/README.md](arch/README.md) | Mimari dokümanların giriş noktası |
| [arch/roadmap.md](arch/roadmap.md) | Tüm adımların yol haritası |
| [arch/adr/README.md](arch/adr/README.md) | Mimari karar kayıtları (ADR) indeksi |
| [arch/steps/](arch/steps/) | Her adımın anlatımı ve deneme komutları |

## Bir adımı incelemek

```bash
git tag --list "step-*"          # tüm adımlar
git checkout step-01.1           # o adımdaki hale geç
git diff step-01.1 step-01.2     # iki adım arasında ne değişti?
git checkout main                # son hale dön
```
