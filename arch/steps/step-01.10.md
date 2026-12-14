# step-01.10: Derleme zamanı hata analizi, Error Prone ve NullAway

Karar: [ADR-0009](../adr/0009-derleme-zamani-hata-analizi-error-prone-ve-nullaway.md)

## Bu adımda ne yaptık?

`build-logic`'e dördüncü convention plugin'i ekledik: `ticketing.error-prone`. `ticketing.java-conventions` bunu uyguluyor,
yani **beş servisin hepsi** alıyor. Servis dosyalarında değişiklik yok.

```
build-logic/src/main/kotlin/
├── ticketing.java-conventions.gradle.kts    -> code-style + error-prone'u uygular
├── ticketing.code-style.gradle.kts          (step-01.9)
├── ticketing.error-prone.gradle.kts         Error Prone + NullAway + -Werror
└── ticketing.spring-boot-service.gradle.kts
```

Artık `@NullMarked` bir sözleşme. step-01.3'ten beri paketlerimizde duruyordu, ama onu denetleyen bir araç yoktu:

```java
// event-service, @NullMarked paket
String name() {
    return null;   // step-01.9: derlenir, çalışma anında NPE
}                  // step-01.10: error: [NullAway] returning @Nullable expression from method with @NonNull return type
```

## Eski ve yeni

| | Eski (step-01.9) | Yeni (step-01.10) |
|---|---|---|
| `@NullMarked` | Sadece belgeleme | NullAway ile derleyicide denetleniyor |
| `return null;` | Derlenir | `[NullAway]` derleme hatası |
| `env.getProperty("x").length()` | Derlenir | `[NullAway]` hatası: Spring 7 API'si `@Nullable` dönüyor |
| `s.trim();` (sonuç kullanılmıyor) | Derlenir | `[ReturnValueIgnored]` derleme hatası |
| `name == "main"` | Checkstyle hatası | Error Prone `[ReferenceEquality]`, derleme anında |
| javac / Error Prone uyarıları | Yazdırılır, build geçer | `-Werror`: build kırılır |
| Ayrı bir analiz görevi | — | Yok: `compileJava` kendisi kırılır |

## Öğrenilecekler

1. **Derleyici eklentisi:** Error Prone, ayrı bir araç değil, javac'a takılan bir eklenti. Gradle'da `errorprone` adlı ayrı bir
   configuration'a eklenir; bu configuration sadece derleyicinin classpath'idir ve uygulama jar'ına girmez:

   ```kotlin
   dependencies {
       errorprone(library("errorprone-core"))
       errorprone(library("nullaway"))
   }
   ```

2. **JDK 16+ ve iç API'ler:** Error Prone javac'ın iç sınıflarını kullanır. JDK 16'dan beri bunlar varsayılan olarak kapalı (JEP 396).
   `net.ltgt.errorprone` eklentisi gereken `--add-exports` / `--add-opens` argümanlarını toolchain'e bakarak kendisi ekler.

3. **Spring'in null güvenliği bize de geçiyor:** Spring Framework 7 API'leri `@NullMarked`. `Environment.getProperty(...)`
   `@Nullable` döndüğü için NullAway, sonucun kontrol edilmeden kullanılmasını yakalıyor. Biz hiçbir şey eklemeden Spring'in
   anotasyonlarından yararlanıyoruz.

4. **Kapsam koddan geliyor:** `OnlyNullMarked=true` ayarı, sadece `@NullMarked` olan paketleri denetliyor. Test sınıfları da aynı
   paketteyse (`com.ticketing.event.system`) main'deki `package-info.java` onları da kapsıyor. Bunu deneyerek gördük.
   Tuzak: `package-info.java` dosyası unutulan yeni bir paket **sessizce** denetim dışı kalır. Bunu step-01.11'de ArchUnit ile kapatacağız.

5. **Testlerde assertion'lar:** `assertThat(x).isNotNull();` satırından sonra `x.length()` normalde NullAway hatası verir.
   `HandleTestAssertionLibraries` seçeneği açıkken NullAway, assertion'ın `x`'in null olmadığını kanıtladığını anlıyor.

6. **İki aracın aynı kuralı denetlememesi (ADR-0008 ilkesi):** `-Werror` ile javac'ın `-Xlint` uyarıları (`[overrides]`,
   `[fallthrough]`) ve Error Prone'un `[ReferenceEquality]` kontrolü artık build'i kırıyor. Bu yüzden Checkstyle'daki `EqualsHashCode`,
   `FallThrough` ve `StringLiteralEquality` kurallarını çıkardık. Not: `[overrides]` küçük harfle yazılmış, bu javac'ın kendi uyarısı;
   `[ReturnValueIgnored]` gibi büyük harfle başlayanlar Error Prone'dan geliyor.

7. **Maliyet:** event-service'in üç derleme görevi Error Prone olmadan ~1,5 sn, Error Prone ile ~4,5 sn sürdü. Fark, kod miktarından değil,
   her derleme görevinde Error Prone'un yüklenmesinden geliyor.

## Kendin dene

```powershell
cd event-service
.\gradlew.bat compileJava compileTestJava    # Error Prone + NullAway derlemenin içinde çalışır
```

## Alıştırmalar

Her alıştırmadan sonra değişikliği geri alın (`git checkout -- .`). Hepsini `.\gradlew.bat compileJava` ile deneyin.

1. `ThreadInfoController.java` dosyasının sonuna şunu ekleyin. Hata mesajını okuyun, sonra dönüş tipini
   `@Nullable String` yapıp (`org.jspecify.annotations.Nullable`) tekrar deneyin.

   ```java
   class Ex1 {
       String name() {
           return null;
       }
   }
   ```

2. `@Nullable String nick;` alanı olan bir sınıfta `return nick.length();` yazın. Sonra `return nick == null ? 0 : nick.length();`
   yazın. NullAway, `if` kontrolünden sonraki satırda `nick`'in null olmadığını nasıl biliyor?
3. Metodun içine `current.getName().trim();` ekleyin. Hangi araç, hangi kontrolle durdurdu? Neden bu bir hata?
   (İpucu: `String` değişmez, `trim()` yeni bir string döner.)
4. Spring API'si: aşağıdaki sınıfı ekleyin. `Environment.getProperty` için hangi düzeltme yolları var?
   (`getRequiredProperty`, `getProperty(key, default)`, null kontrolü)

   ```java
   class Ex4 {
       int port(org.springframework.core.env.Environment env) {
           return env.getProperty("server.port").length();
       }
   }
   ```

5. `event-service/src/main/java/com/ticketing/event/system/package-info.java` dosyasındaki `@NullMarked` satırını yorum satırı yapın ve
   1. alıştırmayı tekrarlayın. Neden artık derleniyor? Bu, step-01.11'deki ArchUnit kuralının neden gerektiğini gösteriyor.
6. `boolean isMain(String n) { return n == "main"; }` yazın. Çıktıda önce `warning:`, sonra
   `error: warnings found and -Werror specified` görünüyor. `-Werror` olmasaydı ne olurdu?

## Sonraki adım

[`step-01.11`](step-01.11.md): Paket yapısı ve ArchUnit (ADR-0010). İlk kurallardan biri: `com.ticketing` altındaki her paket `@NullMarked` olmalı.
