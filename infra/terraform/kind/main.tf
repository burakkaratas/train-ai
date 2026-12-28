# Yerel ve CI cluster'ı (ADR-0050, ADR-0054): kind, bir kontrol düğümü ve iki işçi düğümü.
#
# Node imajı digest'iyle sabit (kind'ın önerisi): aynı etiket her zaman aynı imaj. Sürümler:
# https://github.com/kubernetes-sigs/kind/releases (v0.33.0, sağlayıcının kullandığı kind).
#
# Dışarıya üç port açılır, compose'daki adreslerin aynısı: 8080 gateway servisi, 8088 web uygulamaları (web-bff, ADR-0100),
# 8180 Keycloak. Üçü de Envoy Gateway'in Service'ine (sabit NodePort'lar, infra/helm/reservation-kind-gateway) gider. Yalnızca 127.0.0.1: ağdaki
# başka makine erişemez. compose'daki Keycloak (8180), gateway (8080) ya da web-bff (8088) çalışırken cluster açılmaz.
#
# State'e kubeconfig ve istemci anahtarı yazılır; sağlayıcı onları hassas işaretlemez. State bu yüzden yerelde kalır
# ve cluster'la birlikte silinir (ADR-0054).
locals {
  cluster_name = "reservation"
  node_image   = "kindest/node:v1.36.4@sha256:099e049362a1526b2db71494e1947aae99bd16290d7c895f2b7ea312e3cbfaed"
}

resource "kind_cluster" "this" {
  name           = local.cluster_name
  wait_for_ready = true

  kind_config {
    kind        = "Cluster"
    api_version = "kind.x-k8s.io/v1alpha4"

    node {
      role  = "control-plane"
      image = local.node_image

      extra_port_mappings {
        container_port = 30080
        host_port      = 8080
        listen_address = "127.0.0.1"
        protocol       = "TCP"
      }
      extra_port_mappings {
        container_port = 30088
        host_port      = 8088
        listen_address = "127.0.0.1"
        protocol       = "TCP"
      }
      extra_port_mappings {
        container_port = 30180
        host_port      = 8180
        listen_address = "127.0.0.1"
        protocol       = "TCP"
      }
    }

    # İki işçi: bir servisin iki kopyası iki düğüme dağılır (topologySpreadConstraints); bir düğüm boşaltılınca
    # (kubectl drain) istekler öbür kopyada sürer.
    node {
      role  = "worker"
      image = local.node_image
    }
    node {
      role  = "worker"
      image = local.node_image
    }
  }
}

# Sağlayıcılar cluster'ın kendi çıktısıyla bağlanır: kubeconfig dosyasına ya da bağlama (context) bağlı değil.
provider "kubernetes" {
  host                   = kind_cluster.this.endpoint
  client_certificate     = kind_cluster.this.client_certificate
  client_key             = kind_cluster.this.client_key
  cluster_ca_certificate = kind_cluster.this.cluster_ca_certificate
}

provider "helm" {
  kubernetes = {
    host                   = kind_cluster.this.endpoint
    client_certificate     = kind_cluster.this.client_certificate
    client_key             = kind_cluster.this.client_key
    cluster_ca_certificate = kind_cluster.this.cluster_ca_certificate
  }
}
