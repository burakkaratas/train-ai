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
