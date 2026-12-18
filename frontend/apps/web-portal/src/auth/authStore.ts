import { create } from "zustand";
import { persist } from "zustand/middleware";

interface AuthState {
  token: string | null;
  expiresAt: string | null;
  tenantId: string | null;
  setSession: (token: string, expiresAt: string | null) => void;
  setTenant: (tenantId: string | null) => void;
  logout: () => void;
}

/**
 * Session state. Tokens are kept in sessionStorage (cleared when the tab closes),
 * never in long-lived storage.
 */
export const useAuth = create<AuthState>()(
  persist(
    (set) => ({
      token: null,
      expiresAt: null,
      tenantId: null,
      setSession: (token, expiresAt) => set({ token, expiresAt }),
      setTenant: (tenantId) => set({ tenantId }),
      logout: () => set({ token: null, expiresAt: null }),
    }),
    {
      name: "ecm-session",
      storage: {
        getItem: (k) => {
          const v = sessionStorage.getItem(k);
          return v ? JSON.parse(v) : null;
        },
        setItem: (k, v) => sessionStorage.setItem(k, JSON.stringify(v)),
        removeItem: (k) => sessionStorage.removeItem(k),
      },
    },
  ),
);

export function isSessionValid(state: Pick<AuthState, "token" | "expiresAt">): boolean {
  if (!state.token) return false;
  return !state.expiresAt || new Date(state.expiresAt).getTime() > Date.now() + 10_000;
}
