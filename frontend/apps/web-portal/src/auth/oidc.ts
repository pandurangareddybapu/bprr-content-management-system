import { UserManager, WebStorageStateStore } from "oidc-client-ts";

/** Keycloak (OIDC authorization code + PKCE) integration, used when the backend runs in oidc mode. */
let manager: UserManager | null = null;

export function oidcManager(issuer: string, clientId: string): UserManager {
  if (!manager) {
    manager = new UserManager({
      authority: issuer,
      client_id: clientId,
      redirect_uri: `${window.location.origin}/auth/callback`,
      post_logout_redirect_uri: `${window.location.origin}/login`,
      response_type: "code",
      scope: "openid profile email",
      userStore: new WebStorageStateStore({ store: window.sessionStorage }),
      automaticSilentRenew: true,
    });
  }
  return manager;
}
