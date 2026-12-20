{{/*
Adlar ve etiketler (ADR-0050).

Kaynağın adı chart'ın adıdır (inventory-service), release'in adı eklenmez: servisler birbirine Service adıyla ulaşır
(http://inventory-service:8081) ve bu ad compose'dakiyle aynıdır.
*/}}

{{- define "reservation-lib.name" -}}
{{- default .Chart.Name .Values.nameOverride | trunc 63 | trimSuffix "-" -}}
{{- end -}}

{{/* Kubernetes'in önerdiği etiketler: https://kubernetes.io/docs/concepts/overview/working-with-objects/common-labels/ */}}
{{- define "reservation-lib.labels" -}}
{{ include "reservation-lib.selectorLabels" . }}
app.kubernetes.io/version: {{ .Chart.AppVersion | quote }}
app.kubernetes.io/part-of: reservation
app.kubernetes.io/managed-by: {{ .Release.Service }}
helm.sh/chart: {{ printf "%s-%s" .Chart.Name .Chart.Version | replace "+" "_" | trunc 63 | trimSuffix "-" }}
{{- end -}}

{{/* Seçici etiketler değişmez: Deployment'ın seçicisi sonradan değiştirilemez. Sürüm burada yok. */}}
{{- define "reservation-lib.selectorLabels" -}}
app.kubernetes.io/name: {{ include "reservation-lib.name" . }}
app.kubernetes.io/instance: {{ .Release.Name }}
{{- end -}}

{{/* İmaj: depo servisin, etiket servisin değeri ya da ortamın (global.image.tag). */}}
{{- define "reservation-lib.image" -}}
{{- $global := .Values.global | default dict -}}
{{- $globalImage := $global.image | default dict -}}
{{- $tag := .Values.image.tag | default $globalImage.tag | default .Chart.AppVersion -}}
{{- printf "%s:%s" .Values.image.repository $tag -}}
{{- end -}}

{{/* Sırların Secret'ı: chart onu yaratmaz, yalnızca adını bilir (ADR-0050). Değerler cluster'a dışarıdan girer. */}}
{{- define "reservation-lib.secretName" -}}
{{- (.Values.secret | default dict).name | default (printf "%s-secrets" (include "reservation-lib.name" .)) -}}
{{- end -}}

{{/*
Varsayılan kaynaklar. Bellek isteği sınıra eşit: düğüm belleği dolunca kopya ilk atılanlardan olmaz, JVM'in yığını
sınırdan hesaplanır (Paketo memory calculator, ADR-0049'da 768 MB). CPU sınırı yok: JVM'in GC ve JIT thread'leri
sınırda kısılır; kararı step-06.7 (#40) ölçerek verir.
*/}}
{{- define "reservation-lib.defaultResources" -}}
requests:
  cpu: 100m
  memory: 768Mi
limits:
  memory: 768Mi
{{- end -}}
