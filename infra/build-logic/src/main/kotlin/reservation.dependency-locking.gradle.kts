// Convention plugin: bağımlılık kilitleme (ADR-0058). Kullanım: plugins { id("reservation.dependency-locking") }
//
// Her yapılandırmanın (compileClasspath, testRuntimeClasspath, pitest, errorprone, gatling...) çözdüğü sürümler,
// geçişliler dahil, projenin kökündeki gradle.lockfile'a yazılır. Build o dosyadaki sürümlerden başkasını kabul etmez.
//
// Katalog doğrudan bağımlılıkları sabitliyor, BOM'lar geçişlilerin çoğunu. Ama BOM'un dışında kalan bir geçişli
// (bir eklentinin, bir test aracının bağımlılığı) Maven Central'a yeni sürüm gelince kendiliğinden değişebilir.
// Kilit bunu görünür kılar: sürüm ancak lock dosyasını değiştiren bir commit'le değişir, PR'da diff olarak görünür.
//
// Güncelleme: ./gradlew dependencies --write-locks (Dependabot da lock dosyasını kendisi günceller).
// STRICT: kilidi olmayan bir yapılandırma çözülürse build düşer. Yeni bir araç eklenince lock dosyası da güncellenmek
// zorunda kalır; sessizce kilitsiz kalan yapılandırma olmaz.

dependencyLocking {
    lockAllConfigurations()
    lockMode = LockMode.STRICT
}
