variable "environment" {
  description = "Servislerin ortamı: infra/helm/reservation/values-<ortam>.yaml. test her servisten iki kopya, dev bir."
  type        = string
  default     = "test"

  validation {
    # prod'un değerleri bulut içindir (dış veritabanı, yük dengeleyici); kind'da kurulmaz.
    condition     = contains(["dev", "test"], var.environment)
    error_message = "kind cluster'ında yalnızca dev ya da test kurulur."
  }
}

variable "secrets_revision" {
  description = <<-EOT
    Sırların sürümü. Sırlar write-only yazılır: değerleri state'te yok, Terraform değiştiklerini göremez. Bir parolayı
    değiştirince (infra/.env) bu sayıyı artırın: Secret'lar yeniden yazılır.
  EOT
  type        = number
  default     = 1
}

variable "env_file" {
  description = "Parolaların okunduğu dosya: compose'un infra/.env'i (git'e girmez). Yoksa compose'un yerel varsayılanları."
  type        = string
  default     = null
}

variable "canary" {
  description = <<-EOT
    Canary sürüm geçişi (ADR-0068), servis başına: { "api-gateway" = { weight = 10, replica_count = 1, tag = "" } }.
    tag boşsa kararlı sürümün yerel imajı (geçişin mekaniği aynı imajla denenir); weight HTTPRoute'taki canary payı (0-100).
    Boş map: canary yok. Örnek: terraform apply -var='canary={"api-gateway"={weight=10}}'
  EOT
  type = map(object({
    weight        = optional(number, 10)
    replica_count = optional(number, 1)
    tag           = optional(string, "")
  }))
  default = {}

  validation {
    condition     = alltrue([for name, c in var.canary : contains(["api-gateway", "inventory-service", "booking-service", "payment-service", "notification-service", "saga-service", "membership-service"], name) && c.weight >= 0 && c.weight <= 100])
    error_message = "canary anahtarı bir servis adı, weight 0-100 olmalı."
  }
}
