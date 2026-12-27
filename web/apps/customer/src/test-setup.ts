import "@testing-library/jest-dom/vitest";
import { cleanup, configure } from "@testing-library/react";
import { afterEach } from "vitest";

// Sayfa testleri tüm uygulamayı açar (kimlik → etkinlik → kaynak → harita): ilk soğuk istek zinciri 1 saniyeyi aşabilir.
configure({ asyncUtilTimeout: 5000 });

// Vitest globals kapalı: Testing Library'nin otomatik temizliği çalışmaz, her testten sonra DOM elle boşaltılır.
afterEach(() => cleanup());
