{{/*
Servisin Deployment'ı (ADR-0050); aynı şablon canary kopyası için de (ADR-0068).

* Güvenlik: root değil (Paketo'nun cnb kullanıcısı, 1002:1001), salt okunur kök dosya sistemi (yazılabilen yalnızca
  /tmp), yetkinin yükseltilmesi kapalı, Linux yetenekleri kapalı, seccomp RuntimeDefault, ServiceAccount token'ı
  bağlanmaz (servisler Kubernetes API'sini çağırmaz).
* Probe'lar Spring Boot'un gruplarından (/actuator/health/liveness, /readiness); açılışı startupProbe bekler, o
  geçmeden liveness başlamaz. Uygulama bir yol altındaysa (server.servlet.context-path, ör. backoffice'in /backoffice'i,
  ADR-0089) contextPath değeri probe yollarının başına gelir.
* Kapanış (ADR-0068): pod silinince Endpoints'ten çıkar, preStop'ta Kubernetes'in kendi sleep eylemi (imajda kabuk
  yok) Envoy'un ve kube-proxy'nin bunu öğrenmesini bekler, bu sırada gelen istekler karşılanır; sonra SIGTERM, Spring
  Boot'un graceful shutdown'u (yeni bağlantı yok, eldeki istekler biter, faz süresi en çok 30 s; platform-starter).
  terminationGracePeriodSeconds = preStop + faz + pay: 5 + 30 + 10.
* Güncelleme: önce yeni kopya hazır olur, sonra eskisi kapanır (maxUnavailable 0).
* İz (track): her pod reservation.io/track=stable ya da canary taşır; Deployment'ın seçicisinde de var (seçici sonradan
  değiştirilemez: bu etiketi eklemek var olan Deployment'ı bir kez silip yeniden yaratmayı gerektirdi). Canary ikinci bir
  Deployment'tır (<servis>-canary): canary.enabled, canary.image.tag (boşsa kararlı sürümün imajı), canary.replicaCount.
*/}}
{{- define "reservation-lib.deployment" -}}
{{ include "reservation-lib.deployment-track" (dict "root" . "track" "stable") }}
{{- end -}}

{{- define "reservation-lib.canary-deployment" -}}
{{- if (.Values.canary | default dict).enabled }}
{{ include "reservation-lib.deployment-track" (dict "root" . "track" "canary") }}
{{- end }}
{{- end -}}

{{/* Kaynağın izli adı: stable için servisin adı (değişmedi), canary için <servis>-canary. */}}
{{- define "reservation-lib.trackName" -}}
{{- if eq .track "canary" -}}
{{ printf "%s-canary" (include "reservation-lib.name" .root) }}
{{- else -}}
{{ include "reservation-lib.name" .root }}
{{- end -}}
{{- end -}}

{{/* Canary'nin imajı: canary.image.tag, boşsa kararlı sürümünki (aynı imaj: geçişin mekaniği de böyle denenir). */}}
{{- define "reservation-lib.canaryImage" -}}
{{- $tag := ((.Values.canary | default dict).image | default dict).tag -}}
{{- if $tag -}}
{{ printf "%s:%s" .Values.image.repository $tag }}
{{- else -}}
{{ include "reservation-lib.image" . }}
{{- end -}}
{{- end -}}

{{- define "reservation-lib.deployment-track" -}}
{{- $root := .root -}}
{{- $track := .track -}}
{{- $canary := eq $track "canary" -}}
{{- $values := $root.Values -}}
{{- $global := $values.global | default dict -}}
{{- $globalImage := $global.image | default dict -}}
{{- $canaryValues := $values.canary | default dict -}}
{{- $contextPath := $values.contextPath | default "" -}}
apiVersion: apps/v1
kind: Deployment
metadata:
  name: {{ include "reservation-lib.trackName" . }}
  labels:
    {{- include "reservation-lib.labels" $root | nindent 4 }}
    reservation.io/track: {{ $track }}
