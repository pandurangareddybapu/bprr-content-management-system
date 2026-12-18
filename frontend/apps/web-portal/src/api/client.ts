import { createApiClient } from "@ecm/api-client";
import { QueryClient } from "@tanstack/react-query";
import { useAuth } from "../auth/authStore";

/** Same-origin by default (Vite proxy in development, APISIX/ingress in production). */
export const API_BASE = import.meta.env.VITE_API_BASE_URL ?? "";

export const api = createApiClient({
  baseUrl: API_BASE,
  getToken: () => useAuth.getState().token,
  getTenantId: () => useAuth.getState().tenantId,
  onUnauthorized: () => useAuth.getState().logout(),
});

export const queryClient = new QueryClient({
  defaultOptions: {
    queries: {
      staleTime: 15_000,
      retry: (count, error) => {
        const status = (error as { status?: number }).status ?? 0;
        return status >= 500 && count < 2;
      },
      refetchOnWindowFocus: false,
    },
  },
});

/** Bearer-authenticated fetch for endpoints outside the typed client (streams, exports). */
export async function authFetch(path: string, init: RequestInit = {}): Promise<Response> {
  const { token, tenantId } = useAuth.getState();
  const headers = new Headers(init.headers);
  if (token) headers.set("Authorization", `Bearer ${token}`);
  if (tenantId) headers.set("X-Tenant-ID", tenantId);
  const res = await fetch(API_BASE + path, { ...init, headers });
  if (!res.ok) throw new Error(`Request failed (${res.status})`);
  return res;
}
