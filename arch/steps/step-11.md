# step-11: Orkestrasyon saga: ödemeyi ayrı bir servis yürütür

**Konu:** step-09'un koreografisinde ödeme dört servisin dinleyicilerine dağılmıştı. Artık akışı tek bir servis,
`saga-service`, yürütüyor: rezervasyonun ödeme isteğini okuyup saga'yı açıyor, katılımcılara sırayla komut veriyor,
sonuçlarını onların olaylarından okuyor, cevapsız kalan komutu yeniden gönderiyor ve gerekirse telafi ediyor.
**ADR:** [ADR-0076](../adr/0076-saga-orkestrasyon.md). **Issue:** #13. **Önceki:** [step-10](step-10.md) (Transactional
Outbox). **Sonraki:** step-12.

## Bu adımda ne yaptık?

Önce tarama. Koreografide (ADR-0074) akış şöyleydi:

* payment `booking.events`'ten ödeme isteğini, inventory `booking.events`'ten ayırmayı ve `payment.events`'ten sonucu,
  booking da `payment.events` ve `inventory.events`'i dinliyordu.
* inventory ödeme ayırmadan önce gelebilir diye ayırmayı kendi tablosunda tutuyordu (`booking_allocation`).
* Takılan ödemeyi booking'in süre aşımı işi buluyor, payment'a ve inventory'ye HTTP ile soruyordu (emniyet ağı).

Önceden hazır olanlar:

* İstemci akışı (202, `PAYING`, sorgulama).
* Outbox (ADR-0075).
* `request_key` ile tek ödeme.
* Tekrarlanabilir satış onayı (ADR-0042).
* Mesaj sözleşmelerinin yardımcıları.

Kararlar (bir soru turu):

* **Orkestratörün yeri:** ayrı bir servis, `saga-service`. Önerilen booking'in içiydi; kullanıcı ayrı servisi seçti.
  Gerekçe: rezervasyonun yaşam döngüsü ile ödemenin akışı ayrı sorumluluklar; orkestratör ayrıca dağıtılıp ölçeklenir.
* **Araç:** elle yazılmış durum makinesi, PostgreSQL'de. Temporal, Spring Statemachine, Eventuate Tram, Camunda ve
  Conductor ADR'de karşılaştırıldı.
* **Komut yolu:** Kafka komut topic'leri, outbox'tan. Senkron HTTP de seçenekti.
* **Koreografi:** kalkar, orkestrasyon yerini alır. İkisini bir ayarla yan yana tutmak da seçenekti.

Kod:

```
saga-service/                                                    yeni servis (8085): şema saga, Redis ve Keycloak kullanıcısı, Helm chart'ı
saga-service .../domain/Saga, SagaStatus, Reply, Command          durum makinesi: on(reply) saf fonksiyon, geri çekilmeli son tarih
saga-service .../application/service/SagaService, SagaMetrics      başlat, yanıtla (sürümle koşullu), süresi geçeni yeniden gönder
saga-service .../adapter/in/messaging/*EventListener              booking.events (PAYMENT_REQUESTED), payment.events, inventory.events
saga-service .../adapter/in/scheduling/SagaTimeoutJob             Quartz, 5 s'de bir; süresi geçen adımların komutu
saga-service .../adapter/out/messaging/OutboxSagaCommands         komutlar outbox'tan: payment.commands, inventory.commands, booking.commands
saga-service .../adapter/out/persistence/JdbcSagaRepository       saga ve saga_step (V1), version ile koşullu güncelleme
saga-service src/main/avro/*Command.avsc                          üç komut şeması, FULL_TRANSITIVE
payment .../adapter/in/messaging/PaymentCommandListener           CHARGE ve REFUND; booking.events ve inventory.events dinleyicileri kalktı
inventory .../adapter/in/messaging/InventoryCommandListener       CONFIRM_SALE (ayırma komutta); booking_allocation yazılmıyor
booking .../adapter/in/messaging/BookingCommandListener           CONFIRM, REOPEN, FAIL; payment istemcisi ve satış çağrısı kalktı
booking .../application/service/BookingService.expire             PAYING rezervasyonu saga'ya bırakır, tetik sonraya
*/src/contractTest/resources/contracts/saga/                      katılımcıların saga'ya olayları; saga'nın komut sözleşmeleri kendinde
infra/smoke/smoke.sh                                              iz altı serviste, komut span'leri, reservation_sagas_total
```

