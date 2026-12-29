# step-15.3: Üyelik planları

**Konu:** Yeni bir servis ve değişmeyen sürümler: sağlayıcı planını değiştirir, eski sürümle giren üye etkilenmez.
**ADR:** [ADR-0103](../adr/0103-uyelik-plani-surumleri.md). **Issue:** #90. **Önceki:** [step-15.2](step-15.2.md).
**Sonraki:** step-15.4 (#91, üye olma ve ücret).

## Bu adımda ne yaptık?

1. **`membership-service`** (8089): şema, Redis kullanıcısı, Keycloak istemcisi, compose, Helm, Terraform, CI ve gateway rotası.
2. **Plan kataloğu:** `plan` ve `plan_version`; açma, yeni sürüm, kapatma, listeleme, sürüm geçmişi.
3. **Değişmezlik:** depoda sürümü değiştiren metot yok; veritabanında uygulamanın rolünün yetkisi yok.
4. **Bağlantı bütçesi:** `test`'te tek kopya, `prod`'da örnek sınır 250.
5. **Smoke:** plan açılır, yeni sürüm yayınlanır, eski ücret okunur, başka sağlayıcı 404 alır.

Yeni kod yazılmayan yerler: kimlik, hata modeli, denetim kaydı, `If-Match`, sayfalama biçimi platformdan ve öbür servislerden.

## Öğrenilecekler

### Kilit ve okuma neden iki ayrı sorgu?

PostgreSQL'in varsayılan yalıtımında (`READ COMMITTED`) her sorgu, başladığı andaki veriyi görür. Aynı sağlayıcının iki isteği, bir planın
yeni sürümünü yayınlasın:

1. A planı kilitler, 2. sürümü yazar, commit eder.
2. B bu sırada `select ... from plan join plan_version ... for update of p` ile kilidi bekliyordur.
3. Kilit açılınca PostgreSQL B için yalnızca **kilitlenen** satırı (`plan`) yeniden okur. `plan_version` satırı sorgunun başındaki
   görüntüden gelir: B hâlâ 1. sürümü görür ve 2. sürümü bir kez daha yazmaya çalışır.

`findForUpdate` bu yüzden önce kilitler, sonra ayrı bir sorguyla okur. İkinci sorgu kilit alındıktan sonra başladığı için güncel sürümü
görür.

### Aynı kural neden üç yerde?

Domain'de sürümü değiştiren işlem yok, depoda metot yok. İkisi de yanlış yazılmış bir sonraki kodu durdurmaz. Göçteki tek satır durdurur:

```sql
revoke update, delete on plan_version from "${application_role}";
```

Göçler şemanın sahibiyle (`membership_owner`) çalıştığı için gerekirse düzeltme yine göçle yapılabilir; uygulama yapamaz.

### Yeni servis kaç yere yazılır?

Bu adımda bir servis eklemek yirmiden çok dosyaya dokundu: PostgreSQL ve Redis hazırlık betikleri, realm, compose, Helm, Terraform,
gateway, CI matrisi, Dependabot, alarm kuralı. Çoğunu bir test ya da denetim yakalar (`PostgresIsolationIT`, `RedisIsolationIT`,
`terraform test`, `check-charts.sh`, smoke'un servis sayısı). Bütçeyi ilk gören de `check-charts.sh` olur.

## Kendin dene

```bash
docker compose -f infra/compose.yaml up -d --wait
cd membership-service && ./gradlew bootRun
```

PostgreSQL rolleri ve Keycloak istemcisi yalnızca ilk açılışta kurulur. Eski volume'ların varsa servis `membership` rolünü bulamaz;
yerel veriyi silmeyi göze alıyorsan `docker compose -f infra/compose.yaml down -v` ile baştan başla.

```bash
token() { curl -s -d grant_type=password -d client_id=reservation-dev-cli -d username=$1 -d password=test \
  http://localhost:8180/realms/reservation/protocol/openid-connect/token | jq -r .access_token; }
API=http://localhost:8089/api/v1/plans
ID=$(curl -s -H "Authorization: Bearer $(token orhan)" -H 'Content-Type: application/json' $API \
  -d '{"name":"Altın","terms":{"amount":149.90,"currency":"TRY","periodMonths":1,"discountPercent":10}}' | jq -r .id)
curl -s -H "Authorization: Bearer $(token orhan)" -H 'Content-Type: application/json' $API/$ID/versions \
  -d '{"amount":199.90,"currency":"TRY","periodMonths":1}' | jq .current
curl -s -H "Authorization: Bearer $(token ayse)" $API/$ID/versions | jq '.items[] | {number, amount}'
curl -s -X POST -H "Authorization: Bearer $(token zeynep)" $API/$ID/close | jq '{status, errorCode}'   # 404
```

Testler: `./gradlew -p membership-service integrationTest --tests '*PlanApiIT'`.

## Kır ve gör

Her deney tek değişiklik, sonra `PlanApiIT` (2026-12-29); üçü de düştü:

1. **Kilidi ve okumayı tek sorguda yap** (`FIND + " for update of p"`). `aPublishWaitingForTheLockSeesTheVersionWrittenMeanwhile`
   200 yerine 500 aldı: `duplicate key value violates unique constraint`.
2. **Göçteki `revoke` satırını yoruma al.** `theDatabaseRefusesToRewriteAPublishedVersion` düştü: yayınlanmış ücret değişti.
3. **`isManagedBy` hep `true` dönsün.** `aProviderCannotChangeAnothersPlan` düştü: zeynep, orhan'ın planını değiştirdi.

İlk deney önce **düşmedi**. Test o sırada sekiz isteği aynı anda gönderiyor ve çakışmalarını umuyordu; çakışmadılar ve test bozuk kodda
da geçti. Yeni test sırayı kendisi kurar: kilidi tutar, ikinci isteğin gerçekten beklediğini `pg_blocking_pids` ile görür, sürümü yazar
ve bırakır. Eşzamanlılık testini bozuk kodda düşürmeden ona güvenme.

**CI sonucu:** `59b5469` biçim denetiminde düştü (`spotlessCheck`, bir test dosyası); `d277a95` (koşu 52485456778) yeşil. Plan senaryosu smoke'ta compose'da ve kind'da geçti.
