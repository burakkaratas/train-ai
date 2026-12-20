{{/*
Servisin Deployment'ı (ADR-0050).

* Güvenlik: root değil (Paketo'nun cnb kullanıcısı, 1002:1001), salt okunur kök dosya sistemi (yazılabilen yalnızca
  /tmp), yetkinin yükseltilmesi kapalı, Linux yetenekleri kapalı, seccomp RuntimeDefault, ServiceAccount token'ı
  bağlanmaz (servisler Kubernetes API'sini çağırmaz).
* Probe'lar Spring Boot'un gruplarından (/actuator/health/liveness, /readiness); açılışı startupProbe bekler, o
  geçmeden liveness başlamaz.
* Kapanış: preStop'ta Kubernetes'in kendi sleep eylemi (imajda kabuk yok). Kopya Service'ten çıkarılırken gelen
  istekler karşılanır; sonra SIGTERM, Spring Boot'un graceful shutdown'u (en çok 30 saniye). Toplamı
  terminationGracePeriodSeconds'tan küçük.
* Güncelleme: önce yeni kopya hazır olur, sonra eskisi kapanır (maxUnavailable 0).
*/}}
{{- define "reservation-lib.deployment" -}}
{{- $global := .Values.global | default dict -}}
{{- $globalImage := $global.image | default dict -}}
apiVersion: apps/v1
kind: Deployment
metadata:
  name: {{ include "reservation-lib.name" . }}
  labels:
    {{- include "reservation-lib.labels" . | nindent 4 }}
spec:
  replicas: {{ .Values.replicaCount | default 1 }}
  revisionHistoryLimit: 3
  strategy:
    type: RollingUpdate
    rollingUpdate:
      maxUnavailable: 0
      maxSurge: 1
  selector:
    matchLabels:
      {{- include "reservation-lib.selectorLabels" . | nindent 6 }}
  template:
    metadata:
      labels:
        {{- include "reservation-lib.labels" . | nindent 8 }}
      annotations:
        # Yapılandırma değişince kopyalar yeniden başlar: ortam değişkenleri yalnızca açılışta okunur.
        checksum/config: {{ include "reservation-lib.configmap" . | sha256sum }}
    spec:
      automountServiceAccountToken: false
      terminationGracePeriodSeconds: {{ .Values.terminationGracePeriodSeconds | default 45 }}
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
              {{- include "reservation-lib.selectorLabels" . | nindent 14 }}
          matchLabelKeys:
            - pod-template-hash
      containers:
        - name: {{ include "reservation-lib.name" . }}
          image: {{ include "reservation-lib.image" . | quote }}
          imagePullPolicy: {{ .Values.image.pullPolicy | default $globalImage.pullPolicy | default "IfNotPresent" }}
          ports:
            - name: http
              containerPort: {{ .Values.port }}
              protocol: TCP
          envFrom:
            - configMapRef:
                name: {{ include "reservation-lib.name" . }}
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
            {{- toYaml (.Values.resources | default $global.resources | default (include "reservation-lib.defaultResources" . | fromYaml)) | nindent 12 }}
          startupProbe:
            httpGet:
              path: /actuator/health/liveness
              port: http
            periodSeconds: 5
            failureThreshold: {{ .Values.startupFailureThreshold | default $global.startupFailureThreshold | default 60 }}
          livenessProbe:
            httpGet:
              path: /actuator/health/liveness
              port: http
            periodSeconds: 10
            failureThreshold: 3
          readinessProbe:
            httpGet:
              path: /actuator/health/readiness
              port: http
            periodSeconds: 5
            failureThreshold: 2
          lifecycle:
            preStop:
              sleep:
                seconds: {{ .Values.preStopSeconds | default 5 }}
          securityContext:
            allowPrivilegeEscalation: false
            readOnlyRootFilesystem: true
            runAsNonRoot: true
            capabilities:
              drop: ["ALL"]
      volumes:
        - name: secrets
          secret:
            secretName: {{ include "reservation-lib.secretName" . }}
        - name: tmp
          emptyDir:
            sizeLimit: 256Mi
{{- end -}}
