import { defineConfig, devices } from "@playwright/test";

// Tarayıcı testleri (ADR-0095, ADR-0096): imajlarla açılmış sisteme karşı (compose: web-bff 8088; kind: Envoy 8080).
//   docker compose -f infra/compose.yaml -f infra/compose.apps.yaml up -d --wait
//   cd web && pnpm e2e            (WEB_URL ile başka adres)
export default defineConfig({
  testDir: "./tests",
  fullyParallel: false,
  retries: process.env.CI ? 1 : 0,
  reporter: process.env.CI ? [["list"], ["html", { open: "never" }]] : "list",
  timeout: 60_000,
  use: {
    baseURL: process.env.WEB_URL ?? "http://localhost:8088",
    locale: "tr-TR",
    trace: "retain-on-failure",
  },
  projects: [
    { name: "chromium", testIgnore: /lighthouse/, use: { ...devices["Desktop Chrome"] } },
    // Ayrı koşar (pnpm e2e:lighthouse): kendi tarayıcısını açar, yanında başka test koşarsa puanı düşer.
    { name: "lighthouse", testMatch: /lighthouse/ },
  ],
});