## Öğrenilecekler

### Koreografi ile orkestrasyon

Koreografide her servis "bir şey oldu" der, kimse "şimdi şunu yap" demez. Akış servislerin dinleyicilerinin
toplamıdır; yeni bir adım birden çok servisi değiştirir. Orkestrasyonda akış bir yerde yazılı: `Saga.on(reply)` bir
`switch`. Katılımcılar yalnızca kendi komutlarını ve kendi olaylarını bilir; payment inventory'nin olayını, booking
payment'ınkini artık tanımıyor. Bedel: bir servis, bir şema, bir Kafka sıçraması daha (komut ve yanıt) ve tek
bir yerde toplanan bilgi. Karşılaştırma tablosu ADR-0076'da.

### Komut ile olay

Olay geçmiş zamanlıdır ve sahibi üreticidir: `PAYMENT_CAPTURED` payment'ın sözü, dinleyeni bilmez. Komut emir kipidir
ve sahibi tüketicidir: `payment.commands`'ın şeması payment'ın ne yapabildiğidir, onu saga yazar. Bu projede komut
şemaları saga-service'te (tek üretici), komut topic'lerini üretici açar, DLT'lerini tüketici (ADR-0072). Yanıt için ayrı
bir topic yok: katılımcılar var olan olaylarını yayınlıyor, saga onları okuyor.

### Durum, sürüm ve tekrar

Saga'nın satırı adımı, son tarihi ve `version`'ı taşıyor. Yanıt gelince satır okunuyor, `on` yeni adımı ve komutu
hesaplıyor, satır `version` = okunan koşuluyla güncelleniyor; geçiş günlüğü (`saga_step`) ve komut aynı işlemde
yazılıyor. İki pod aynı yanıtı işlerse biri yazıyor, öbürünün güncellemesi tutmuyor. O güncel satırı okuyup yeniden
karar veriyor; yanıt artık beklenmediği için atlıyor. Teslim en az bir kez olduğu için bu yol her gün çalışır, istisna
değildir.

### Zaman aşımı ve geri çekilme

Her adımın son tarihi var (30 s). Quartz işi süresi geçen saga'nın komutunu aynı anahtarla yeniden gönderiyor ve son
tarihi ikiye katlıyor (1, 2, 4, en çok 5 dk). Bu ancak komutlar tekrarlanabilirse doğru: `CHARGE` aynı `requestKey`'le
ikinci ödemeyi açmıyor, sonuçlanmışsa sonucu yeniden yayınlıyor. Saga vazgeçmiyor; sonuçsuz ödemeyi payment'ın takılı
ödeme işi kapatıyor. Koreografinin HTTP emniyet ağına gerek kalmadı.

### Java özellikleri

* Kayıt desenleri ve `switch`'te desen eşleme (JEP 440, JEP 441): `case Captured(UUID payment) ->`, koruma
  `when payment.equals(paymentId)`.
* Mühürlü arayüzler: `Reply`, `Command`, `Allocation`; derleyici eksik `case`'i yakalıyor, yeni bir yanıt eklemek her
  adımın kararını zorluyor.
* İsimsiz desen (JEP 456): `case Refunded _, Sold _, Rejected _ -> Optional.empty()`.

## Kendin dene

