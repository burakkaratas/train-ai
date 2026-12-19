{{/*
Service, PodDisruptionBudget, HTTPRoute ve hepsini birden üreten "reservation-lib.service" (ADR-0050).
*/}}

{{/* Cluster içi adres: http://<servis>:<port>. Port servisin kendi portu (compose'daki gibi). */}}
{{- define "reservation-lib.k8s-service" -}}
apiVersion: v1
kind: Service
metadata:
  name: {{ include "reservation-lib.name" . }}
  labels:
    {{- include "reservation-lib.labels" . | nindent 4 }}
spec:
  type: ClusterIP
  selector:
    {{- include "reservation-lib.selectorLabels" . | nindent 4 }}
  ports:
    - name: http
      port: {{ .Values.port }}
      targetPort: http
      protocol: TCP
{{- end -}}

{{/* Birden fazla kopyada gönüllü kesintide (düğüm boşaltma, cluster yükseltme) aynı anda en çok bir kopya gider. */}}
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
*/}}
{{- define "reservation-lib.httproute" -}}
{{- $global := .Values.global | default dict -}}
{{- $gateway := $global.gateway | default dict -}}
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
        - name: {{ include "reservation-lib.name" . }}
          port: {{ .Values.port }}
{{- end }}
{{- end -}}

{{/* Servis chart'ının templates/ klasöründeki tek satır: {{ include "reservation-lib.service" . }} */}}
{{- define "reservation-lib.service" -}}
{{ include "reservation-lib.configmap" . }}
---
{{ include "reservation-lib.deployment" . }}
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
