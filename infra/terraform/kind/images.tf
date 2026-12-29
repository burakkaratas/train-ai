# İmajlar host'tan cluster'a yüklenir (kind_load): düğümler dış kayıtlara gitmez, yavaş bir ağda Helm'in beklemesi
# indirmeye takılmaz.
locals {
  services = toset(["api-gateway", "inventory-service", "booking-service", "payment-service", "notification-service", "saga-service", "membership-service", "reporting-service", "backoffice-service", "web-bff"])

  envoy_gateway_version = "v1.10.1"
  # ClickHouse'un operatörü (ADR-0086): chart'ın ve imajın sürümü aynı (appVersion).
  clickhouse_operator_version = "0.28.0"

  # Altyapı imajları chart'ın kendi değerlerinden: sürüm tek yerde (infra/helm/reservation-infra/values.yaml).
  infra_values = yamldecode(file("${local.helm}/reservation-infra/values.yaml"))
  external_images = toset(concat(
    [
      "docker.io/envoyproxy/gateway:${local.envoy_gateway_version}",
      # Envoy Gateway'in yönettiği proxy imajı: docker run envoyproxy/gateway:<sürüm> version
      "docker.io/envoyproxy/envoy:distroless-v1.40.2",
      "docker.io/altinity/clickhouse-operator:${local.clickhouse_operator_version}",
    ],
    [for component in ["postgres", "redis", "keycloak", "keycloakDb", "kafka", "registry", "mailpit", "clickhouse"] : local.infra_values[component].image],
    [local.infra_values.otel.collectorImage, local.infra_values.otel.lgtmImage],
  ))

  # İmajın etiketi kimliğinden: imaj değişince etiket değişir, Helm kopyaları yeniler ("latest" ile yenilemezdi).
  service_tags = {
    for service, image in data.external.service_image :
    service => substr("local-${trimprefix(image.result.id, "sha256:")}", 0, 18)
  }
}

# Dış imaj host'ta bir kez çekilir; varsa çekilmez (docker pull, imaj yerelde olsa da kayda gider). Komut Windows'un
# cmd'sinde de sh'de de aynı: "||" ikisinde de var, yönlendirme yok.
resource "terraform_data" "pull" {
  for_each         = local.external_images
  triggers_replace = each.key

  provisioner "local-exec" {
    command = "docker image inspect --format . ${each.key} || docker pull -q ${each.key}"
  }
}

resource "kind_load" "external" {
  for_each     = local.external_images
  image        = each.key
  cluster_name = kind_cluster.this.name

  depends_on = [terraform_data.pull]
}

# Servis imajı host'ta olmalı: (cd <servis> && ./gradlew bootBuildImage). Yoksa plan "No such image" ile durur.
data "external" "service_image" {
  for_each = local.services
  program  = ["docker", "image", "inspect", "--format", "{\"id\":\"{{.Id}}\"}", "reservation/${each.key}:latest"]
}

resource "terraform_data" "service_tag" {
  for_each         = local.services
  triggers_replace = local.service_tags[each.key]

  provisioner "local-exec" {
    command = "docker tag reservation/${each.key}:latest reservation/${each.key}:${local.service_tags[each.key]}"
  }
}

# kind_load imajı önce geçici bir tar dosyasına yazar (docker save), sonra düğümlere kopyalar. Servis imajları dış
# imajlardan sonra: aynı anda diskte duran tar dosyaları yarıya iner. Hepsi birden yüklenince boş alanı 4,6 GB olan
# bir diskte dış imajların beşi de "failed to save image" ile düştü (step-05.13).
resource "kind_load" "service" {
  for_each     = local.services
  image        = "reservation/${each.key}:${local.service_tags[each.key]}"
  cluster_name = kind_cluster.this.name

  depends_on = [terraform_data.service_tag, kind_load.external]
}
