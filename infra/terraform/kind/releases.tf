# Helm release'leri (ADR-0050): Envoy Gateway, kind'ın Gateway'i, altyapı (PostgreSQL, Redis, Keycloak), beş servis.
locals {
  root = abspath("${path.module}/../../..")
  helm = "${local.root}/infra/helm"

  # Helm sağlayıcısı yerel bir chart'ın değiştiğini yalnızca sürümünden ve değerlerinden anlar: şablon değişip sürüm
  # aynı kalınca plan boş kalır. Chart kaynaklarının özeti bir değer olarak gider; kaynak değişince release yükseltilir.
  chart_sources = {
    kind_gateway = ["${local.helm}/reservation-kind-gateway"]
    infra        = ["${local.helm}/reservation-infra"]
    services     = concat(["${local.helm}/reservation-lib", "${local.helm}/reservation"], [for service in local.services : "${local.root}/${service}/helm"])
  }
  chart_digest = { for name, dirs in local.chart_sources : name => sha256(join("\n", flatten([
    for dir in dirs : [for file in sort(setunion(fileset(dir, "*.yaml"), fileset(dir, "templates/**"))) : "${trimprefix(dir, local.root)}/${file}=${filesha256("${dir}/${file}")}"]
  ]))) }
}

# Gateway API CRD'leri dahil.
resource "helm_release" "envoy_gateway" {
  name             = "eg"
  repository       = "oci://docker.io/envoyproxy"
  chart            = "gateway-helm"
  version          = local.envoy_gateway_version
  namespace        = "envoy-gateway-system"
  create_namespace = true
  timeout          = 600

  depends_on = [kind_load.external]
}

resource "helm_release" "kind_gateway" {
  name      = "reservation-kind-gateway"
  chart     = "${local.helm}/reservation-kind-gateway"
  namespace = kubernetes_namespace_v1.reservation.metadata[0].name
  values    = [yamlencode({ chartDigest = local.chart_digest.kind_gateway })]

  depends_on = [helm_release.envoy_gateway]
}

# Helm, Gateway'in hazır olmasını beklemez (CRD'nin durumu): Envoy Gateway onu programlayana kadar.
resource "terraform_data" "gateway_programmed" {
  triggers_replace = helm_release.kind_gateway.metadata.revision

  provisioner "local-exec" {
    command = "kubectl --context ${kind_cluster.this.context_name} wait --for=condition=Programmed gateway/reservation -n reservation --timeout=180s"
  }
}

resource "helm_release" "infra" {
  name      = "reservation-infra"
  chart     = "${local.helm}/reservation-infra"
  namespace = kubernetes_namespace_v1.reservation.metadata[0].name
  timeout   = 600

  # Hazırlık betikleri compose'unkilerin aynısı, chart'ta kopyası yok.
  values = [yamlencode({
    postgres = { initScript = file("${local.root}/infra/postgres/init/10-service-schemas.sh") }
    redis    = { startScript = file("${local.root}/infra/redis/start.sh") }
    keycloak = { realm = file("${local.root}/infra/keycloak/reservation-realm.json") }
    otel = {
      collectorConfig    = file("${local.root}/infra/otel/collector.yaml")
      lokiConfig         = file("${local.root}/infra/lgtm/loki-config.yaml")
      prometheusConfig   = file("${local.root}/infra/lgtm/prometheus.yaml")
      prometheusRules    = file("${local.root}/infra/lgtm/rules/reservation.yaml")
      grafanaDatasources = file("${local.root}/infra/lgtm/grafana-datasources.yaml")
    }
    chartDigest = local.chart_digest.infra
  })]

  # Keycloak'ın HTTPRoute'u Gateway API'nin CRD'sine bağlı: Envoy Gateway ve Gateway önce. Terraform'da sıra
  # dosyadaki sıra değil; bağımlılık yazılmazsa iki release aynı anda başlar ("no matches for kind HTTPRoute").
  depends_on = [kubernetes_secret_v1.this, kind_load.external, terraform_data.gateway_programmed]
}

# Chart bağımlılıkları (charts/*.tgz) Terraform'dan önce paketlenir: infra/helm/build-dependencies.sh. Helm sağlayıcısı
# dependency_update'i plan anında yapar; burada bir local-exec onu yetiştiremez, umbrella library chart'sız paketlenirdi.
resource "helm_release" "services" {
  name      = "reservation"
  chart     = "${local.helm}/reservation"
  namespace = kubernetes_namespace_v1.reservation.metadata[0].name
  timeout   = 600

  values = [
    file("${local.helm}/reservation/values-${var.environment}.yaml"),
    yamlencode({ for service in local.services : service => { image = { tag = local.service_tags[service] } } }),
    # Canary (ADR-0068): -var canary ile servis başına ikinci Deployment ve HTTPRoute ağırlığı; tag boşsa aynı imaj.
    yamlencode({ for service, c in var.canary : service => { canary = {
      enabled      = true
      weight       = c.weight
      replicaCount = c.replica_count
      image        = { tag = c.tag != "" ? c.tag : local.service_tags[service] }
    } } }),
    yamlencode({ chartDigest = local.chart_digest.services }),
  ]

  depends_on = [
    kind_load.service,
    helm_release.infra,
    terraform_data.gateway_programmed,
  ]
}
