import { useQuery } from "@tanstack/react-query";
import type { MeView } from "@ecm/api-client";
import { hasTenantPermission } from "@ecm/shared";
import { api } from "../api/client";
import { useAuth } from "./authStore";

export interface AuthConfig {
  mode: "local" | "oidc";
  issuer: string;
  clientId: string;
  searchEngine: string;
  storageProvider: string;
  maxFileSizeBytes: number;
}

export function useAuthConfig() {
  return useQuery({
    queryKey: ["auth-config"],
    queryFn: async () => (await api.GET("/api/v1/auth/config")).data as unknown as AuthConfig,
    staleTime: Infinity,
  });
}

export function useMe() {
  const token = useAuth((s) => s.token);
  const tenantId = useAuth((s) => s.tenantId);
  return useQuery({
    queryKey: ["me", tenantId],
    enabled: !!token,
    queryFn: async () => (await api.GET("/api/v1/users/me")).data as MeView,
    staleTime: 60_000,
  });
}

/** Convenience: tenant permission check for UI affordances (the server re-checks). */
export function usePermission(code: string): boolean {
  const { data } = useMe();
  return hasTenantPermission(data?.permissions as string[] | undefined, code);
}
