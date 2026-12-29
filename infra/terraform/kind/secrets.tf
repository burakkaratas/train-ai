# Yerel ve CI cluster'ının sırları (ADR-0050, ADR-0054). Chart'lar Secret yaratmaz, yalnızca adlarını bilir.
#
# Değerler compose'un yerel varsayılanları (infra/compose.yaml); infra/.env varsa (compose'la aynı dosya, git'e girmez)
# oradaki değerler kullanılır. Secret'lar write-only yazılır (data_wo): parola state'e ve plana girmez. Bedeli:
# Terraform değişikliği göremez; bir parolayı değiştirince secrets_revision artırılır.
#
# Servisin Secret'ı (<servis>-secrets) /run/secrets'a dosya olarak bağlanır: anahtar ayarın adı (ADR-0045).
locals {
  db_services = ["inventory", "booking", "payment", "notification", "saga", "membership"]
  # Redis'i olup veritabanı olmayan servis (gateway'inki ayrı: istemci gizli anahtarı da onda).
  cache_services = ["reporting"]
  # ClickHouse'un users.xml'deki kullanıcıları (admin dışında) ve operatörün kendi kullanıcısı.
  clickhouse_users         = ["reporting_owner", "reporting_ingest", "reporting_ro", "grafana_ro"]
  clickhouse_operator_user = "clickhouse_operator"
  clickhouse_passwords     = concat(["CLICKHOUSE_ADMIN_PASSWORD"], [for user in local.clickhouse_users : "${upper(user)}_CLICKHOUSE_PASSWORD"])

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
      CLICKHOUSE_ADMIN_PASSWORD = "admin"
      # Backoffice'in Keycloak istemcisi (ADR-0089): realm dosyasındaki yerel gizli anahtar istemcinin adı.
      BACKOFFICE_CLIENT_SECRET = "reservation-backoffice"
      # web-bff (ADR-0095, ADR-0096): Keycloak istemcisi ve oturumların Redis kullanıcısı (web_bff, infra/redis/start.sh).
      WEB_BFF_CLIENT_SECRET  = "reservation-web-bff"
      WEB_BFF_REDIS_PASSWORD = "web_bff"
    },
    # Okuma modeli (ADR-0079, ADR-0086): ClickHouse'un kullanıcıları ve operatörünki, compose'daki gibi parola kullanıcının
    # adı; reporting'in Redis kullanıcısı (ADR-0085), veritabanı yok, db_services'te değil.
    { for user in local.clickhouse_users : "${upper(user)}_CLICKHOUSE_PASSWORD" => user },
    { CLICKHOUSE_OPERATOR_PASSWORD = local.clickhouse_operator_user },
    { for service in local.cache_services : "${upper(service)}_REDIS_PASSWORD" => service },
    # Mutabakat (ADR-0087): reporting de servis istemcisi (booking ve payment'ın günlük toplamları).
    { for service in local.cache_services : "${upper(service)}_CLIENT_SECRET" => "${service}-service" },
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
        {
          REDIS_ADMIN_PASSWORD     = local.value.REDIS_ADMIN_PASSWORD
          GATEWAY_REDIS_PASSWORD   = local.value.GATEWAY_REDIS_PASSWORD
          REPORTING_REDIS_PASSWORD = local.value.REPORTING_REDIS_PASSWORD
          WEB_BFF_REDIS_PASSWORD   = local.value.WEB_BFF_REDIS_PASSWORD
        },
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
      # ClickHouse (ADR-0086): users.xml parolaları ortamdan okur (from_env).
      "clickhouse-secrets" = { for name in local.clickhouse_passwords : name => local.value[name] }
      # reporting-service: veritabanı yok (PostgreSQL). ClickHouse'un üç kullanıcısı, Redis ve servis istemcisinin gizli
      # anahtarı (ADR-0087: mutabakat booking ve payment'ı çağırır).
      "reporting-service-secrets" = {
        "reservation.clickhouse.owner.password"                                        = local.value.REPORTING_OWNER_CLICKHOUSE_PASSWORD
        "reservation.clickhouse.reader.password"                                       = local.value.REPORTING_RO_CLICKHOUSE_PASSWORD
        "reservation.clickhouse.ingest.password"                                       = local.value.REPORTING_INGEST_CLICKHOUSE_PASSWORD
        "spring.data.redis.password"                                                   = local.value.REPORTING_REDIS_PASSWORD
        "spring.security.oauth2.client.registration.reservation-service.client-secret" = local.value.REPORTING_CLIENT_SECRET
      }
      # backoffice-service (ADR-0089): veritabanı, Redis, Kafka yok; yalnızca giriş istemcisinin gizli anahtarı.
      "backoffice-service-secrets" = {
        "spring.security.oauth2.client.registration.reservation-user.client-secret" = local.value.BACKOFFICE_CLIENT_SECRET
      }
      # web-bff (ADR-0096): giriş istemcisinin gizli anahtarı ve oturum deposunun (Redis) parolası.
      "web-bff-secrets" = {
        "spring.security.oauth2.client.registration.reservation-user.client-secret" = local.value.WEB_BFF_CLIENT_SECRET
        "spring.data.redis.password"                                                = local.value.WEB_BFF_REDIS_PASSWORD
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

# Operatörün namespace'i ve ClickHouse'a bağlandığı kullanıcı (ADR-0086): chart'ın değeri olsa parola Helm'in
# release'ine (state) girerdi. Operatör kullanıcıyı her ClickHouse'a kendisi yazar (users.d, yalnızca kendi pod adresi).
resource "kubernetes_namespace_v1" "clickhouse_operator" {
  metadata {
    name = "clickhouse-operator"
    labels = {
      "app.kubernetes.io/part-of" = "reservation"
    }
  }
}

resource "kubernetes_secret_v1" "clickhouse_operator" {
  metadata {
    name      = "clickhouse-operator"
    namespace = kubernetes_namespace_v1.clickhouse_operator.metadata[0].name
  }

  data_wo = sensitive({
    username = local.clickhouse_operator_user
    password = local.value.CLICKHOUSE_OPERATOR_PASSWORD
  })
  data_wo_revision = var.secrets_revision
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
