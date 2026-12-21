{{/*
Service, PodDisruptionBudget, HTTPRoute ve hepsini birden üreten "reservation-lib.service" (ADR-0050).
*/}}

{{/*
Cluster içi adresler (ADR-0068). Üç Service:
  <servis>        : her iki izin (stable ve canary) pod'ları; servisler birbirini bu adla çağırır (http://inventory-service:8081,
                    compose'daki gibi). Canary açıkken iç trafik kopya sayısı oranında canary'ye de gider.
  <servis>-stable : yalnızca kararlı sürüm; gateway'in HTTPRoute'u ağırlıkla buraya.
  <servis>-canary : yalnızca canary (canary.enabled ise); HTTPRoute'un öbür ucu ve doğrudan deneme (port-forward).
Port servisin kendi portu.
*/}}
{{- define "reservation-lib.k8s-service-of" -}}
{{- $root := .root -}}
apiVersion: v1
kind: Service
metadata:
  name: {{ .name }}
  labels:
    {{- include "reservation-lib.labels" $root | nindent 4 }}
    {{- with .track }}
    reservation.io/track: {{ . }}
    {{- end }}
spec:
  type: ClusterIP
  selector:
    {{- include "reservation-lib.selectorLabels" $root | nindent 4 }}
    {{- with .track }}
    reservation.io/track: {{ . }}
    {{- end }}
  ports:
    - name: http
      port: {{ $root.Values.port }}
      targetPort: http
      protocol: TCP
{{- end -}}

{{- define "reservation-lib.k8s-service" -}}
{{ include "reservation-lib.k8s-service-of" (dict "root" . "name" (include "reservation-lib.name" .) "track" "") }}
---
{{ include "reservation-lib.k8s-service-of" (dict "root" . "name" (printf "%s-stable" (include "reservation-lib.name" .)) "track" "stable") }}
{{- if (.Values.canary | default dict).enabled }}
---
{{ include "reservation-lib.k8s-service-of" (dict "root" . "name" (printf "%s-canary" (include "reservation-lib.name" .)) "track" "canary") }}
{{- end }}
{{- end -}}

{{/*
Birden fazla kopyada gönüllü kesintide (düğüm boşaltma, cluster yükseltme) aynı anda en çok bir kopya gider (ADR-0068).
Seçici iki izi de kapsar: canary ile birlikte sayılır. maxUnavailable (minAvailable değil): tek kopyalı ortamda PDB yok,
drain kilitlenmez.
*/}}
{{- define "reservation-lib.pdb" -}}
{{- if gt (int (.Values.replicaCount | default 1)) 1 }}
apiVersion: policy/v1
kind: PodDisruptionBudget
metadata:
  name: {{ include "reservation-lib.name" . }}
  labels:
    {{- include "reservation-lib.labels" . | nindent 4 }}
spec:
  maxUnavailable: 1
  selector:
    matchLabels:
      {{- include "reservation-lib.selectorLabels" . | nindent 6 }}
{{- end }}
{{- end -}}

{{/*
Dışarıdan giriş (Gateway API). Gateway'in kendisi chart'ta değil (kind'da infra/helm/reservation-kind-gateway, prod'da ortamın);
chart yalnızca rota üretir. Yalnızca gateway servisi açılır.

Canary (ADR-0068): rota iki uca ağırlıkla böler: <servis>-stable (100 - canary.weight) ve <servis>-canary (canary.weight).
Canary kapalıyken tek uç, ağırlık 100. Ağırlık değiştirmek yalnızca HTTPRoute'u günceller: pod yenilenmez, geri dönüş
"weight: 0" kadar hızlıdır. Gateway API ağırlığı istek sayısına uygular, bağlantıya değil.
*/}}
{{- define "reservation-lib.httproute" -}}
{{- $global := .Values.global | default dict -}}
{{- $gateway := $global.gateway | default dict -}}
{{- $canary := .Values.canary | default dict -}}
{{- $weight := 0 -}}
{{- if $canary.enabled -}}
{{- /* "default" 0'ı boş sayar; ağırlık 0 geçerli (pod hazır olana kadar trafiksiz canary) */ -}}
{{- $weight = int (ternary $canary.weight 10 (hasKey $canary "weight")) -}}
{{- end -}}
{{- if (.Values.route | default dict).enabled }}
apiVersion: gateway.networking.k8s.io/v1
kind: HTTPRoute
metadata:
  name: {{ include "reservation-lib.name" . }}
  labels:
    {{- include "reservation-lib.labels" . | nindent 4 }}
spec:
  parentRefs:
    - name: {{ required "global.gateway.name gerekli" $gateway.name }}
      sectionName: {{ required "route.listener gerekli" .Values.route.listener }}
  rules:
    - backendRefs:
        - name: {{ include "reservation-lib.name" . }}-stable
          port: {{ .Values.port }}
          weight: {{ sub 100 $weight }}
        {{- if $canary.enabled }}
        - name: {{ include "reservation-lib.name" . }}-canary
          port: {{ .Values.port }}
          weight: {{ $weight }}
        {{- end }}
{{- end }}
{{- end -}}

{{/* Servis chart'ının templates/ klasöründeki tek satır: {{ include "reservation-lib.service" . }} */}}
{{- define "reservation-lib.service" -}}
{{ include "reservation-lib.configmap" . }}
---
{{ include "reservation-lib.deployment" . }}
{{- with (include "reservation-lib.canary-deployment" .) }}
---
{{ . }}
{{- end }}
---
{{ include "reservation-lib.k8s-service" . }}
{{- with (include "reservation-lib.pdb" .) }}
---
{{ . }}
{{- end }}
{{- with (include "reservation-lib.httproute" .) }}
---
{{ . }}
{{- end }}
{{- end -}}
