package com.bprr.ecm.common.security;

import com.bprr.ecm.common.api.ApiError;
import com.bprr.ecm.common.api.ApiException;
import com.bprr.ecm.common.tenant.TenantContext;
import com.bprr.ecm.common.util.Json;
import com.bprr.ecm.common.web.CorrelationIdFilter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Instant;
import java.util.Map;
import org.slf4j.MDC;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;

/** Binds {@link CurrentUser} and the tenant context after the bearer token has been validated. */
public class CurrentUserFilter extends OncePerRequestFilter {
  public static final String TENANT_HEADER = "X-Tenant-ID";

  private final PrincipalResolver resolver;

  public CurrentUserFilter(PrincipalResolver resolver) {
    this.resolver = resolver;
  }

  @Override
  protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    Authentication auth = SecurityContextHolder.getContext().getAuthentication();
    if (!(auth instanceof JwtAuthenticationToken token)) {
      chain.doFilter(request, response);
      return;
    }
    Jwt jwt = token.getToken();
    CurrentUser user;
    try {
      user = resolver.resolve(jwt, request.getHeader(TENANT_HEADER));
    } catch (ApiException e) {
      response.setStatus(e.status().value());
      response.setContentType("application/json");
      response.getWriter().write(Json.write(new ApiError(e.status().value(), e.code(), e.getMessage(),
          MDC.get(CorrelationIdFilter.MDC_KEY), request.getRequestURI(), Instant.now(), Map.of())));
      return;
    }
    Security.set(user);
    if (user.tenantId() != null) {
      TenantContext.set(user.tenantId());
      MDC.put("tenantId", user.tenantId().toString());
    }
    try {
      chain.doFilter(request, response);
    } finally {
      Security.clear();
      TenantContext.clear();
      MDC.remove("tenantId");
    }
  }
}
