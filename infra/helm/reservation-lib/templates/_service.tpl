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
chart yalnızca rota üretir. Yalnızca gateway servisi ile tarayıcının açtığı backoffice ve web-bff açılır (ADR-0089, ADR-0100).

Yol (ADR-0089, ADR-0096): route.pathPrefix (tek) ya da route.pathPrefixes (liste) verilirse rotanın kuralı yalnızca o
öneklerle eşleşir (ör. /backoffice; gateway için /api, /v3/api-docs, /swagger-ui); verilmezse her yol. Aynı dinleyicideki
rotalardan Gateway API en uzun öneki seçer: /backoffice backoffice'e, /api gateway'e. İki rota
aynı öneği yazarsa seçim belirsiz olurdu; bu yüzden gateway'in önekleri açıkça sayılır. web-bff kendi dinleyicisinde (ADR-0100).

Süre (ADR-0077): Envoy isteği en çok route.timeout bekler (Gateway API timeouts.request); yol öneki başına route.timeouts
ile ayrı süre verilir (önce eşleşen kural). Süre gateway'in kendi okuma süresinden (reservation.gateway.proxy.read-timeout,
10 s) uzun olmalı: önce gateway keserse istemci hata modelinin yanıtını (502 PLT-API-0001) alır, Envoy keserse düz metin 504.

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
    {{- range .Values.route.timeouts }}
    - matches:
        - path:
            type: PathPrefix
            value: {{ required "route.timeouts[].pathPrefix gerekli" .pathPrefix }}
      timeouts:
        request: {{ required "route.timeouts[].request gerekli" .request }}
      backendRefs:
        {{- include "reservation-lib.httproute-backends" (dict "root" $ "weight" $weight) | nindent 8 }}
    {{- end }}
    - timeouts:
        request: {{ required "route.timeout gerekli" .Values.route.timeout }}
      {{- $prefixes := .Values.route.pathPrefixes | default (list) }}
      {{- with .Values.route.pathPrefix }}{{ $prefixes = append $prefixes . }}{{ end }}
      {{- with $prefixes }}
      matches:
        {{- range . }}
        - path:
            type: PathPrefix
            value: {{ . }}
        {{- end }}
      {{- end }}
      backendRefs:
        {{- include "reservation-lib.httproute-backends" (dict "root" . "weight" $weight) | nindent 8 }}
{{- end }}
{{- end -}}

{{/* Rotanın iki ucu: stable (100 - canary ağırlığı) ve canary açıksa canary. */}}
{{- define "reservation-lib.httproute-backends" -}}
{{- $root := .root -}}
- name: {{ include "reservation-lib.name" $root }}-stable
  port: {{ $root.Values.port }}
  weight: {{ sub 100 .weight }}
{{- if ($root.Values.canary | default dict).enabled }}
- name: {{ include "reservation-lib.name" $root }}-canary
  port: {{ $root.Values.port }}
  weight: {{ .weight }}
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
