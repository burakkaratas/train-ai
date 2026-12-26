# step-17.1: Web ön yüzü kararı (React, BFF, workspace)

**Konu:** Müşteri uygulaması ve sağlayıcı paneli için yığın, kimlik ve dağıtım kararı; kod yok. İki React uygulaması
pnpm workspace'te, kimlik ince bir `web-bff` ile (token tarayıcıya inmez), API istemcisi OpenAPI'den üretilen tiplerle.
**ADR:** [ADR-0095](../adr/0095-web-on-yuzu-react-ve-bff.md). **Issue:** #68. **Önceki:** [step-16.1](step-16.1.md).
**Sonraki:** step-17.2 (#69, iskelet ve BFF).

## Bu adımda ne yaptık?

Önce tarama: backoffice zaten BFF deseninde (ADR-0089, platformun giriş kipi); gateway oturumsuz resource server
(ADR-0013); Keycloak'ta `reservation-web` (public, Swagger UI) ve `reservation-backoffice` (gizli) istemcileri var;
servislerin `openapi.yaml`'ları repoda ve `oasdiff`'le korunuyor. Yeni olan: tarayıcı uygulaması ve onun kimlik yolu.

1. **Kaynak:** OAuth 2.0 for Browser-Based Applications Ağustos 2026'da RFC 10017 (BCP 212) oldu. Üç desen: BFF
   (önerilen), token-mediating backend, tarayıcıda istemci. Kullanıcının 2026-12-24'teki BFF kararı bununla örtüşüyor.
2. **BFF'nin yeri:** ayrı ince `web-bff` (Spring Boot, platformun giriş kipi, Spring Cloud Gateway Server WebMVC
   `TokenRelay`, statik dosyalar jar'da). Gateway'in kendisi seçilmedi: oturumsuz sözleşmesi bozulur, Redis kritik yola
   girer, her istemci iki zincirle karşılaşır.
3. **Oturum** Spring Session Data Redis (JDK serileştirme; `OAuth2AuthorizedClient` Jackson'a uymuyor), **CSRF** Spring
   Security'nin SPA deseni (`XSRF-TOKEN` çerezi + `X-XSRF-TOKEN` başlığı), XHR'ye 401 (yönlendirme yok).
4. **Yığın:** React 19 + TypeScript 7 + Vite 8; TanStack Router (tipli arama parametreleri) ve TanStack Query;
   shadcn/ui + Tailwind 4 (kullanıcı seçti); i18next; Vitest + Testing Library, Playwright + axe, Biome.
5. **API istemcisi:** `openapi-typescript` + `openapi-fetch`, kancalar elle. Orval denendi, seçilmedi; doğrulayıcısı bir
   bulgu çıkardı (aşağıda).
6. **Bulgu düzeltmesi:** OpenAPI belgelerinde başlık nesneleri (`Location`, `ETag`, `Idempotent-Replayed`) `schema`
   taşımıyordu; `@Header(..., schema = @Schema(type = "string"))` booking, inventory ve payment'ta; `openapi.yaml`'lar
   yeniden üretildi.
7. step-17.2…17.6'nın kapsamları ADR'de kesinleşti.

## Öğrenilecekler

### Token neden tarayıcıya inmesin?

Tarayıcıdaki JavaScript'in okuyabildiği her şeyi bir XSS açığı da okur: `localStorage`'daki ya da bellekteki access
token, yenileme token'ı. BFF deseninde tarayıcıda yalnızca `HttpOnly` oturum çerezi var; JavaScript onu okuyamaz, tarayıcı
aynı kökene otomatik gönderir. Bedeli: oturum (sunucu durumu) ve CSRF. CSRF'in nedeni tam da bu otomatik gönderim: başka
bir sitedeki form bizim kökene POST atarsa çerez gider. Çözüm belirteç: sunucu `XSRF-TOKEN` çerezini okunabilir bırakır,
istemci onu başlığa koyar; başka köken çerezi okuyamadığı için başlığı üretemez. Bearer token'lı API'de bu sorun yok
(tarayıcı `Authorization` başlığını kendiliğinden göndermez), bu yüzden gateway ve servislerde CSRF kapalı (ADR-0013).

### Token relay nedir?

Oturumdaki kullanıcının access token'ını arka uçtaki isteğe koymak. Backoffice bunu HTTP servis istemcisinde
`@ClientRegistrationId` ile yapıyor (ADR-0089); web-bff'te istek bir yere "çevrilmeden" geçeceği için gateway
kütüphanesinin `TokenRelay` filtresi: yol `/api/**` aynen api-gateway'e, başlık eklenir, süresi dolan token sunucuda
yenilenir. Servisler token'ı yine kendileri doğrular (zero trust, ADR-0013).

### Sözleşmeden tip üretmek ne kazandırır?

Sunucunun OpenAPI belgesi derleme girdisi olur: ekran yanlış alan adı kullanırsa ya da sunucu bir enum değerini
kaldırırsa `tsc` düşer (Kır ve gör). `oasdiff` sunucu tarafını (kırıcı değişiklik), üretilen tipler istemci tarafını
korur. Üretici seçimi: yalnızca tipler (openapi-typescript; kancalar elle, akışlar görünür) ya da hazır kancalar (Orval;
çok kod). Bu projede akışları öğrenmek amaç olduğu için yalnızca tipler.

## Kendin dene

Node 26 ve pnpm 9 (Corepack) ile; dosyalar repo dışında bir klasörde:

```bash
mkdir web-exp && cd web-exp
cp ../train/booking-service/src/main/openapi/openapi.yaml booking.yaml

# OpenAPI'den tipler (< 200 ms)
pnpm dlx openapi-typescript@7.13.0 booking.yaml -o booking.d.ts
grep -n 'status: "PENDING_PAYMENT"' booking.d.ts     # yedi durum, tek satırda

# Tipi kullanan bir dosya ve derleme
cat > use.ts <<'TS'
import type { components } from "./booking.d.ts";
type Booking = components["schemas"]["BookingResponse"];
export function label(status: Booking["status"]): string {
  switch (status) {
    case "PENDING_PAYMENT": return "Ödeme bekliyor";
    case "PAYING": return "Ödeniyor";
    case "CONFIRMED": return "Onaylandı";
    case "FAILED": return "Başarısız";
    case "EXPIRED": return "Süresi doldu";
    case "CANCELLING": return "İptal ediliyor";
    case "CANCELLED": return "İptal edildi";
    default: { const never: never = status; return never; }
  }
}
export const reason = (b: Booking) => b.cancellationReason;
TS
cat > tsconfig.json <<'JSON'
{ "compilerOptions": { "strict": true, "noEmit": true, "target": "es2022", "module": "esnext",
  "moduleResolution": "bundler", "allowImportingTsExtensions": true, "skipLibCheck": true }, "include": ["*.ts"] }
JSON
pnpm --package=typescript@7.1.2 dlx tsc -p .           # hata yok

# Orval: kancalar üretir, belgeyi doğrular
cat > orval.config.ts <<'TS'
export default { booking: { input: "./booking.yaml",
  output: { target: "./src/booking.ts", client: "react-query", mode: "single", override: { query: { version: 5 } } } } };
TS
pnpm dlx orval@8.55.0 --config orval.config.ts         # bu adımdan önceki belgeyle: "if must match else schema"

# Vite 8 iskeleti
pnpm create vite@latest customer --template react-ts && cd customer && pnpm install && pnpm run build
```

## Kır ve gör

Kod değişmeyen adımda deneyler sözleşmeyi kırıyor (2026-12-26, Node 26.15, openapi-typescript 7.13, TypeScript 7.1,
Orval 8.55):

1. **Alan adı yanlış.** `b.cancellationReason` → `b.cancelReason`. `tsc`: `TS2339 Property 'cancelReason' does not
   exist on type ...`. Sunucu belgesi derlemede okunuyor; yazım hatası çalışma zamanına kalmıyor.
2. **Sözleşmeden enum değeri kalkar.** `booking.yaml`'dan `- CANCELLING` satırları silindi (3 yer), tipler yeniden
   üretildi. `tsc`: `TS2678 Type '"CANCELLING"' is not comparable to type '"CANCELLED" | "CONFIRMED" | ...'`. Exhaustive
   `switch` (`default: const never: never = status`) yeni değer eklenince de düşer: ekran her durumu ele almak zorunda.
3. **Orval'ın doğrulayıcısı belgemizi reddetti.** `Location`, `ETag` ve `Idempotent-Replayed` başlıklarında `schema` yok,
   yalnızca `style: simple`; OpenAPI 3.1 başlık nesnesi `schema` ya da `content` ister. `openapi-typescript` ve Swagger UI
   bunu sessizce geçiyordu. Düzeltme: `@Header(name = ..., description = ..., schema = @Schema(type = "string"))`
   (booking 5, inventory 10, payment 2); `updateOpenApi` ile belgeler yeniden üretildi, `style: simple` satırları
   `schema: type: string` oldu. Şema eklenmiş kopyadan Orval 1990 satır, 25 kanca (10 işlem) üretti.

Bulgu: tek üreticiye güvenmek yetmez; sıkı bir doğrulayıcı (Orval'ın kullandığı) belgeyi "istemci üretilebilir" diye
denetliyor. Seçilen üretici openapi-typescript olsa da CI'ya bir OpenAPI doğrulayıcısı eklemek step-17.2'nin işi
(`oasdiff`'in yanına; ör. `redocly lint` ya da Orval'ın doğrulaması).