```bash
# 1. Birim ve sözleşme testleri (sırayla, platform-starter önce)
(cd platform-starter && ./gradlew test)
(cd saga-service && ./gradlew test contractTest)
(cd payment-service && ./gradlew contractTest)
(cd inventory-service && ./gradlew contractTest)
(cd booking-service && ./gradlew contractTest)

# 2. Senaryolar (Docker): satış, ret ve yeniden ödeme, satılamayan tutma ve iade, tekrar, zaman aşımı
(cd saga-service && ./gradlew integrationTest --tests '*SagaFlowIT' --tests '*SagaTimeoutIT')

# 3. Var olan bir kind cluster'ına saga-service eklemek. Yeni cluster ve `docker compose down -v` sonrası gerekmez.
#    Üç şey yeni servisi kendiliğinden görmez:
#      - PostgreSQL'in init betiği yalnızca boş diskte çalışır;
#      - Keycloak realm dosyasını, realm varsa içe aktarmaz;
#      - Terraform write-only sırları değiştiremez.
kubectl -n reservation exec -i statefulset/postgres -- sh -c 'cat > /tmp/s.sh
  sed -i "s/^services=(.*/services=(saga)/" /tmp/s.sh
  awk "/^psql_admin -v db=/{skip=1} /^for service in/{skip=0} /^# Şema kayıt servisi/{exit} !skip" /tmp/s.sh > /tmp/s2.sh
  POSTGRES_USER=postgres POSTGRES_DB=reservation bash /tmp/s2.sh' < infra/postgres/init/10-service-schemas.sh
kubectl -n reservation exec -i deploy/keycloak -- sh -c 'cat > /tmp/realm.json; K=/opt/keycloak/bin/kcadm.sh
  $K config credentials --server http://localhost:8080 --realm master --user admin --password "$KC_BOOTSTRAP_ADMIN_PASSWORD"
  $K create partialImport -r reservation -s ifResourceExists=SKIP -f /tmp/realm.json' < infra/keycloak/reservation-realm.json
#   saga-service istemcisi ve servis hesabı eklenir, gerisi atlanır
(cd infra/terraform/kind && terraform apply -var secrets_revision=2)   # postgres-secrets ve redis-secrets'a SAGA_* yazılır

# 4. Sistemde (kind ya da compose): smoke, sonra saga'nın günlüğü
infra/smoke/smoke.sh
kubectl -n reservation exec statefulset/postgres -- psql -U postgres -d reservation \
  -c "select s.booking_id, st.from_status, st.to_status, st.command, st.at from saga.saga s
      join saga.saga_step st on st.saga_id = s.id order by st.id desc limit 8"
#   son rezervasyon: CHARGING → PAYMENT_FAILED (yetersiz bakiye), yeni saga CHARGING → CONFIRMING_SALE → CONFIRMED

# 5. Metrikler (Grafana, Prometheus)
#   reservation_sagas_total{saga_outcome}, reservation_saga_resent_total{saga_step}
```

## Ölçüm

Tablo ve A/B ADR-0076'da. Özet:

* Temiz, ısınmış koşu (kind, 15 rezervasyon/s, 1060 rezervasyon): hata 0, rezervasyonun p95'i 83 ms, ödemeninki
  55 ms. Saga'nın süresi p50 83 ms, p95 160 ms. 200 ms'lik ilk sorgu yetişiyor (ödeme başına 1,05 sorgu). Zincirde
  Kafka geçişi üçten altıya çıktı, her geçiş p50 4-6 ms.
* Aynı cluster'da birçok koşu çöktü: 500-1000 hata, booking'in havuzu tükendi. Zincir uzayınca istemci daha çok
  sorguluyor, sorgular zinciri daha da uzatıyor. Neden kind'ın VM'inin bellek sınırı: 12 JVM ve büyüyen LGTM,
  PostgreSQL'in yoklamaları zaman aşımına düştü.
* Bu orkestrasyona özgü değil. A/B'de katılımcılar step-10 imajlarına alındı, saga durduruldu; koreografi de dört
  koşunun üçünde aynı biçimde çöktü. Saga'nın iki pod'u VM'e 1,2 GB ekliyor, sınırı yaklaştırıyor.
* Veritabanında en pahalı sorgu booking'in Quartz kilidi (ortalama 20 ms, ADR-0044). Koreografide de vardı, #65.

Koşular: `-Ploadtest.rate=15 -Ploadtest.seconds=60 -Ploadtest.rampSeconds=20`, 25 ms'lik koşularda
`-Ploadtest.pollMillis=25`. Saga'nın süresi: `saga_step.at - saga.created_at` (`CONFIRMED` adımı).

## Kır ve gör

1. **Sürüm koşulu kalkarsa.** `JdbcSagaRepository.update`'in `where id = :id and version = :expected`'i
   `where id = :id` oldu. `JdbcSagaRepositoryIT.anUpdateWithAStaleVersionIsRefused` düştü: eski sürümle yazma tuttu.
   `SagaFlowIT`'in dört senaryosu geçti; tek yanıtlı akışta yarış olmuyor. Koşul yalnızca iki pod ya da zaman aşımı
   aynı anda yazınca çalışıyor. Onu depo testi ve `SagaServiceTest`'in yarış testleri sınıyor.
