output "gateway_url" {
  description = "Gateway servisi, Envoy Gateway üzerinden."
  value       = "http://localhost:8080"
}

output "web_url" {
  description = "Web uygulamaları (web-bff), Envoy Gateway üzerinden: / müşteri, /provider/ sağlayıcı."
  value       = "http://localhost:8088"
}

output "keycloak_url" {
  description = "Keycloak; token'ların iss değeri de bu adres."
  value       = "http://localhost:8180"
}

output "kube_context" {
  description = "kubectl bağlamı: kubectl --context <değer> get pods -n reservation"
  value       = kind_cluster.this.context_name
}

output "service_images" {
  description = "Cluster'a yüklenen servis imajları (etiket imajın kimliğinden)."
  value       = { for service in local.services : service => kind_load.service[service].image }
}
