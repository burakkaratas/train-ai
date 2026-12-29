# Birim testleri (ADR-0054): yalnızca plan, sağlayıcılar sahte. Docker, kind ya da cluster gerekmez; CI'da her push'ta.
#
#   (cd infra/terraform/kind && terraform test)
#
# Gerçek kurulum (apply, smoke, destroy) CI'ın kind işinde.

mock_provider "kind" {}
mock_provider "helm" {}
mock_provider "kubernetes" {}

# docker image inspect'in yerine: her servisin imaj kimliği aynı.
mock_provider "external" {
  mock_data "external" {
    defaults = {
      result = { id = "sha256:0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef" }
    }
  }
}

run "cluster_has_one_control_plane_and_two_workers_on_the_pinned_image" {
  command = plan

  assert {
    condition     = [for node in kind_cluster.this.kind_config[0].node : node.role] == ["control-plane", "worker", "worker"]
    error_message = "Bir kontrol düğümü ve iki işçi düğümü bekleniyor."
  }

  assert {
    condition     = alltrue([for node in kind_cluster.this.kind_config[0].node : strcontains(node.image, "@sha256:")])
    error_message = "Node imajı digest'iyle sabit olmalı."
  }
}

run "ports_listen_only_on_localhost" {
  command = plan

  assert {
    condition = alltrue([
      for mapping in kind_cluster.this.kind_config[0].node[0].extra_port_mappings : mapping.listen_address == "127.0.0.1"
    ])
    error_message = "Port eşlemeleri yalnızca 127.0.0.1'e bağlanmalı; ağdaki başka makine erişemez."
  }

  assert {
    condition     = join(",", sort([for mapping in kind_cluster.this.kind_config[0].node[0].extra_port_mappings : tostring(mapping.host_port)])) == "8080,8088,8180"
    error_message = "Dışarıya yalnızca gateway (8080), web uygulamaları (8088) ve Keycloak (8180) açılır."
  }
}

run "service_images_are_tagged_by_their_id" {
  command = plan

  assert {
    condition     = kind_load.service["booking-service"].image == "reservation/booking-service:local-0123456789ab"
    error_message = "Etiket imajın kimliğinden: local- ve kimliğin ilk 12 karakteri."
  }

  assert {
    condition     = yamldecode(helm_release.services.values[1])["booking-service"].image.tag == "local-0123456789ab"
    error_message = "Helm aynı etiketi almalı; yoksa kopyalar yeni imaja geçmez."
  }
}

run "external_images_come_from_the_infra_chart" {
  command = plan

  assert {
    condition     = contains(keys(kind_load.external), local.infra_values.postgres.image)
    error_message = "Altyapı imajları chart'ın değerlerinden okunmalı."
  }

  assert {
    condition     = contains(keys(kind_load.external), "docker.io/envoyproxy/gateway:${helm_release.envoy_gateway.version}")
    error_message = "Envoy Gateway'in imajı chart'ın sürümüyle aynı olmalı."
  }

  # ADR-0056: izlerin yolu da önceden yüklenir; Collector'ın yapılandırması compose'unkinin aynısı.
  assert {
    condition = alltrue([for image in [local.infra_values.otel.collectorImage, local.infra_values.otel.lgtmImage] :
    contains(keys(kind_load.external), image)])
    error_message = "Collector ve LGTM imajları chart'ın değerlerinden yüklenmeli."
  }

  assert {
    condition     = yamldecode(helm_release.infra.values[0]).otel.collectorConfig == file("${local.root}/infra/otel/collector.yaml")
    error_message = "Collector'ın yapılandırması infra/otel/collector.yaml'dan okunmalı."
  }

  assert {
    condition     = yamldecode(helm_release.infra.values[0]).otel.prometheusConfig == file("${local.root}/infra/lgtm/prometheus.yaml")
    error_message = "Prometheus'un yapılandırması infra/lgtm/prometheus.yaml'dan okunmalı (ADR-0062)."
  }

  assert {
    condition     = yamldecode(helm_release.infra.values[0]).otel.grafanaDatasources == file("${local.root}/infra/lgtm/grafana-datasources.yaml")
    error_message = "Grafana veri kaynakları infra/lgtm/grafana-datasources.yaml'dan okunmalı (ADR-0063)."
  }

  assert {
    condition     = yamldecode(helm_release.infra.values[0]).otel.grafanaDashboards["yonetim.json"] == file("${local.root}/infra/lgtm/grafana/dashboards/yonetim.json")
    error_message = "ADMIN panosu infra/lgtm/grafana/dashboards/yonetim.json'dan okunmalı (ADR-0090)."
  }

  assert {
    condition     = length(yamldecode(helm_release.infra.values[0]).otel.grafanaDashboards) == length(fileset("${local.root}/infra/lgtm/grafana/dashboards", "*.json"))
    error_message = "infra/lgtm/grafana/dashboards altındaki bütün panolar kind'a gitmeli (ADR-0090)."
  }
}

