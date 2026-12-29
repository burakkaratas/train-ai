#!/bin/sh
# Servislerin Redis'i (ADR-0029): tek Redis, servis başına bir ACL kullanıcısı ve anahtar öneki.
#
# compose.yaml ve testler (platform-starter testFixtures: ReservationRedis) Redis'i bu betikle başlatır: test ile yerel
# ortam aynı kullanıcıları, yetkileri ve bellek ayarlarını kullanır.
#
# Kullanıcılar: veritabanı olan altı servis, gateway (istek sınırının sayaçları, ADR-0077), reporting (raporların
# önbelleği, ADR-0085) ve web_bff (tarayıcı oturumları, Spring Session; ADR-0096). Alt çizgi: önek ACL kullanıcısının adı.
#
# Yetki modeli (inventory için; diğer servisler aynı):
#   * inventory: yalnızca "inventory:" ile başlayan anahtarlar (~inventory:*) ve kanallar (&inventory:*). Başka servisin anahtarını
#     okuyamaz, yazamaz, silemez ("NOPERM").
#   * Tehlikeli komutlar (@dangerous: FLUSHALL, FLUSHDB, KEYS, CONFIG, DEBUG, SHUTDOWN, ...) yasak. Bir istisna: INFO.
#     Spring Boot'un sağlık denetimi (/actuator/health) onu çağırır.
#   * SELECT yasak: herkes 0 numaralı veritabanında; ayrım önekle.
#   * default kullanıcı kapalı: parolasız bağlantı hiçbir komut çalıştıramaz.
#   * admin: yalnızca elle bakım ve testlerdeki denetimler için; her şeye erişir. Servisler kullanmaz.
#
# Parolalar ortamdan: INVENTORY_REDIS_PASSWORD, BOOKING_REDIS_PASSWORD, ..., REDIS_ADMIN_PASSWORD. Yoksa yerel varsayılan:
# kullanıcının adı (inventory, admin). Parolada boşluk olamaz (ACL dosyasının biçimi).
#
# Bellek (ADR-0029): Redis'te slot tutmaları (step-04.4) duracak; biri sessizce silinirse aynı slot iki kişiye
# verilebilir. Bu yüzden:
#   * maxmemory-policy noeviction: bellek dolunca Redis anahtar atmaz, yeni yazmayı hatayla reddeder.
#   * Kalıcılık yok (save "", appendonly no): yeniden başlayınca Redis boş açılır. Tutmalar dakikalık, önbellek yeniden
#     okunur; her anahtarın bir süresi (TTL) olmalı.
set -eu

services="inventory booking payment notification saga membership gateway reporting web_bff"
acl=/tmp/users.acl

{
  echo "user default off"
  echo "user admin on >${REDIS_ADMIN_PASSWORD:-admin} ~* &* +@all"
  for service in $services; do
    variable="$(echo "$service" | tr '[:lower:]' '[:upper:]')_REDIS_PASSWORD"
    password="$(printenv "$variable" || echo "$service")"
    # Kurallar soldan sağa uygulanır: önce her şey, sonra tehlikeliler kapanır, INFO yeniden açılır, SELECT kapanır.
    echo "user $service on >$password resetkeys ~$service:* resetchannels &$service:* +@all -@dangerous +info -select"
  done
} > "$acl"
# Dosyada parolalar var: yalnızca Redis'in kullanıcısı okur.
chown redis:redis "$acl"
chmod 600 "$acl"

# İmajın kendi giriş betiği Redis'i root olmayan "redis" kullanıcısıyla başlatır.
exec docker-entrypoint.sh redis-server \
  --aclfile "$acl" \
  --maxmemory "${REDIS_MAXMEMORY:-256mb}" \
  --maxmemory-policy noeviction \
  --save "" \
  --appendonly no \
  "$@"
