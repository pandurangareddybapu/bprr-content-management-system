package com.bprr.ecm.platform.api;

import com.bprr.ecm.common.api.ApiException;
import com.bprr.ecm.common.config.EcmProperties;
import com.bprr.ecm.common.security.LocalTokenService;
import com.bprr.ecm.common.tenant.TenantContext;
import com.bprr.ecm.platform.domain.User;
import com.bprr.ecm.platform.infrastructure.UserRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.time.Instant;
import java.util.Map;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

  public record LoginRequest(@NotBlank String username, @NotBlank String password) {}
  public record LoginResponse(String accessToken, String tokenType, Instant expiresAt) {}

  private final EcmProperties props;
  private final UserRepository users;
  private final PasswordEncoder encoder;
  private final LocalTokenService tokens;
  private final TransactionTemplate tx;

  public AuthController(EcmProperties props, UserRepository users, PasswordEncoder encoder,
                        LocalTokenService tokens, TransactionTemplate tx) {
    this.props = props;
    this.users = users;
    this.encoder = encoder;
    this.tokens = tokens;
    this.tx = tx;
  }

  /** Public bootstrap configuration for web and mobile clients. */
  @GetMapping("/config")
  public Map<String, Object> config() {
    EcmProperties.Security s = props.getSecurity();
    return Map.of(
        "mode", s.isOidc() ? "oidc" : "local",
        "issuer", s.getIssuerUri() == null ? "" : s.getIssuerUri(),
        "clientId", s.getOidcClientId(),
        "searchEngine", props.getSearch().getEngine(),
        "storageProvider", props.getStorage().getProvider(),
        "maxFileSizeBytes", props.getStorage().getMaxFileSizeBytes());
  }

  /** Local-mode login. In OIDC mode clients authenticate with Keycloak (authorization code + PKCE). */
  @PostMapping("/login")
  public LoginResponse login(@Valid @RequestBody LoginRequest req) {
    if (props.getSecurity().isOidc()) {
      throw ApiException.badRequest("OIDC_MODE", "Password login is disabled; use the identity provider");
    }
    User user = TenantContext.callAsSystem(() -> tx.execute(s -> {
      User u = users.findByUsernameIgnoreCase(req.username()).orElse(null);
      if (u == null || u.getPasswordHash() == null || !encoder.matches(req.password(), u.getPasswordHash())) {
        return null;
      }
      if (!u.isActive()) {
        return null;
      }
      u.setLastLoginAt(Instant.now());
      return u;
    }));
    if (user == null) {
      throw ApiException.unauthorized("Invalid username or password");
    }
    LocalTokenService.IssuedToken t = tokens.issue(user);
    return new LoginResponse(t.accessToken(), "Bearer", t.expiresAt());
  }
}
