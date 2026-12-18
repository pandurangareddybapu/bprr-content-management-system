import * as SecureStore from "expo-secure-store";
import { useSyncExternalStore } from "react";

/** Session held in the platform keystore (Keychain / Android Keystore), never in plain storage. */
export interface Session {
  token: string | null;
  tenantId: string | null;
}

let state: Session = { token: null, tenantId: null };
const listeners = new Set<() => void>();
const KEY = "ecm.session";

export const session = {
  get: () => state,
  async load() {
    const raw = await SecureStore.getItemAsync(KEY);
    if (raw) state = JSON.parse(raw) as Session;
    listeners.forEach((l) => l());
  },
  async set(next: Partial<Session>) {
    state = { ...state, ...next };
    listeners.forEach((l) => l());
    await SecureStore.setItemAsync(KEY, JSON.stringify(state));
  },
  async clear() {
    state = { token: null, tenantId: null };
    listeners.forEach((l) => l());
    await SecureStore.deleteItemAsync(KEY);
  },
  subscribe(l: () => void) {
    listeners.add(l);
    return () => listeners.delete(l);
  },
};

export function useSession(): Session {
  return useSyncExternalStore(session.subscribe, session.get);
}
