#!/usr/bin/env bash
# Kubernetes ve Terraform araçları, sürümü ve sağlama toplamı sabit (ADR-0050, ADR-0054). CI'da (Linux, amd64)
# çalışır; yerelde aynı sürümler elle kurulur (README). Sağlama toplamı tutmayan dosya kurulmaz.
#
# kind'ın kendi komutu kurulmaz: cluster'ı Terraform'un kind sağlayıcısı kurar (infra/terraform/kind).
#
#   infra/k8s/install-tools.sh [hedef klasör]       varsayılan: $HOME/.local/bin
#
# Sürüm yükseltmek: aşağıdaki satırı ve sağlama toplamını birlikte değiştirin (yayıncının sayfasındaki değer).
set -euo pipefail

BIN="${1:-$HOME/.local/bin}"
mkdir -p "$BIN"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT

# fetch <url> <sha256> <dosya>
fetch() {
  curl -sSfL --retry 3 -o "$WORK/$3" "$1"
  echo "$2  $WORK/$3" | sha256sum -c --quiet - || { echo "HATA: sağlama toplamı tutmadı: $1" >&2; exit 1; }
}

# Sağlama toplamı HashiCorp'un SHA256SUMS dosyasından. setup-terraform action'ı yerine: aynı doğrulama, bir action
# eksik (HCSEC-2026-64, ADR-0054).
TERRAFORM_VERSION=1.17.3
fetch "https://releases.hashicorp.com/terraform/$TERRAFORM_VERSION/terraform_${TERRAFORM_VERSION}_linux_amd64.zip" \
  c020da3e2b9e6ab1484119034bfe4233aa2b1669fc10e2455edded020ccd0510 terraform.zip
unzip -q -o "$WORK/terraform.zip" terraform -d "$WORK"
install -m 0755 "$WORK/terraform" "$BIN/terraform"

TFLINT_VERSION=v0.66.0
fetch "https://github.com/terraform-linters/tflint/releases/download/$TFLINT_VERSION/tflint_linux_amd64.zip" \
  22be11cadc25cd02401e94c0ccc91aa63467debb8485c2a755d98f4c0a9d1e2e tflint.zip
unzip -q -o "$WORK/tflint.zip" tflint -d "$WORK"
install -m 0755 "$WORK/tflint" "$BIN/tflint"

# Cluster'ın sürümüyle aynı (infra/terraform/kind/main.tf'deki node imajı).
KUBECTL_VERSION=v1.36.4
fetch "https://dl.k8s.io/release/$KUBECTL_VERSION/bin/linux/amd64/kubectl" \
  8b8f088da2dab964f853b38464033b1be15ede2839eca751482357c45abdd05a kubectl
install -m 0755 "$WORK/kubectl" "$BIN/kubectl"

HELM_VERSION=v4.3.3
fetch "https://get.helm.sh/helm-$HELM_VERSION-linux-amd64.tar.gz" \
  6cdf79e68da335e67f615c89c9ff090ff4733dbfef5ee8fd5f93ffbdd7460656 helm.tar.gz
tar -xzf "$WORK/helm.tar.gz" -C "$WORK" linux-amd64/helm
install -m 0755 "$WORK/linux-amd64/helm" "$BIN/helm"

# kubeconform kurulmaz: check-charts.sh onu sürümü ve digest'i sabit imajından çalıştırır.

for tool in kubectl helm terraform; do
  printf '  %-12s %s\n' "$tool" "$("$BIN/$tool" version 2>/dev/null | head -1)"
done
printf '  %-12s %s\n' tflint "$("$BIN/tflint" --version | head -1)"
