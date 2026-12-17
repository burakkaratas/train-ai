import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.artifacts.MinimalExternalModuleDependency
import org.gradle.api.artifacts.ExternalModuleDependencyBundle
import org.gradle.api.artifacts.VersionCatalog
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.api.provider.Provider
import org.gradle.kotlin.dsl.getByType

// Convention plugin'lerde (precompiled script plugin) "libs.xxx" tip güvenli erişimcileri ÜRETİLMEZ:
// Gradle, eklentinin hangi catalog'u olan bir projeye uygulanacağını derleme anında bilemez (gradle/gradle#15383).
// Bu yüzden catalog'a isimle erişiyoruz. Yanlış bir isim, build başında anlaşılır bir hata verir.

internal val Project.catalog: VersionCatalog
    get() = extensions.getByType<VersionCatalogsExtension>().named("libs")

internal fun Project.library(alias: String): Provider<MinimalExternalModuleDependency> =
    catalog.findLibrary(alias).orElseThrow {
        GradleException("infra/gradle/libs.versions.toml içinde '$alias' kütüphanesi yok")
    }

internal fun Project.bundle(alias: String): Provider<ExternalModuleDependencyBundle> =
    catalog.findBundle(alias).orElseThrow {
        GradleException("infra/gradle/libs.versions.toml içinde '$alias' bundle'ı yok")
    }

internal fun Project.versionOf(alias: String): String =
    catalog.findVersion(alias).orElseThrow {
        GradleException("infra/gradle/libs.versions.toml içinde '$alias' sürümü yok")
    }.requiredVersion
