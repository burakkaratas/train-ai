# step-05.9: Konteyner imajı, Trivy taraması ve smoke test

Karar: [ADR-0049](../adr/0049-konteyner-imaji-trivy-smoke.md) · Ortam profilleri: [ADR-0045](../adr/0045-ortam-profilleri.md) ·
Bağımlılık güvenliği: [ADR-0021](../adr/0021-dependency-security.md) · Build-logic: [ADR-0007](../adr/0007-ortak-build-mantigi-build-logic-convention-plugin.md)

## Bu adımda ne yaptık?

Servisler ilk kez bir konteyner imajı olarak çalışıyor. Beş servis aynı yoldan imaj alıyor; imajlar ve depo Trivy ile
taranıyor; beş imaj compose'da birlikte açılıp gateway üzerinden bir rezervasyonu ödemeye kadar götürüyor.

```text
infra/build-logic/.../reservation.container-image.gradle.kts   bootBuildImage: Paketo builder ve run image sabit, health-checker
infra/gradle/libs.versions.toml                                 paketo-builder, paketo-run-image, paketo-health-checker
infra/compose.apps.yaml                                         beş servis, test profili, sağlık denetimi, yalnızca gateway dışarıda
infra/smoke/smoke.sh                                            token -> kaynak -> etkinlik -> tutma -> rezervasyon -> ödeme
infra/trivy/image.yaml                                          imaj: açık ve sır; düzeltmesi olan CRITICAL düşürür
infra/trivy/config.yaml                                         depo: K8s, Helm, Terraform, Dockerfile ve sır; HIGH+ düşürür
infra/trivy/trivyignore.yaml                                    istisnalar: gerekçe ve bitiş tarihiyle
.github/workflows/image.yml                                     image (5 servis) -> smoke; config
```

1. **İmaj: `bootBuildImage`.** Spring Boot'un Gradle eklentisi Cloud Native Buildpacks ile imaj üretir; Dockerfile
   yok. Paketo buildpack'leri JRE'yi (BellSoft Liberica 25), CA sertifikalarını, bellek hesabını ve SBOM'u ekler.
2. **Sürümler sabit.** Builder `ubuntu-resolute-builder:0.1.89`, run image `ubuntu-resolute-run-tiny:0.0.66`. "tiny"
   imajda kabuk ve paket yöneticisi yok; yalnızca 11 işletim sistemi paketi.
3. **Root değil.** İmaj `cnb` kullanıcısıyla (1002:1001) çalışır.
4. **Sağlık denetimi kabuksuz.** `curl` olmadığı için Paketo'nun health-checker buildpack'i küçük bir HTTP istemcisi
   (Tiny Health Checker) ekler; compose onu `THC_PORT` ve `THC_PATH=/actuator/health` ile çağırır.
5. **Trivy iki iş.** İmaj taraması açık ve sır arar, düzeltmesi yayımlanmış CRITICAL açıkta düşer; HIGH bulgular iş
   özetinde listelenir. Depo taraması yanlış yapılandırma ve sır arar: bugün depoda K8s, Helm ya da Terraform yok,
   step-05.10 ve step-05.11'le geldiklerinde zaten denetlenecekler.
6. **Trivy commit SHA'sıyla.** trivy-action'ın etiketleri Mart 2026'da zararlı commit'lere taşındı; iş akışı etiketi
   değil, imzalı commit'in tam SHA'sını kullanır. Trivy'nin sürümü de sabit (0.77.0).
7. **Smoke testi.** `infra/compose.apps.yaml` beş servisi altyapının üstüne ekler (`test` profili, parolalar ortamdan).
   `smoke.sh` gateway üzerinden gerçek bir akış yürütür: beş servis, PostgreSQL, Redis ve Keycloak aynı istekte.
8. **Smoke'un bulduğu hata: gateway'in süresi.** Gateway platformun 2 saniyelik okuma süresini alıyordu. Isınmamış
   inventory'nin ilk yayınlama isteği 2 saniyeyi geçti: istemci 502 aldı, etkinlik ise yayınlanmıştı. Gateway'in
   proxy'si artık 10 saniye bekler (`ProxyTimeoutConfiguration`); arkasındaki zincirden (booking → payment → inventory)
   uzun. Gateway'in servis istemcileri platformun 2 saniyesinde kalır: ilk denemede süreyi bütün istemcilere vermiştim,
   `ServiceCallIT` düştü.

## Öğrenilecekler

* **Buildpack nedir?** Kaynağı (burada jar'ı) inceleyip imaj katmanları ekleyen küçük programlar. Builder bunları ve
  build ortamını taşır; run image çalışma zamanının tabanı. Dockerfile'daki adımları buildpack'ler yazar.
* **Katmanlar neden önemli?** Spring Boot jar'ı katmanlara ayırır (bağımlılıklar, snapshot'lar, uygulama). Kod
  değişince yalnızca uygulama katmanı değişir; kayda itilen ve çekilen de yalnızca o.
* **JVM belleği konteynerden.** Memory calculator `-Xmx`'i konteynerin sınırından hesaplar: sınır − (iş parçacığı
  sayısı × yığın) − kod önbelleği − metaspace. 768 MB'ta yığına ~124 MB kalıyor; sınırı seçmek bir ölçüm işi.
* **"latest" tekrarlanabilir değil.** Paketo builder'ı her hafta yeniden yayımlar. Sürümü sabitlemek aynı kaynaktan
  aynı imajı verir; yükseltme bilinçli bir commit olur.
* **Tarayıcının kendisi de tedarik zinciri.** Bir etiket (`v0.33.1`) herhangi bir commit'e taşınabilir; commit SHA'sı
  taşınamaz. İmzalı commit ve değiştirilemez sürüm ikinci güvence.
