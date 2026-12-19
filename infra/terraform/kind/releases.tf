# Helm release'leri (ADR-0050): Envoy Gateway, kind'ın Gateway'i, altyapı (PostgreSQL, Redis, Keycloak), beş servis.
locals {
  root = abspath("${path.module}/../../..")
  helm = "${local.root}/infra/helm"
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
  })]

  # Keycloak'ın HTTPRoute'u Gateway API'nin CRD'sine bağlı: Envoy Gateway ve Gateway önce. Terraform'da sıra
  # dosyadaki sıra değil; bağımlılık yazılmazsa iki release aynı anda başlar ("no matches for kind HTTPRoute").
  depends_on = [kubernetes_secret_v1.this, kind_load.external, terraform_data.gateway_programmed]
}

# Servis chart'ları library chart'a (reservation-lib) bağlı; umbrella da servis chart'larına. Helm'in
# dependency_update'i yalnızca bir düzeyi günceller: alttaki düzey önce kurulur.
resource "terraform_data" "chart_dependencies" {
  for_each         = local.services
  triggers_replace = filesha256("${local.root}/${each.key}/helm/Chart.yaml")

  provisioner "local-exec" {
    command = "helm dependency build ${local.root}/${each.key}/helm"
  }
}

resource "helm_release" "services" {
  name              = "reservation"
  chart             = "${local.helm}/reservation"
  namespace         = kubernetes_namespace_v1.reservation.metadata[0].name
  dependency_update = true
  timeout           = 600

  values = [
    file("${local.helm}/reservation/values-${var.environment}.yaml"),
    yamlencode({ for service in local.services : service => { image = { tag = local.service_tags[service] } } }),
  ]

  depends_on = [
    terraform_data.chart_dependencies,
    kind_load.service,
    helm_release.infra,
    terraform_data.gateway_programmed,
  ]
}
