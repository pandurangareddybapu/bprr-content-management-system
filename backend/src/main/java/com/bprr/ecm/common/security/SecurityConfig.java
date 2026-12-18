package com.bprr.ecm.common.security;

import com.bprr.ecm.common.config.EcmProperties;
import com.nimbusds.jose.jwk.source.ImmutableSecret;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

@Configuration
public class SecurityConfig {

  public static final String LOCAL_ISSUER = "ecm-local";

  /**
   * Signed storage URLs (local adapter) are embedded by the web portal for inline
   * previews, so framing is allowed for the configured web origins only.
   */
  @Bean
  @org.springframework.core.annotation.Order(1)
  SecurityFilterChain storage(HttpSecurity http, EcmProperties props) throws Exception {
    String ancestors = String.join(" ", props.getCors().getAllowedOrigins());
    http.securityMatcher("/storage/**")
        .csrf(csrf -> csrf.disable())
        .cors(cors -> {})
        .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .headers(h -> h
            .frameOptions(f -> f.disable())
            .contentSecurityPolicy(c -> c.policyDirectives("default-src 'none'; img-src 'self'; media-src 'self'; "
                + "style-src 'unsafe-inline'; sandbox allow-same-origin; frame-ancestors 'self' " + ancestors))
            .referrerPolicy(r -> r.policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.NO_REFERRER)))
        .authorizeHttpRequests(a -> a.anyRequest().permitAll());
    return http.build();
  }

  @Bean
  @org.springframework.core.annotation.Order(2)
  SecurityFilterChain api(HttpSecurity http, PrincipalResolver resolver, org.springframework.jdbc.core.JdbcTemplate jdbc,
                         org.springframework.transaction.support.TransactionTemplate tx) throws Exception {
    http
        .csrf(csrf -> csrf.disable()) // stateless bearer-token API; no cookies are used for auth
        .cors(cors -> {})
        .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .headers(h -> h
            .contentTypeOptions(c -> {})
            .frameOptions(f -> f.deny())
            .referrerPolicy(r -> r.policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.NO_REFERRER)))
        .authorizeHttpRequests(a -> a
            .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
            .requestMatchers("/error").permitAll()
            .requestMatchers("/api/v1/auth/config", "/api/v1/auth/login").permitAll()
            .requestMatchers("/api/v1/public/**").permitAll()
            .requestMatchers("/actuator/health/**", "/actuator/info", "/actuator/prometheus").permitAll()
            .requestMatchers("/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html").permitAll()
            .requestMatchers("/api/**").authenticated()
            .anyRequest().denyAll())
        .oauth2ResourceServer(o -> o.jwt(j -> {}))
        .addFilterAfter(new CurrentUserFilter(resolver), BearerTokenAuthenticationFilter.class)
        .addFilterAfter(new com.bprr.ecm.common.web.IdempotencyFilter(jdbc, tx), CurrentUserFilter.class);
    return http.build();
  }

  @Bean
  JwtDecoder jwtDecoder(EcmProperties props) {
    EcmProperties.Security sec = props.getSecurity();
    if (sec.isOidc()) {
      NimbusJwtDecoder decoder = sec.getJwkSetUri() != null && !sec.getJwkSetUri().isBlank()
          ? NimbusJwtDecoder.withJwkSetUri(sec.getJwkSetUri()).build()
          : NimbusJwtDecoder.withIssuerLocation(sec.getIssuerUri()).build();
      List<OAuth2TokenValidator<Jwt>> validators = new ArrayList<>();
      validators.add(JwtValidators.createDefaultWithIssuer(sec.getIssuerUri()));
      if (sec.getAudience() != null && !sec.getAudience().isBlank()) {
        validators.add(audienceValidator(sec.getAudience()));
      }
      decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(validators));
      return decoder;
    }
    NimbusJwtDecoder decoder = NimbusJwtDecoder.withSecretKey(localKey(sec)).macAlgorithm(MacAlgorithm.HS256).build();
    decoder.setJwtValidator(JwtValidators.createDefaultWithIssuer(LOCAL_ISSUER));
    return decoder;
  }

  @Bean
  JwtEncoder jwtEncoder(EcmProperties props) {
    return new NimbusJwtEncoder(new ImmutableSecret<>(localKey(props.getSecurity())));
  }

  @Bean
  PasswordEncoder passwordEncoder() {
    return PasswordEncoderFactories.createDelegatingPasswordEncoder();
  }

  @Bean
  CorsConfigurationSource corsConfigurationSource(EcmProperties props) {
    CorsConfiguration cfg = new CorsConfiguration();
    cfg.setAllowedOrigins(props.getCors().getAllowedOrigins());
    cfg.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS", "HEAD"));
    cfg.setAllowedHeaders(List.of("Authorization", "Content-Type", "X-Tenant-ID", "Idempotency-Key",
        "If-Match", "X-Correlation-ID", "Range", "X-Share-Password"));
    cfg.setExposedHeaders(List.of("ETag", "X-Correlation-ID", "Content-Range", "Content-Disposition", "Location"));
    cfg.setMaxAge(3600L);
    UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
    source.registerCorsConfiguration("/**", cfg);
    return source;
  }

  private static SecretKeySpec localKey(EcmProperties.Security sec) {
    byte[] bytes = sec.getJwtSecret().getBytes(StandardCharsets.UTF_8);
    if (bytes.length < 32) {
      throw new IllegalStateException("ecm.security.jwt-secret must be at least 32 bytes");
    }
    return new SecretKeySpec(bytes, "HmacSHA256");
  }

  private static OAuth2TokenValidator<Jwt> audienceValidator(String audience) {
    return jwt -> {
      List<String> aud = jwt.getAudience();
      String azp = jwt.getClaimAsString("azp");
      if ((aud != null && aud.contains(audience)) || audience.equals(azp)) {
        return OAuth2TokenValidatorResult.success();
      }
      return OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token", "Invalid audience", null));
    };
  }
}
