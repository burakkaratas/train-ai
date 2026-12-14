# 🎟️ Ticketing: Spring Boot 4 Mikroservis Öğreticisi

Etkinlik ve bilet rezervasyonu alanında, adım adım ilerleyen, interaktif bir öğretici proje.

Her adım küçük **tek bir karar** içerir ve bir git tag'i ile işaretlenir (`step-01.1`, `step-01.2`, ...).
Her kararın gerekçesi, değerlendirilen alternatifler ve kaynaklar ile birlikte bir **ADR** olarak yazılır.

## Nereden başlamalı?

| Doküman | İçerik |
|---|---|
| [arch/README.md](arch/README.md) | Mimari dokümanların giriş noktası |
| [arch/roadmap.md](arch/roadmap.md) | Tüm adımların yol haritası |
| [arch/services.md](arch/services.md) | Servisler, sorumlulukları ve port haritası |
| [arch/testing.md](arch/testing.md) | Test stratejisi ve test türleri |
| [arch/adr/README.md](arch/adr/README.md) | Mimari karar kayıtları (ADR) indeksi |
| [arch/steps/](arch/steps/) | Her adımın anlatımı ve deneme komutları |

## Build

Gereken tek şey JDK 25. Gradle kurulumu gerekmez, wrapper kendini indirir.

```bash
./gradlew buildAll                 # kökten: tüm servisler (test, format ve stil denetimi dahil)
./gradlew formatAll                # kökten: tüm servislerin kodunu formatla (Spotless)
cd event-service && ./gradlew build  # tek bir servis, tamamen bağımsız
```

Servislerin ortak parçaları:

| Klasör | İçerik |
|---|---|
| `build-logic/` | Ortak build ayarları, convention plugin'ler ([ADR-0007](arch/adr/0007-ortak-build-mantigi-build-logic-convention-plugin.md)) |
| `architecture-rules/` | Ortak ArchUnit kuralları, sadece testlerde ([ADR-0010](arch/adr/0010-hexagonal-paket-yapisi-ve-archunit.md)) |

## Bir adımı incelemek

```bash
git tag --list "step-*"          # tüm adımlar
git checkout step-01.1           # o adımdaki hale geç
git diff step-01.1 step-01.2     # iki adım arasında ne değişti?
git checkout main                # son hale dön
```
