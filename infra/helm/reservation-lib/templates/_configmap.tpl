{{/*
Servisin sır olmayan yapılandırması, ortam değişkeni olarak (ADR-0050). Sırlar burada değil: Secret, /run/secrets'a
dosya olarak bağlanır (ADR-0045). Ortam farkı values'tan gelir (global.*), şablon her ortamda aynı.
*/}}
{{- define "reservation-lib.configmap" -}}
{{- $global := .Values.global | default dict -}}
{{- $keycloak := $global.keycloak | default dict -}}
apiVersion: v1
kind: ConfigMap
metadata:
  name: {{ include "reservation-lib.name" . }}
  labels:
    {{- include "reservation-lib.labels" . | nindent 4 }}
data:
  # Ortam profili (ADR-0045): dev, test ya da prod. Bilinmeyen ad servisi açmaz.
  SPRING_PROFILES_ACTIVE: {{ required "global.profile gerekli (dev, test, prod)" $global.profile | quote }}
  # Token'ın "iss" değeri dışarıdaki adres (tarayıcı ve istemci onu görür). Anahtarlar ve servis token'ı realm'in
  # cluster içindeki adresinden: platform ikisini bundan türetir (reservation.keycloak.internal-uri). compose.apps.yaml'daki
  # ayrımın aynısı.
  SPRING_SECURITY_OAUTH2_RESOURCESERVER_JWT_ISSUER_URI: {{ required "global.keycloak.issuerUri gerekli" $keycloak.issuerUri | quote }}
  RESERVATION_KEYCLOAK_INTERNALURI: {{ required "global.keycloak.internalUri gerekli" $keycloak.internalUri | quote }}
  {{- if .Values.keycloakAdmin }}
  # Kullanıcının adresi ve dili Keycloak'ın Admin API'sinden (ADR-0108): realm'in cluster içindeki adresinden türer.
  SPRING_HTTP_SERVICECLIENT_KEYCLOAK_BASE_URL: {{ $keycloak.internalUri | replace "/realms/" "/admin/realms/" | quote }}
  {{- end }}
  {{- if .Values.database }}
  SPRING_DATASOURCE_URL: {{ required "global.datasource.url gerekli" ($global.datasource | default dict).url | quote }}
  {{- with ($global.datasource | default dict).poolSize }}
  # Bağlantı havuzu (ADR-0073): kopya başına; bütçeyi check-charts.sh denetler. Boşsa platformun varsayılanı.
  SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE: {{ . | quote }}
  {{- end }}
  {{- end }}
  {{- if .Values.clickhouse }}
  # Okuma modeli (ADR-0079, ADR-0086): ClickHouse'un HTTP adresi (JDBC v2). Kullanıcı adları platformun varsayılanı,
  # parolalar Secret'tan.
  RESERVATION_CLICKHOUSE_URL: {{ required "global.clickhouse.url gerekli" ($global.clickhouse | default dict).url | quote }}
  {{- end }}
  {{- if .Values.redis }}
  SPRING_DATA_REDIS_HOST: {{ required "global.redis.host gerekli" ($global.redis | default dict).host | quote }}
  {{- end }}
  {{- if .Values.kafka }}
  # Olaylar (ADR-0072): broker ve şema kayıt servisinin adresi. Gerisi (serializer, grup, DLT) platformun varsayılanı.
  SPRING_KAFKA_BOOTSTRAP_SERVERS: {{ required "global.kafka.bootstrapServers gerekli" ($global.kafka | default dict).bootstrapServers | quote }}
  SPRING_KAFKA_PROPERTIES_APICURIO_REGISTRY_URL: {{ required "global.kafka.registryUrl gerekli" ($global.kafka | default dict).registryUrl | quote }}
  {{- end }}
  {{- if .Values.mail }}
  SPRING_MAIL_HOST: {{ required "global.mail.host gerekli" ($global.mail | default dict).host | quote }}
  {{- with ($global.mail | default dict).port }}
  SPRING_MAIL_PORT: {{ . | quote }}
  {{- end }}
  {{- end }}
  {{- with $global.tracing }}
  # İzler (ADR-0056, ADR-0061): Collector'ın adresi (Spring Boot /v1/traces ekler) ve ortamın örnekleme oranı. Oran verilmezse
  # platformun profil değeri: dev ve test her istek, prod yüzde 10.
  {{- with .endpoint }}
  OTEL_EXPORTER_OTLP_ENDPOINT: {{ . | quote }}
  {{- end }}
  {{- with .samplingProbability }}
  MANAGEMENT_TRACING_SAMPLING_PROBABILITY: {{ . | quote }}
  {{- end }}
  {{- end }}
  {{- with ($global.profiling | default dict).serverAddress }}
  # Profiller (ADR-0063): Pyroscope Java SDK'sı doğrudan bu adrese iter (Collector'dan geçmez); boşsa profil alınmaz.
  PYROSCOPE_SERVER_ADDRESS: {{ . | quote }}
  {{- end }}
  {{- /* JVM'in çalışma zamanı ayarları bütün servislere aynı (ADR-0064): Paketo'nun BPL_* değişkenleri ve JAVA_TOOL_OPTIONS;
     imajdaki varsayılanı (build-logic) ortam ezer. Servisin kendi env'i (aşağıda) aynı adı yazarsa onunki geçer. */}}
  {{- range $name, $value := ($global.env | default dict) }}
  {{- if not (hasKey ($.Values.env | default dict) $name) }}
  {{ $name }}: {{ tpl (toString $value) $ | quote }}
  {{- end }}
  {{- end }}
  {{- range $name, $value := .Values.env }}
  {{ $name }}: {{ tpl (toString $value) $ | quote }}
  {{- end }}
{{- end -}}
