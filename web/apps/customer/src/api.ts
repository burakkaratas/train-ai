import { browserClients, retryDelayMs, retryWhenBusy } from "@reservation/api-client";
import { QueryClient } from "@tanstack/react-query";

export const api = browserClients();

export const queryClient = new QueryClient({
  defaultOptions: {
    queries: {
      // Yalnızca sunucu süre verdiyse (503/429 + Retry-After) beklenip yeniden denenir; diğer hatalar anında görünür.
      retry: retryWhenBusy,
      retryDelay: retryDelayMs,
      staleTime: 30_000,
    },
  },
});
