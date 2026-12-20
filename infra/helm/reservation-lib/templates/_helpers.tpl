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
Varsayılan kaynaklar (ADR-0064; ortamınki global.resources ile gelir). Bellek isteği sınıra eşit: düğüm belleği dolunca kopya
ilk atılanlardan olmaz, JVM'in bölgeleri sınırdan hesaplanır (Paketo memory calculator; girdileri imajda, ADR-0049). CPU
sınırı yok: kota GC ve JIT thread'lerini kısar (ölçüm: 500m'de JVM tek işlemci gördü, açılış 1,5 kat uzadı, yük altında
liveness probe'u zaman aşımına düştü). İstek 250m: boşta 10-30m, yükte inventory 2-3 çekirdek; zamanlayıcıya makul bir pay.
*/}}
{{- define "reservation-lib.defaultResources" -}}
requests:
  cpu: 250m
  memory: 768Mi
limits:
  memory: 768Mi
{{- end -}}
