import { browserClients } from "@reservation/api-client";
import { QueryClient } from "@tanstack/react-query";

export const api = browserClients();

export const queryClient = new QueryClient({
  defaultOptions: {
    queries: {
      // Sunucu hatası ekranda anında görünsün; yeniden deneme kullanıcının elinde.
      retry: false,
      staleTime: 30_000,
    },
  },
});
