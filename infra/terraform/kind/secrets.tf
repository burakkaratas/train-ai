# Yerel ve CI cluster'ının sırları (ADR-0050, ADR-0054). Chart'lar Secret yaratmaz, yalnızca adlarını bilir.
#
# Değerler compose'un yerel varsayılanları (infra/compose.yaml); infra/.env varsa (compose'la aynı dosya, git'e girmez)
# oradaki değerler kullanılır. Secret'lar write-only yazılır (data_wo): parola state'e ve plana girmez. Bedeli:
# Terraform değişikliği göremez; bir parolayı değiştirince secrets_revision artırılır.
#
# Servisin Secret'ı (<servis>-secrets) /run/secrets'a dosya olarak bağlanır: anahtar ayarın adı (ADR-0045).
locals {
  db_services = ["inventory", "booking", "payment", "notification", "saga"]

  env_path = coalesce(var.env_file, "${local.root}/infra/.env")
  # ANAHTAR=değer satırları; yorum ve boş satır eşleşmez.
  env = fileexists(local.env_path) ? {
    for pair in regexall("(?m)^([A-Za-z_][A-Za-z0-9_]*)=([^\r\n]*)", file(local.env_path)) : pair[0] => pair[1]
  } : {}

  defaults = merge(
    {
      POSTGRES_PASSWORD         = "postgres"
      REDIS_ADMIN_PASSWORD      = "admin"
      KEYCLOAK_DB_PASSWORD      = "keycloak"
      KEYCLOAK_ADMIN_PASSWORD   = "admin"
      API_GATEWAY_CLIENT_SECRET = "api-gateway"
      GATEWAY_REDIS_PASSWORD    = "gateway"
      REGISTRY_DB_PASSWORD      = "registry"
    },
    merge([for service in local.db_services : {
      "${upper(service)}_DB_PASSWORD"       = service
      "${upper(service)}_OWNER_DB_PASSWORD" = "${service}_owner"
      "${upper(service)}_REDIS_PASSWORD"    = service
      "${upper(service)}_CLIENT_SECRET"     = "${service}-service"
    }]...),
  )
  value = merge(local.defaults, local.env)

  secret_data = merge(
    {
      # Altyapı (infra/helm/reservation-infra): PostgreSQL'in yöneticisi ve servis rolleri, Redis kullanıcıları, Keycloak, kayıt servisi.
      "postgres-secrets" = merge(
        { POSTGRES_PASSWORD = local.value.POSTGRES_PASSWORD, REGISTRY_DB_PASSWORD = local.value.REGISTRY_DB_PASSWORD },
        merge([for service in local.db_services : {
          "${upper(service)}_DB_PASSWORD"       = local.value["${upper(service)}_DB_PASSWORD"]
          "${upper(service)}_OWNER_DB_PASSWORD" = local.value["${upper(service)}_OWNER_DB_PASSWORD"]
        }]...),
      )
      # Gateway'in Redis kullanıcısı (ADR-0077): istek sınırının sayaçları; veritabanı yok, db_services'te değil.
      "redis-secrets" = merge(
        { REDIS_ADMIN_PASSWORD = local.value.REDIS_ADMIN_PASSWORD, GATEWAY_REDIS_PASSWORD = local.value.GATEWAY_REDIS_PASSWORD },
        { for service in local.db_services : "${upper(service)}_REDIS_PASSWORD" => local.value["${upper(service)}_REDIS_PASSWORD"] },
      )
      "keycloak-secrets" = {
        KC_DB_PASSWORD              = local.value.KEYCLOAK_DB_PASSWORD
        KC_BOOTSTRAP_ADMIN_PASSWORD = local.value.KEYCLOAK_ADMIN_PASSWORD
      }
      # Şema kayıt servisi (ADR-0072): PostgreSQL'deki "registry" rolünün parolası.
      "registry-secrets" = {
        APICURIO_DATASOURCE_PASSWORD = local.value.REGISTRY_DB_PASSWORD
      }
      "api-gateway-secrets" = {
        "spring.security.oauth2.client.registration.reservation-service.client-secret" = local.value.API_GATEWAY_CLIENT_SECRET
        "spring.data.redis.password"                                                   = local.value.GATEWAY_REDIS_PASSWORD
      }
    },
    # Servisler: veritabanı (uygulama ve Flyway), Redis ve servis istemcisinin gizli anahtarı.
    { for service in local.db_services : "${service}-service-secrets" => {
      "spring.datasource.password"                                                   = local.value["${upper(service)}_DB_PASSWORD"]
      "spring.flyway.password"                                                       = local.value["${upper(service)}_OWNER_DB_PASSWORD"]
      "spring.data.redis.password"                                                   = local.value["${upper(service)}_REDIS_PASSWORD"]
      "spring.security.oauth2.client.registration.reservation-service.client-secret" = local.value["${upper(service)}_CLIENT_SECRET"]
    } },
  )
}

resource "kubernetes_namespace_v1" "reservation" {
  metadata {
    name = "reservation"
    labels = {
      "app.kubernetes.io/part-of" = "reservation"
    }
  }
}

resource "kubernetes_secret_v1" "this" {
  # Anahtar Secret'ın adı; değerler for_each'e girmez (yalnızca adlar), data_wo'ya gider.
  for_each = toset(keys(local.secret_data))

  metadata {
    name      = each.key
    namespace = kubernetes_namespace_v1.reservation.metadata[0].name
  }

  data_wo          = sensitive(local.secret_data[each.key])
  data_wo_revision = var.secrets_revision
}
