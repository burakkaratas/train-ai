import "@testing-library/jest-dom/vitest";
import { cleanup, configure } from "@testing-library/react";
import { afterEach } from "vitest";

// Sayfa testleri tüm uygulamayı açar (kimlik → etkinlik → kaynak → harita): ilk soğuk istek zinciri 1 saniyeyi aşabilir.
configure({ asyncUtilTimeout: 5000 });

// jsdom `<dialog>`'u tanır ama showModal/close'u yok: açık/kapalı durumu ve `close` olayı yeter. Odak tuzağı ve Escape
// tarayıcının işi, Playwright'ta denenir.
HTMLDialogElement.prototype.showModal ??= function showModal(this: HTMLDialogElement) {
  this.setAttribute("open", "");
};
HTMLDialogElement.prototype.close ??= function close(this: HTMLDialogElement) {
  this.removeAttribute("open");
  this.dispatchEvent(new Event("close"));
};

// Vitest globals kapalı: Testing Library'nin otomatik temizliği çalışmaz, her testten sonra DOM elle boşaltılır.
afterEach(() => cleanup());
