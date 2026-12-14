# step-01.6: Test stratejisi

Karar: [ADR-0006](../adr/0006-test-stratejisi.md) · Yaşayan doküman: [arch/testing.md](../testing.md)

## Bu adımda ne yaptık?

- Test türlerini Gradle **JVM Test Suite**'leri ile ayırdık:

```
event-service/src/
├── main/
├── test/                          # ./gradlew test  (hızlı)
│   ├── java/.../system/
│   │   ├── ThreadInfoControllerTest.java      # unit
│   │   └── ThreadInfoControllerWebTest.java   # slice (@WebMvcTest + MockMvcTester)
│   └── resources/junit-platform.properties    # paralel çalıştırma
└── integrationTest/               # ./gradlew integrationTest  (yavaş)
    └── java/.../EventServiceApplicationIT.java  # uygulama gerçekten ayağa kalkar
```

- **Aynı bileşeni üç seviyede test ettik.** Her seviyenin neyi görüp neyi göremediği:

| Test | Süre | Sanal thread'i görebilir mi? |
|---|---|---|
| Unit: `ThreadInfoControllerTest` | 0.16 sn | Evet, ama sadece testin kendisi `Thread.ofVirtual()` ile başlatırsa |
| Slice: `ThreadInfoControllerWebTest` | 3.6 sn | **Hayır.** MockMvc'de Tomcat yok, istek test thread'inde işlenir |
| Integration: `EventServiceApplicationIT` | 4.2 sn | Evet, gerçek Tomcat sanal thread kullanır |

- **Mockito artık `-javaagent` ile yükleniyor** (JEP 451).
- `check` görevi iki suite'i de çalıştırıyor, hızlı olanlar önce.

## Bu adımda kullandığımız yenilikler

| Yenilik | Eskiden | Şimdi | Nerede? |
|---|---|---|---|
| **JUnit 6** (Boot 4.2 BOM'u ile 6.1.3) | JUnit 5; Platform 1.x, Jupiter 5.x ayrı sürümlerde | Tek sürüm numarası, Java 17 tabanı, JSpecify | Tüm testler |
| **`MockMvcTester`** (Framework 6.2+) | `mockMvc.perform(get(..)).andExpect(jsonPath("$.x", is(..)))` | `assertThat(mvc.get().uri(..)).hasStatusOk().bodyJson()...` | `ThreadInfoControllerWebTest` |
| **`@WebMvcTest` yeni paketi** (Boot 4) | `org.springframework.boot.test.autoconfigure.web.servlet` | `org.springframework.boot.webmvc.test.autoconfigure` | `ThreadInfoControllerWebTest` |
| **`@MockBean` kaldırıldı** (Boot 4) | `@MockBean` | `@MockitoBean` (step-01.9'da kullanılacak) | - |
| **Mockito `-javaagent`** (JEP 451) | Mockito çalışma anında kendini ekler, JDK uyarı verir | Agent JVM başlarken yüklenir | `build.gradle.kts` → `mockitoAgent` |
| **JVM Test Suites** (Gradle) | Tek `src/test` veya üçüncü taraf eklenti | `testing { suites { register<JvmTestSuite>("integrationTest") } }` | `build.gradle.kts` |
| **Gradle 9.6 delegate deprecation'ı** | `val x by configurations.creating`, `val t by getting(...)` | `configurations.create("x")`, `getByName<T>("t")` | `build.gradle.kts` |
| **`Thread.ofVirtual()`** (Java 21) | `new Thread(...)` | `Thread.ofVirtual().name("..").start(..)` | `ThreadInfoControllerTest` |

## Kendin dene

```powershell
cd event-service
.\gradlew.bat test               # sadece unit ve slice testleri
.\gradlew.bat integrationTest    # sadece integration testleri
.\gradlew.bat check              # hepsi (önce test, sonra integrationTest)

# HTML raporları:
#   build/reports/tests/test/index.html
#   build/reports/tests/integrationTest/index.html
```

## Alıştırmalar

1. `ThreadInfoControllerWebTest` içinde `$.virtual` beklentisini `true` yapın ve `.\gradlew.bat test` çalıştırın.
   Test neden kırıldı? Bu davranışı hangi test seviyesi doğrulayabilir?
2. `ThreadInfoControllerTest` içinde `startsWith("25")` ifadesini `startsWith("21")` yapın. AssertJ'nin hata mesajını okuyun.
   Sonra aynı kontrolü `org.junit.jupiter.api.Assertions.assertTrue(info.javaVersion().startsWith("21"))` ile yazın.
   Hangi mesaj size sorunu daha iyi anlatıyor?
3. `build.gradle.kts` dosyasından `jvmArgs("-javaagent:...")` satırını geçici olarak silin. `src/test` altına
   `Mockito.mock(java.util.function.Supplier.class)` çağıran küçük bir test yazın ve `.\gradlew.bat test -i` çalıştırın.
   Çıktıda `Mockito is currently self-attaching` uyarısını bulun. Satırı geri ekleyince uyarı kayboluyor mu?
4. Integration suite'inin bağımlılıklarındaki `implementation(project())` satırını silin. Hata mesajı ne diyor?
   Varsayılan `test` suite'i bu satıra neden ihtiyaç duymuyor?

## Sonraki adım

`step-01.7`: Kod stili, Spotless ve Checkstyle (ADR-0007)
