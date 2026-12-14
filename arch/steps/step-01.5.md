# step-01.5: Mikroservisler ve bağımsız projeler

Karar: [ADR-0005](../adr/0005-mikroservisler-monorepo-bagimsiz-build.md) · Servis haritası: [arch/services.md](../services.md)

## Bu adımda ne yaptık?

- Sistemi DDD bounded context'lerine göre 5 servise böldük. Her servisin sorumluluğu, verisi ve portu
  [services.md](../services.md) dosyasında tanımlı. Bir context map diyagramı da var (Mermaid, GitHub'da çizilir).
- Depo kökünü bir **Gradle composite build** yaptık:

```
train/
├── settings.gradle.kts    # includeBuild("event-service") ...
├── build.gradle.kts       # buildAll, cleanAll görevleri
├── gradlew, gradle/wrapper/
├── gradle/libs.versions.toml
└── event-service/         # kendi settings, wrapper, build dosyası: tam bağımsız
```

## Öğrenilecekler

1. **Bounded context:** Aynı kelime farklı context'lerde farklı anlama gelir. event-service'te "koltuk"
   salon, sıra ve numara demektir; booking-service'te sadece bir kimlik ve fiyattır. Sınırı bu dil farkı çizer.
2. **Context map ilişkileri:** customer-supplier, anti-corruption layer, published language.
   Hangi servisin hangisine bağımlı olduğu ve bu bağımlılığın nasıl korunduğu.
3. **Composite build ve multi-project build farkı:**

   | | Multi-project (`include`) | Composite (`includeBuild`) |
   |---|---|---|
   | Projeler birbirinin sınıflarını görebilir mi? | Evet, `project(":x")` ile | Hayır, yalıtılmışlar |
   | Her proje tek başına build edilebilir mi? | Hayır | Evet |
   | Ortak yapılandırma | Kökten (`subprojects {}`) | Yok, her build kendi başına |
   | Kökten toplu görev | Doğal | `gradle.includedBuilds` ile |

4. **Microservice premium:** Mikroservisler bedava değildir. Bu projede bu maliyeti öğrenme için bilerek ödüyoruz.
   Gerçek bir projede önce modüler monolit (Spring Modulith) ile başlamak çoğu zaman daha doğrudur. ADR'de ayrıntılı tartışılıyor.

## Kendin dene

```powershell
# Kökten: tüm servisleri build et
.\gradlew.bat buildAll

# Kök build'in görevleri
.\gradlew.bat tasks --group ticketing

# Included build'in tek bir görevini kökten çalıştır
.\gradlew.bat :event-service:bootRun

# Servisin kendi klasöründen, tamamen bağımsız
cd event-service
.\gradlew.bat build
```

## Alıştırmalar

1. Kök `settings.gradle.kts` dosyasında `includeBuild("event-service")` yerine `include("event-service")` yazın.
   - `.\gradlew.bat buildAll` çalıştırın: `BUILD SUCCESSFUL`, ama event-service **hiç build edilmedi**!
     Neden? (*İpucu:* `buildAll`, `gradle.includedBuilds` listesine bakıyor. Bu liste şimdi ne içeriyor?)
     Sessizce hiçbir şey yapmayan bir görev, hata veren bir görevden daha tehlikelidir.
   - `.\gradlew.bat :event-service:build --no-configuration-cache` çalıştırın:
     `Cannot resolve external dependency ... because no repositories are defined`.
     Neden? Alt proje olunca event-service'in **kendi `settings.gradle.kts` dosyası yok sayılır**. Depo tanımları ve
     catalog içe aktarımı da o dosyadaydı. Bağımsız build ile alt proje arasındaki fark tam olarak bu.
   - Değişikliği geri alın.
2. [services.md](../services.md) dosyasındaki context map'e bakın. booking-service'in event-service'e senkron
   bağımlılığı var. event-service çökerse rezervasyon ne olur? Bu sorunun cevabını step-07'de (resilience) vereceğiz.
   Şimdiden bir tahmin yazın.
3. "Koltuk" kelimesinin her bounded context'teki anlamını bir tabloya yazın. Aynısını "ödeme" için de yapın.

## Sonraki adım

[`step-01.6`](step-01.6.md): Test stratejisi (ADR-0006)
