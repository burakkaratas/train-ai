# tflint (ADR-0054): Terraform'un kendi kural seti, "all" önayarıyla. Sağlayıcıya özgü kural seti yok: kind, helm ve
# kubernetes için tflint eklentisi yayımlanmıyor; yanlış yapılandırmayı Trivy tarar (infra/trivy).
#
#   (cd infra/terraform/kind && tflint --init && tflint)
#
# Eklentinin sürümü sabit.
config {
  call_module_type = "none"
}

plugin "terraform" {
  enabled = true
  preset  = "all"
  version = "0.17.0"
  source  = "github.com/terraform-linters/tflint-ruleset-terraform"
}
