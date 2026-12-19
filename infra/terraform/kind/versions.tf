# Sürümler tam sabit (ADR-0054). Terraform da sağlayıcılar da aralıkla değil tek sürümle; kilit dosyası
# (.terraform.lock.hcl) bu sürümlerin hash'lerini tutar, CI "init -lockfile=readonly" ile başka bir paketi reddeder.
#
# HashiCorp'un CI olayı (HCSEC-2026-64, 5 Aralık 2026) sonrasında HashiCorp ve OpenTofu otomatik yükseltmeyi şimdilik
# durdurmayı öneriyor. Buradaki sürümlerin hepsi olaydan önce yayımlandı; Dependabot'un PR'ı birleştirilmeden önce
# sürümün yayım tarihine bakılır.
terraform {
  required_version = "1.17.3"

  required_providers {
    # kind cluster'ı ve imaj yükleme (kind_load). Topluluk sağlayıcısı; kaynağı tam adla.
    kind = {
      source  = "tehcyx/kind"
      version = "0.13.0"
    }
    helm = {
      source  = "hashicorp/helm"
      version = "3.3.0"
    }
    # Namespace ve sırlar. Sırlar write-only (data_wo): değerleri state'e ve plana yazılmaz.
    kubernetes = {
      source  = "hashicorp/kubernetes"
      version = "3.6.0"
    }
    # Yerel imajın kimliği (docker image inspect): imaj değişince etiketi de değişir.
    external = {
      source  = "hashicorp/external"
      version = "2.4.2"
    }
  }
}
