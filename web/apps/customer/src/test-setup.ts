import "@testing-library/jest-dom/vitest";
import { cleanup } from "@testing-library/react";
import { afterEach } from "vitest";

// Vitest globals kapalı: Testing Library'nin otomatik temizliği çalışmaz, her testten sonra DOM elle boşaltılır.
afterEach(() => cleanup());
