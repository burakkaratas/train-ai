# step-01.9: Kod stili, Spotless ve Checkstyle

Karar: [ADR-0008](../adr/0008-kod-stili-spotless-ve-checkstyle.md)

## Bu adımda ne yaptık?

`build-logic`'e üçüncü bir convention plugin ekledik: `ticketing.code-style`. `ticketing.java-conventions` bunu
uyguluyor, yani **beş servisin hepsi** onu alıyor ve hiçbir servisin dosyası değişmedi.

```
build-logic/src/main/
├── kotlin/ticketing.code-style.gradle.kts     Spotless + Checkstyle ayarları
└── resources/checkstyle/checkstyle.xml        Checkstyle kuralları (eklentiyle birlikte gelir)
```

İki aracın iş bölümü:

| | Spotless + palantir-java-format | Checkstyle |
|---|---|---|
| Neyi denetler? | **Biçim:** girinti, boşluk, satır kırma, import sırası | **Kurallar:** isimlendirme, yıldızlı import, `System.out`, `sun.*` |
| Düzeltir mi? | Evet: `spotlessApply` | Hayır, sadece raporlar |
| Ne zaman çalışır? | `check` içinde `spotlessCheck` | `check` içinde `checkstyleMain`, `checkstyleTest`, `checkstyleIntegrationTest` |

Kök build'e yeni bir görev eklendi:

```powershell
.\gradlew.bat formatAll    # 5 serviste spotlessApply
```

Mevcut kod ilk kez formatlandı (8 dosya). Örneğin:

```java
// önce
return new ThreadInfo(current.toString(), current.isVirtual(), Runtime.version().toString());

// sonra
return new ThreadInfo(
        current.toString(), current.isVirtual(), Runtime.version().toString());
```

## Eski ve yeni

| | Eski (step-01.8) | Yeni (step-01.9) |
|---|---|---|
| Biçim | Kimin IDE'si nasıl ayarlıysa | palantir-java-format, her makinede aynı |
| Biçim hatası | Code review'da yorum | `spotlessCheck` diff gösterir, `spotlessApply` düzeltir |
| `import java.util.*;` | Geçer | `[AvoidStarImport]` build'i kırar |
| `System.out.println` | Geçer | `[noSystemOut]` build'i kırar, Türkçe mesaj |
| Config dosyası | — | `build-logic` jar'ının içinde; servislerde dosya yok |

## Öğrenilecekler

1. **Biçim ve kural ayrı işlerdir.** Formatlayıcı biçimi otomatik düzeltir; Checkstyle'a sadece formatlayıcının düzeltemeyeceği kuralları
   verdik. Hazır `google_checks.xml` 2 boşluk girinti bekler, palantir 4 boşluk üretir. İkisini birlikte kullanmak, birinin
   düzelttiğini diğerinin hata saymasına yol açar.

2. **palantir'in 80 sütun kuralı:** Satır sınırı 120 sütun, ama bir metot zincirinde **son noktanın** 80. sütundan önce olması gerekir.
   Yoksa zincir veya argümanlar alt alta kırılır. Yukarıdaki `ThreadInfo` örneği 101 karakterdi; 120'nin altında olduğu hâlde
   `Runtime.version().toString()` zincirinin son noktası 80. sütunu geçtiği için kırıldı. Bunu deneyerek ölçtük:
   düz bir metin birleştirmesi 113 sütunda bile kırılmadı.
   ([palantir README: Optimised for code review](https://github.com/palantir/palantir-java-format#optimised-for-code-review))

3. **Eklentiyle birlikte gelen kaynak dosya:** `checkstyle.xml`, `build-logic`'in `src/main/resources` klasöründe ve jar'la
   birlikte dağıtılıyor. Convention plugin onu classpath'ten okuyor:

   ```kotlin
   config = resources.text.fromString(object {}.javaClass.getResource("/checkstyle/checkstyle.xml")!!.readText())
   ```

   Tuzak: `javaClass` yazmak yetmiyor. Precompiled script içinde `javaClass` Project'in sınıfını verir ve kaynak Gradle'ın
   classloader'ında aranır. `object {}` ise `build-logic` içinde derlendiği için doğru jar'a bakar. (İlk denemede tam bu hatayı aldık.)

4. **Sürüm okuma:** Convention plugin araç sürümlerini catalog'dan okuyor: `versionOf("checkstyle")`. Sürümler catalog'da ayrıca
   kütüphane olarak da tanımlı, çünkü Dependabot sadece kütüphane ve eklenti satırlarını güncelliyor.

5. **Kuralı susturmak:** `SuppressWarningsHolder` ve `SuppressWarningsFilter` modülleri sayesinde bir kural tek bir yerde
   `@SuppressWarnings("checkstyle:noSystemOut")` ile kapatılabilir. `noSystemOut`, kurala config'de verdiğimiz `id`'dir.

## Kendin dene

```powershell
cd event-service
.\gradlew.bat spotlessCheck        # biçim doğru mu?
.\gradlew.bat spotlessApply        # biçimi düzelt
.\gradlew.bat checkstyleMain       # kurallar
start build\reports\checkstyle\main.html
```

## Alıştırmalar

Her alıştırmadan sonra değişikliği geri alın (`git checkout -- .`).

1. `ThreadInfoController.java` içinde `Thread current = Thread.currentThread();` satırını
   `Thread   current=Thread.currentThread() ;` yapın ve `.\gradlew.bat spotlessCheck` çalıştırın.
   Diff'te `·` ve `-`/`+` işaretleri ne gösteriyor? Sonra `.\gradlew.bat spotlessApply` çalıştırıp dosyaya bakın.
2. Aynı dosyaya `import java.util.*;` ekleyin ve metodun içinde `List<String> l = new ArrayList<>();` yazın.
   `.\gradlew.bat spotlessApply checkstyleMain` çalıştırın. Formatlayıcı importu düzeltti mi? Hangi araç, hangi kuralla durdurdu?
3. Metodun içine `System.out.println(current);` ekleyin ve `.\gradlew.bat checkstyleMain` çalıştırın. Mesajı okuyun.
   Sonra metodun üstüne `@SuppressWarnings("checkstyle:noSystemOut")` ekleyip tekrar çalıştırın.
4. `import sun.misc.Unsafe;` ekleyin ve metotta `Class<?> u = Unsafe.class;` yazın. Derleyici bunu kabul ediyor mu? Checkstyle ediyor mu?
   (İpucu: `[IllegalImport]`. JDK iç API'leri sürümden sürüme değişebilir veya kaldırılabilir.)
5. `build-logic/src/main/resources/checkstyle/checkstyle.xml` içine `<module name="LineLength"><property name="max" value="80"/></module>`
   ekleyin (`TreeWalker` içine değil, `Checker` altına) ve `.\gradlew.bat buildAll` çalıştırın.
   Kaç servis etkilendi? Raporda 124 karakterlik bir satır da var: 120 sınırlı formatlayıcı onu neden kırmadı?
   (İpucu: satır bir Javadoc yorumu; palantir yorumları varsayılan olarak sarmaz.) Formatlayıcıyla çakışan bir kural
   eklememenin nedenini ADR-0008'deki kurallarla karşılaştırın.

## Sonraki adım

[`step-01.10`](step-01.10.md): Derleme zamanı hata analizi, Error Prone ve NullAway (ADR-0009). JSpecify `@NullMarked` paketlerinde
`null` hataları derleyicide yakalanacak.
