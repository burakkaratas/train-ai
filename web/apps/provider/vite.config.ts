import tailwindcss from "@tailwindcss/vite";
import react from "@vitejs/plugin-react";
import { defineConfig } from "vitest/config";

// Sağlayıcı paneli (ADR-0095): /provider altında (base). Üretimde web-bff jar'ından verilir (Gradle webBuild → static/provider/).
// Geliştirmede (pnpm dev) /api, giriş ve çıkış yolları çalışan web-bff'e (8088) geçirilir; oturum çerezi localhost'ta
// porttan bağımsız olduğu için 8088'de bir kez giriş yapmak yeter.
export default defineConfig({
  base: "/provider/",
  plugins: [react(), tailwindcss()],
  server: {
    proxy: {
      "/api": "http://localhost:8088",
      "/oauth2": "http://localhost:8088",
      "/login": "http://localhost:8088",
      "/logout": "http://localhost:8088",
    },
  },
  build: {
    sourcemap: false,
  },
  test: {
    environment: "jsdom",
    setupFiles: ["./src/test-setup.ts"],
    include: ["src/**/*.test.{ts,tsx}"],
    testTimeout: 20_000,
  },
});