spec:
  replicas: {{ if $canary }}{{ $canaryValues.replicaCount | default 1 }}{{ else }}{{ $values.replicaCount | default 1 }}{{ end }}
  revisionHistoryLimit: 3
  strategy:
    type: RollingUpdate
    rollingUpdate:
      maxUnavailable: 0
      maxSurge: 1
  selector:
    matchLabels:
      {{- include "reservation-lib.selectorLabels" $root | nindent 6 }}
      reservation.io/track: {{ $track }}
  template:
    metadata:
      labels:
        {{- include "reservation-lib.labels" $root | nindent 8 }}
        reservation.io/track: {{ $track }}
      annotations:
        # Yapılandırma değişince kopyalar yeniden başlar: ortam değişkenleri yalnızca açılışta okunur.
        checksum/config: {{ include "reservation-lib.configmap" $root | sha256sum }}
    spec:
      automountServiceAccountToken: false
      terminationGracePeriodSeconds: {{ $values.terminationGracePeriodSeconds | default 45 }}
      securityContext:
        runAsNonRoot: true
        runAsUser: 1002
        runAsGroup: 1001
        fsGroup: 1001
        seccompProfile:
          type: RuntimeDefault
      # Kopyalar düğümlere dağılır: bir düğüm giderse servis sürer. Sığmazsa yine de yerleşir (ScheduleAnyway).
      topologySpreadConstraints:
        - maxSkew: 1
          topologyKey: kubernetes.io/hostname
          whenUnsatisfiable: ScheduleAnyway
          labelSelector:
            matchLabels:
              {{- include "reservation-lib.selectorLabels" $root | nindent 14 }}
              reservation.io/track: {{ $track }}
          matchLabelKeys:
            - pod-template-hash
      containers:
        - name: {{ include "reservation-lib.name" $root }}
          image: {{ if $canary }}{{ include "reservation-lib.canaryImage" $root | quote }}{{ else }}{{ include "reservation-lib.image" $root | quote }}{{ end }}
          imagePullPolicy: {{ $values.image.pullPolicy | default $globalImage.pullPolicy | default "IfNotPresent" }}
          ports:
            - name: http
              containerPort: {{ $values.port }}
              protocol: TCP
          envFrom:
            - configMapRef:
                name: {{ include "reservation-lib.name" $root }}
          volumeMounts:
            # Sırlar dosya olarak (ADR-0045): /run/secrets/spring.datasource.password, ... Platform okur.
            - name: secrets
              mountPath: /run/secrets
              readOnly: true
            # Kök dosya sistemi salt okunur; Tomcat'in ve JVM'in geçici dosyaları buraya.
            - name: tmp
              mountPath: /tmp
          resources:
            {{- /* Servisin kendi değeri > ortamın ortak değeri (global.resources, values-<ortam>.yaml) > varsayılan (ADR-0064). */}}
            {{- toYaml ($values.resources | default $global.resources | default (include "reservation-lib.defaultResources" $root | fromYaml)) | nindent 12 }}
          startupProbe:
            httpGet:
              path: {{ $contextPath }}/actuator/health/liveness
              port: http
            periodSeconds: 5
            failureThreshold: {{ $values.startupFailureThreshold | default $global.startupFailureThreshold | default 60 }}
          livenessProbe:
            httpGet:
              path: {{ $contextPath }}/actuator/health/liveness
              port: http
            periodSeconds: 10
            failureThreshold: 3
          readinessProbe:
            httpGet:
              path: {{ $contextPath }}/actuator/health/readiness
              port: http
            periodSeconds: 5
            failureThreshold: 2
          lifecycle:
            preStop:
              sleep:
                seconds: {{ $values.preStopSeconds | default 5 }}
          securityContext:
            allowPrivilegeEscalation: false
            readOnlyRootFilesystem: true
            runAsNonRoot: true
            capabilities:
              drop: ["ALL"]
      volumes:
        - name: secrets
          secret:
            secretName: {{ include "reservation-lib.secretName" $root }}
        - name: tmp
          emptyDir:
            sizeLimit: 256Mi
{{- end -}}
