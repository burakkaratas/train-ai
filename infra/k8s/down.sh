#!/usr/bin/env bash
# Yerel cluster'ı siler (ADR-0050): düğümler, veriler (PostgreSQL'in volume'leri cluster'ın içinde), yüklenen imajlar.
# Host'taki imajlar (reservation/<servis>) kalır.
set -euo pipefail

kind delete cluster --name reservation
