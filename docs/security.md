# Security architecture

| Control (§12) | Implementation |
|---|---|
| Identity | Keycloak OIDC (authorization code + PKCE for web and mobile; realm export in `deploy/keycloak`). Backend validates issuer, audience, expiry and signature (`SecurityConfig`). `local` mode issues short-lived HS256 tokens for development only. |
| API security | APISIX routes, request IDs and rate limits (stricter on auth and public-share routes); Spring Security enforces authentication on every `/api/**` path; CORS restricted to configured origins; security headers. |
| Policy | Tenant RBAC (permission catalog, roles) + resource ACLs (READ < WRITE < MANAGE) for users, roles, departments (including parent departments) and the whole tenant, inherited along folder paths unless inheritance is broken; optional OPA for ABAC (`deploy/opa`, fail-closed by default). |
| Tenant isolation | Tenant resolved and membership verified on every request; composite tenant foreign keys; PostgreSQL RLS (`FORCE`) as defense in depth; tenant-routed search queries; tenant-scoped object keys. Cross-tenant access is covered by integration tests. |
| Encryption | TLS at the edge/ingress and to platform services; encryption at rest is provided by Ceph (RGW SSE / encrypted OSDs) and PostgreSQL volume encryption; storage objects record their encryption mode. |
| Secrets | No secrets in source control; Helm reads an existing Secret (sync from OpenBao); `.env.example` only. |
| Malware & file safety | Uploads stay quarantined until checksum, magic-byte detection, blocked-type policy and ClamAV pass; parsers and media tools run out of process with time and size limits; previews only render a safe list of MIME types inline (HTML/SVG are always downloaded); signed-URL responses carry `nosniff` and a restrictive CSP. |
| Network | Kubernetes NetworkPolicies (default deny; egress only to platform namespaces), non-root read-only containers, dropped capabilities, seccomp. |
| Audit | Every access and change (including denied attempts and anonymous public-link use) is written to the append-only, partitioned audit trail with actor, IP, user agent and correlation id; exports are SHA-256 hash-chained. |
| Supply chain | CI generates CycloneDX SBOMs (Syft), scans images (Grype) and signs them (Cosign). |

Rules that the code enforces regardless of UI state:

* Search results, previews, downloads, thumbnails and media streaming all pass through `AccessService`.
* Resource existence is not disclosed: no READ → 404; READ but insufficient → 403.
* Signed URLs are bearer credentials: 5-minute download TTL, 15-minute part-upload TTL, scoped to one object/part.
* External share tokens are 256-bit random values; only SHA-256 hashes are stored; links expire within 90 days,
  can require a password and a download limit, and need the `DOCUMENT_SHARE_EXTERNAL` permission.
* Legal hold blocks new versions, deletion and purge; retention blocks deletion until it expires; documents in review
  are locked.
