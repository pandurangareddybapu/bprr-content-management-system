package com.bprr.ecm.sharing.api;

import com.bprr.ecm.content.application.ContentViews.AccessUrl;
import com.bprr.ecm.sharing.application.ShareService;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
public class ShareController {
  private final ShareService shares;

  public ShareController(ShareService shares) {
    this.shares = shares;
  }

  @PostMapping("/documents/{id}/shares")
  @ResponseStatus(HttpStatus.CREATED)
  public ShareService.ShareView create(@PathVariable UUID id, @RequestBody ShareService.CreateShare r) {
    return shares.create(id, r);
  }

  @GetMapping("/documents/{id}/shares")
  public List<ShareService.ShareView> list(@PathVariable UUID id) {
    return shares.list(id);
  }

  @DeleteMapping("/shares/{id}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void revoke(@PathVariable UUID id) {
    shares.revoke(id);
  }

  // ---------------------------------------------------------- anonymous endpoints (rate-limited at the gateway)

  @GetMapping("/public/shares/{token}")
  public ShareService.PublicShareView describe(@PathVariable String token) {
    return shares.describe(token);
  }

  @PostMapping("/public/shares/{token}/access")
  public ResponseEntity<AccessUrl> access(@PathVariable String token,
                                          @RequestHeader(value = "X-Share-Password", required = false) String password,
                                          @RequestParam(defaultValue = "false") boolean download) {
    return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store")
        .body(shares.access(token, password, download));
  }
}