* **Düzeltmesi olmayan açık.** Trivy "affected" durumundaki açıkları da listeler; yükseltecek sürüm yoksa kapının
  düşmesi kimseye yaramaz. `ignore-unfixed` bu yüzden kapıda açık, raporda kapalı.
* **İki tarayıcı, tek karar.** dependency-check (ADR-0021) jar'lardaki açıklarda CVSS 7+'da kırar; Trivy'nin kapısı
  imajın işletim sistemi ve JRE'si için. Aynı açık iki yerde görünebilir, kırma kararı birinde.
* **Zaman aşımı sırası.** Dıştaki bekleyiş içtekilerin toplamından uzun olmalı. Gateway 2 saniyede, booking'in
  payment çağrısı da 2 saniyede keserse gateway önce pes eder: istemci "başarısız" görür, işlem arkada başarılı.
  Para alan isteklerde `Idempotency-Key` bu yüzden var: istemci aynı anahtarla tekrar sorup sonucu öğrenir.
* **BOM bir öneri.** Spring Boot'un BOM'u `platform()` ile gelir (ADR-0004): çakışmada Gradle en yüksek sürümü seçer.
  Eski, açıklı bir sürümü yazmak onu imaja sokmaz; yeni bir sürümü yazmak ise BOM'un önüne geçer. Trivy'nin
  gördüğü, Gradle'ın çözdüğüdür (`./gradlew dependencyInsight`).
* **Bulgunun yeri.** Uygulamanın jar'ları temizken HIGH bulgular Paketo'nun Go yardımcılarından geliyor: imaj yalnızca
  bizim kodumuz değil. Onları builder'ın sürümü düzeltir.
* **Ölçüm koşulu.** Aynı imaj makine boşken 23 saniyede, imaj build'i ve Trivy çalışırken 88 saniyede açıldı. Bir
  ayarın etkisini (burada `BPL_JVM_THREAD_COUNT`) aynı koşulda, A/B ile ölç: ilk tahmin "yığın dar" idi, yanlış çıktı.
* **Smoke testi neyi sınar?** Testlerin sınamadığını: imajın ortam değişkenleriyle açılması, servislerin birbirini
  compose ağında bulması, Keycloak'un iç adresiyle token doğrulaması.

## Kendin dene

İmajları üret (ilk seferde builder ve JRE indirilir, uzun sürer):

```bash
for s in inventory-service booking-service payment-service notification-service api-gateway; do
  (cd $s && ./gradlew bootBuildImage)
done
docker images 'reservation/*'
docker image inspect reservation/inventory-service:latest --format '{{.Config.User}}'   # 1002:1001
```

Sistemi aç ve smoke testini çalıştır:

```bash
docker compose -f infra/compose.yaml -f infra/compose.apps.yaml up -d --wait
infra/smoke/smoke.sh
docker compose -f infra/compose.yaml -f infra/compose.apps.yaml logs inventory-service | grep "Calculated JVM"
docker compose -f infra/compose.yaml -f infra/compose.apps.yaml down
```

Trivy'yi yerelde, CI'daki kurallarla çalıştır. Önce imajın gerçekten Trivy'nin imzaladığı imaj olduğunu doğrula:

```bash
cosign verify ghcr.io/aquasecurity/trivy:0.77.0 \
  --certificate-identity-regexp '^https://github.com/aquasecurity/trivy/' \
  --certificate-oidc-issuer https://token.actions.githubusercontent.com
trivy image --config infra/trivy/image.yaml reservation/inventory-service:latest
trivy image --severity HIGH,CRITICAL reservation/inventory-service:latest      # rapor
trivy fs --config infra/trivy/config.yaml .
```

## Kır ve gör

| Bozma | Sonuç |
|---|---|
| `k8s/deployment.yaml`: `securityContext.privileged: true` | depo taraması düşer: KSV-0017 (ve KSV-0014, KSV-0118) |
| Helm chart'ında `hostNetwork: {{ .Values.hostNetwork }}`, değer `true` | Trivy chart'ı render eder, KSV-0009 ile düşer |
| Terraform: 22. portu `0.0.0.0/0`'a açan güvenlik grubu | AWS-0107 ile düşer |
| Bir yapılandırma dosyasına sahte GitHub token'ı (`ghp_…`) | sır taraması CRITICAL `github-pat` ile düşer |
| inventory: `implementation("org.apache.logging.log4j:log4j-core:2.14.1")` | düşmez: imaja 2.26.1 girer. BOM (`platform()`) bir öneri, Gradle en yüksek sürümü seçer; eski sürümü zorlamak için `version { strictly("2.14.1") }` |
| İmajın üstüne `log4j-core-2.14.1.jar`'ı bir katmanla ekle (`FROM reservation/inventory-service` + `COPY … /workspace/BOOT-INF/lib/`) ve `trivy image --config infra/trivy/image.yaml` | düşer: CVE-2021-44228 ve CVE-2021-45046, CRITICAL |
| `compose.apps.yaml`: booking'e `SPRING_HTTP_SERVICECLIENT_PAYMENT_BASE_URL: http://payment-service:9999` | smoke ödeme adımında düşer: 502 `PLT-API-0001`, beklenen 422 |
| api-gateway: `ProxyTimeoutConfiguration`'ı sil | `TokenRelayIT.theGatewayWaitsLongerThanOneServiceCall`: 3 saniyede yanıt veren servis için 502, beklenen 200 |
| api-gateway `application.yaml`'a `spring.http.clients.read-timeout: 10s` | `ServiceCallIT.aSlowServiceIsNotWaitedFor` düşer: gateway'in servis istemcisi de 10 saniye bekler |
| Build-logic'ten health-checker'ı çıkar | servisler `unhealthy`: `compose up --wait` düşer |
