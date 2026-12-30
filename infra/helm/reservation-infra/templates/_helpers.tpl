{{/* Ortak etiketler (ADR-0050). */}}
{{- define "infra.labels" -}}
app.kubernetes.io/name: {{ .name }}
app.kubernetes.io/instance: {{ .root.Release.Name }}
app.kubernetes.io/part-of: reservation
app.kubernetes.io/component: infrastructure
app.kubernetes.io/managed-by: {{ .root.Release.Service }}
{{- end -}}

{{- define "infra.selectorLabels" -}}
app.kubernetes.io/name: {{ .name }}
app.kubernetes.io/instance: {{ .root.Release.Name }}
{{- end -}}

{{/*
Konteynerin güvenlik ayarları: yetkinin yükseltilmesi kapalı, Linux yetenekleri kapalı. Kullanıcı pod düzeyinde
(imajın kendi root olmayan kullanıcısı: postgres ve redis 999, keycloak 1000).
*/}}
{{- define "infra.containerSecurity" -}}
allowPrivilegeEscalation: false
readOnlyRootFilesystem: {{ .readOnly }}
runAsNonRoot: true
capabilities:
  drop: ["ALL"]
{{- end -}}

{{- define "infra.podSecurity" -}}
runAsNonRoot: true
runAsUser: {{ .uid }}
runAsGroup: {{ .uid }}
fsGroup: {{ .uid }}
seccompProfile:
  type: RuntimeDefault
{{- end -}}

{{/*
PostgreSQL (servislerin ve Keycloak'ın veritabanı aynı şablondan). Resmi imaj root olmadan da açılır: veri klasörü
yazılabilir olmalı (PersistentVolumeClaim), soket klasörü (/var/run/postgresql) ve /tmp boş klasör; kök dosya sistemi
salt okunur. "settings" (isteğe bağlı): sunucu ayarları, "-c ad=değer" olarak.
*/}}
{{- define "infra.postgres" -}}
{{- $labels := dict "name" .name "root" .root -}}
apiVersion: v1
kind: Service
metadata:
  name: {{ .name }}
  labels:
    {{- include "infra.labels" $labels | nindent 4 }}
spec:
  type: ClusterIP
  selector:
    {{- include "infra.selectorLabels" $labels | nindent 4 }}
  ports:
    - name: postgres
      port: 5432
      targetPort: postgres
---
apiVersion: apps/v1
kind: StatefulSet
metadata:
  name: {{ .name }}
  labels:
    {{- include "infra.labels" $labels | nindent 4 }}
spec:
  serviceName: {{ .name }}
  replicas: 1
  selector:
    matchLabels:
      {{- include "infra.selectorLabels" $labels | nindent 6 }}
  template:
    metadata:
      labels:
        {{- include "infra.labels" $labels | nindent 8 }}
      {{- with .checksum }}
      annotations:
        checksum/init: {{ . }}
      {{- end }}
    spec:
      automountServiceAccountToken: false
      securityContext:
        {{- include "infra.podSecurity" (dict "uid" 999) | nindent 8 }}
      containers:
        - name: postgres
          image: {{ .image | quote }}
          imagePullPolicy: IfNotPresent
          {{- with .settings }}
          args:
            {{- range . }}
            - -c
            - {{ . | quote }}
            {{- end }}
          {{- end }}
          ports:
            - name: postgres
              containerPort: 5432
          env:
            {{- toYaml .env | nindent 12 }}
          {{- with .envFrom }}
          envFrom:
            {{- toYaml . | nindent 12 }}
          {{- end }}
          readinessProbe:
            exec:
              command: ["pg_isready", "-U", {{ .user | quote }}, "-d", {{ .database | quote }}]
            periodSeconds: 5
            timeoutSeconds: 5
          # Varsayılan 1 s, bütün servisler birlikte açılırken sağlıklı veritabanını öldürdü: yarıda kalan işlem dışı göç
          # (CONCURRENTLY) servisi bir daha açtırmaz.
          livenessProbe:
            exec:
              command: ["pg_isready", "-U", {{ .user | quote }}, "-d", {{ .database | quote }}]
            periodSeconds: 10
            timeoutSeconds: 5
            failureThreshold: 6
          resources:
            requests:
              cpu: 100m
              memory: 256Mi
            limits:
              memory: 512Mi
          securityContext:
            {{- include "infra.containerSecurity" (dict "readOnly" true) | nindent 12 }}
          volumeMounts:
            # postgres:18 veriyi /var/lib/postgresql/18/docker altına yazar; volume bir üst klasöre (compose'daki gibi).
            - name: data
              mountPath: /var/lib/postgresql
            - name: run
              mountPath: /var/run/postgresql
            - name: tmp
              mountPath: /tmp
            {{- if .initConfigMap }}
            - name: init
              mountPath: /docker-entrypoint-initdb.d
              readOnly: true
            {{- end }}
      volumes:
        - name: run
          emptyDir: {}
        - name: tmp
          emptyDir: {}
        {{- if .initConfigMap }}
        - name: init
          configMap:
            name: {{ .initConfigMap }}
            # Çalıştırılabilir: resmi imajın giriş betiği çalıştırılabilir olmayan .sh dosyasını "source" eder,
            # betiğin "set -euo pipefail"i giriş betiğine geçer.
            defaultMode: 0555
        {{- end }}
  volumeClaimTemplates:
    - metadata:
        name: data
      spec:
        accessModes: ["ReadWriteOnce"]
        resources:
          requests:
            storage: {{ .storage }}
{{- end -}}
