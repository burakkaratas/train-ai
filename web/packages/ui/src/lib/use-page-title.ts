import { useEffect } from "react";

/**
 * Sekmenin ve ekran okuyucunun okuduğu başlık (WCAG 2.4.2): "Rezervasyonlarım · Rezervasyon". Tek sayfa uygulamasında tarayıcı
 * başlığı kendisi değiştirmez. Ad henüz bilinmiyorsa (yükleniyor) yalnızca uygulamanın adı.
 */
export function usePageTitle(app: string, page?: string | null) {
  useEffect(() => {
    document.title = page ? `${page} · ${app}` : app;
  }, [app, page]);
}