run "every_secret_is_write_only" {
  command = plan

  assert {
    condition = sort(keys(kubernetes_secret_v1.this)) == sort([
      "api-gateway-secrets", "backoffice-service-secrets", "booking-service-secrets", "clickhouse-secrets",
      "inventory-service-secrets", "keycloak-secrets", "membership-service-secrets", "notification-service-secrets", "payment-service-secrets",
      "postgres-secrets", "redis-secrets", "registry-secrets", "reporting-service-secrets", "saga-service-secrets",
      "web-bff-secrets",
    ])
    error_message = "secrets.tf'nin yarattığı on beş Secret bekleniyor."
  }

  assert {
    # ADR-0086: operatörün ClickHouse parolası chart'ın değeri değil (Helm release'i state'e girer), write-only Secret.
    condition     = kubernetes_secret_v1.clickhouse_operator.data_wo_revision == var.secrets_revision && yamldecode(helm_release.clickhouse_operator.values[0]).secret.create == false
    error_message = "Operatörün parolası write-only Secret'tan gelmeli; chart Secret yaratmamalı."
  }

  assert {
    # Write-only değer planda ve state'te yoktur; değişikliği yalnızca sürüm gösterir. State'te parola olmadığı
    # gerçek kurulumdan sonra ayrıca denetlenir (step-05.13).
    condition     = alltrue([for secret in kubernetes_secret_v1.this : secret.data_wo_revision == var.secrets_revision])
    error_message = "Sırlar data_wo ile ve secrets_revision sürümüyle yazılmalı."
  }
}

run "clickhouse_uses_the_compose_files_and_waits_for_the_operator" {
  command = plan

  assert {
    condition = (yamldecode(helm_release.infra.values[0]).clickhouse.users == file("${local.root}/infra/clickhouse/users.xml")
    && yamldecode(helm_release.infra.values[0]).clickhouse.config == file("${local.root}/infra/clickhouse/config.xml"))
    error_message = "ClickHouse'un kullanıcıları ve ayarı compose'un ve testlerin dosyalarından okunmalı."
  }

  assert {
    condition     = contains(keys(kind_load.external), local.infra_values.clickhouse.image) && contains(keys(kind_load.external), "docker.io/altinity/clickhouse-operator:${helm_release.clickhouse_operator.version}")
    error_message = "ClickHouse'un ve operatörün imajı kind'a yüklenmeli; operatörün imajı chart'ın sürümüyle aynı."
  }

  assert {
    condition     = yamldecode(helm_release.clickhouse_operator.values[0]).watchNamespaces == ["reservation"]
    error_message = "Operatör yalnızca reservation namespace'ini izlemeli."
  }
}

run "the_env_file_overrides_the_local_defaults" {
  command = plan

  variables {
    env_file = "tests/fixtures/infra.env"
  }

  assert {
    condition     = local.value.INVENTORY_DB_PASSWORD == "from-env-file" && local.value.REDIS_ADMIN_PASSWORD == "redis-admin"
    error_message = "infra/.env'deki değer (Windows satır sonuyla da) varsayılanın yerine geçmeli."
  }

  assert {
    condition     = local.value.BOOKING_DB_PASSWORD == "booking" && !contains(keys(local.env), "YORUM")
    error_message = "Dosyada olmayan değer varsayılanda kalır; yorum satırı okunmaz."
  }
}

run "prod_is_not_installed_on_kind" {
  command = plan

  variables {
    environment = "prod"
  }

  expect_failures = [var.environment]
}
