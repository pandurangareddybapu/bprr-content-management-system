package com.bprr.ecm.common.security;

import com.bprr.ecm.common.config.EcmProperties;
import com.bprr.ecm.platform.domain.User;
import java.time.Instant;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;

/** Issues short-lived HS256 access tokens for {@code ecm.security.mode=local} (development/pilot). */
@Service
public class LocalTokenService {
  private final JwtEncoder encoder;
  private final EcmProperties props;

  public LocalTokenService(JwtEncoder encoder, EcmProperties props) {
    this.encoder = encoder;
    this.props = props;
  }

  public record IssuedToken(String accessToken, Instant expiresAt) {}

  public IssuedToken issue(User user) {
    Instant now = Instant.now();
    Instant exp = now.plus(props.getSecurity().getTokenTtl());
    JwtClaimsSet claims = JwtClaimsSet.builder()
        .issuer(SecurityConfig.LOCAL_ISSUER)
        .subject(user.getId().toString())
        .issuedAt(now)
        .expiresAt(exp)
        .claim("preferred_username", user.getUsername())
        .claim("name", user.getDisplayName())
        .build();
    String token = encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
        .getTokenValue();
    return new IssuedToken(token, exp);
  }
}
