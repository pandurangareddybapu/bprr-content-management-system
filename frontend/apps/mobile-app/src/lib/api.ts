import { createApiClient } from "@ecm/api-client";
import { QueryClient } from "@tanstack/react-query";
import { session } from "./session";

/** Backend base URL; set EXPO_PUBLIC_API_BASE_URL (10.0.2.2 reaches the host from the Android emulator). */
export const API_BASE = process.env.EXPO_PUBLIC_API_BASE_URL ?? "http://10.0.2.2:8080";

export const api = createApiClient({
  baseUrl: API_BASE,
  getToken: () => session.get().token,
  getTenantId: () => session.get().tenantId,
  onUnauthorized: () => void session.clear(),
});

export const queryClient = new QueryClient({
  defaultOptions: { queries: { staleTime: 15_000, retry: 1 } },
});
