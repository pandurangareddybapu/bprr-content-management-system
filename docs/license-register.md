# Open-source license register

Preliminary planning aid (blueprint §17), **not legal advice**. Pin exact versions, generate SBOMs in CI
(`Jenkinsfile`: Syft CycloneDX) and obtain legal approval for the deployment and distribution model.

| Component | Used as | Commonly published license | Notes |
|---|---|---|---|
| React, React Native, Expo | Web and mobile UI | MIT | Review transitive dependencies |
| MUI (core), TanStack Query/Virtual, Zustand, React Hook Form, Zod, React Router, oidc-client-ts, openapi-fetch | Web libraries | MIT / Apache-2.0 | MUI X Pro/Premium are *not* used |
| TypeScript, Vite, Turborepo, Playwright | Tooling | Apache-2.0 / MIT | |
| Spring Boot, Spring Security, Spring Kafka | Backend framework | Apache-2.0 | |
| Hibernate ORM | Persistence | LGPL-2.1 (Apache-2.0 from 7.x) | Review linking obligations for the shipped version |
| PostgreSQL, JDBC driver | Database | PostgreSQL License / BSD-2 | |
| Flyway (community) | Migrations | Apache-2.0 | |
| AWS SDK for Java v2 | S3 client | Apache-2.0 | Used only against S3-compatible endpoints |
| Apache Tika, PDFBox | Extraction, rendering | Apache-2.0 | Review parser dependencies |
| Resilience4j, springdoc-openapi, Micrometer, OpenTelemetry | Resilience, docs, telemetry | Apache-2.0 | |
| Ceph / Rook | Object storage | LGPL-2.1 + component licenses / Apache-2.0 | |
| SeaweedFS | Local S3 for development only | Apache-2.0 | Not part of production |
| OpenSearch | Search | Apache-2.0 | Check plugins |
| Apache Kafka | Events | Apache-2.0 | |
| Keycloak | Identity | Apache-2.0 | |
| Valkey | Cache | BSD-3-Clause | |
| Open Policy Agent | Policy | Apache-2.0 | |
| Apache APISIX | Gateway | Apache-2.0 | |
| Tesseract | OCR | Apache-2.0 | Language data licenses |
| FFmpeg | Media | LGPL/GPL depending on build | Distro build in the image; codec/patent review required |
| LibreOffice (optional) | Office previews | MPL-2.0 | Not in the default image |
| ClamAV | Malware scanning | GPL-2.0 | Used as a separate network service |
| OpenBao | Secrets | MPL-2.0 | |
| Kubernetes, Helm, Argo CD | Platform | Apache-2.0 | |
| OpenTofu | IaC | MPL-2.0 | |
| Prometheus, Jaeger | Observability | Apache-2.0 | |
| Grafana | Dashboards | AGPL-3.0 | Optional compose profile; review network-use obligations |
| k6 | Load testing | AGPL-3.0 | Internal testing only |