2. **Yarışı kaybeden yanıt yeniden karar vermezse (PIT bulgusu).** `SagaService.reply`'da koşullu güncelleme
   tutmayınca kendini yeniden çağıran satır kaldırıldı. İlk sürümün testleri bunu yakalamıyordu, PIT'te mutant sağ
   kaldı. Var olan yarış testinde kazanan aynı yanıtı işliyordu; yeniden karar da yanıtı atlıyordu, sonuç aynıydı.
   Yeni test `aReplyRacingAResendIsAppliedToTheFreshSaga`: araya yeniden gönderim giriyor (sürüm artıyor, adım aynı).
   Satır kalkınca saga `CHARGING`'de kaldı, ödeme yanıtı kayboldu. Komut yeniden gönderilir, payment sonucu yeniden
   yayınlar, saga sonunda ilerler. Ama bir tur gecikmeyle.
3. **Geri çekilme kalkarsa.** `Saga.retried`'da bekleme hep `timeout` oldu. Üç test düştü: `SagaTest` bekleme
   dizisini `[30S, 30S, 30S, 30S, 30S]` gördü (beklenen `[1M, 2M, 4M, 5M, 5M]`), biten saga testi ve
   `SagaServiceTest.overdueStepsAreResent`'in son tarihi. PIT'in ikinci sağ kalanı eşdeğer bir mutanttı:
   `compareTo(MAX_BACKOFF) > 0`'ın `>=` olması sonucu değiştirmiyordu. Satır `Collections.min` ile yazıldı. PIT
   58/58.
4. **Saga komutta yanlış anahtar gönderirse.** `SagaCommandMapper` `requestKey` yerine rezervasyonun kimliğini yazdı.
   saga'nın üretici sözleşmesi `PaymentTest.validate_chargePayment` düştü: komutun `requestKey`'i sözleşmedekiyle
   eşleşmedi. Bu anahtarla payment aynı ödemeyi ikinci kez açmıyor (ADR-0074). Anahtar değişirse saga'nın her yeniden
   gönderimi yeni bir ödeme olurdu.
5. **payment komutun anahtarını kullanmazsa.** `PaymentCommandListener` `requestKey` yerine komutun `eventId`'sini
   verdi. payment'ın tüketici sözleşmesi `PaymentCommandContractTest.aChargeCommandChargesTheBooking` düştü.
   `PaymentCommandListenerTest` geçti, çünkü CHARGE'ın mutlu yolu bilerek sözleşme testinde. `eventId` her yeniden
   gönderimde yeni; böyle bir kod zaman aşımında aynı rezervasyondan ikinci kez para alırdı.
6. **booking süre aşımında `PAYING`'i saga'ya bırakmazsa.** `BookingService.expire`'ın `PAYING` dalı hiç tutmadı.
   `BookingServiceTest$Expire`'da iki test `PLT-SYS-0001` ile düştü (`aPayingBookingIsLeftToTheSaga`,
   `aBookingReopenedAfterItsHoldEndedExpiresOnTheNextTrigger`). `Booking.expired()` artık yalnızca `PENDING_PAYMENT`
   kabul ediyor. step-09'da süre aşımı `PAYING` rezervasyonu payment'a sorup kapatıyordu. Şimdi bu saga'yla
   yarışırdı: para alınmış, rezervasyon `EXPIRED` olabilirdi.
7. **Havuzun tamamını sayan test (bulgu).** inventory'nin `SlotHoldApiIT.noDatabaseConnectionIsHeldWhileTheStoreIsCalled`
   testi tam `check`'te iki koşuda da düştü (`expected: 0 but was: 1`), tek başına geçti. ADR-0071'de de aynı aileden
   bir test böyle düşmüştü. Test, depo çağrıldığı anda havuzun tamamındaki kullanımdaki bağlantıları sayıyordu.
   Quartz'ın küme yoklaması ve outbox'ın 1 s'lik taraması aynı havuzdan, aynı anda bağlantı alabiliyor; istekle
   ilgisiz. `SlotHoldStoreWatch` artık çağıran thread'e bağlı kaynağa bakıyor: işlem, bağlantı ya da açık
   `EntityManager`. Kırıldı: `spring.jpa.open-in-view=true` ile test düştü (`Expecting value to be false but was
   true`). Eski denetim bunu yalnızca depodan önce bir sorgu çalıştıysa görüyordu.
