#!/usr/bin/env bash
# Kubernetes araçları, sürümü ve sağlama toplamı sabit (ADR-0050). CI'da (Linux, amd64) çalışır; yerelde aynı
# sürümler elle kurulur (README). Sağlama toplamı tutmayan dosya kurulmaz.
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

KIND_VERSION=v0.33.0
fetch "https://github.com/kubernetes-sigs/kind/releases/download/$KIND_VERSION/kind-linux-amd64" \
  aee6151561422756b764a4ae28e7f44cda5af5a9eead3cc9985112b1de8d8e0d kind
install -m 0755 "$WORK/kind" "$BIN/kind"

# Cluster'ın sürümüyle aynı (kind-cluster.yaml'daki node imajı).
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

for tool in kind kubectl helm; do
  printf '  %-12s %s\n' "$tool" "$("$BIN/$tool" version 2>/dev/null | head -1)"
done
