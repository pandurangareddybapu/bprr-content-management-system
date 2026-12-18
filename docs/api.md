# REST API overview

Interactive documentation: `/swagger-ui.html` (OpenAPI: `/v3/api-docs`). All endpoints require a bearer token
except `/api/v1/auth/*` and `/api/v1/public/*`. Send `X-Tenant-ID` to select a tenant (defaults to the user's first
membership).

| Domain | Endpoints |
|---|---|
| Auth | `GET /auth/config`, `POST /auth/login` (local mode) |
| Users & tenants | `GET /users/me`, `GET/POST /users`, `PATCH /users/{id}`, `GET/POST /tenants`, `GET/PATCH /tenants/{id}`, `GET/POST/PATCH/DELETE /departments`, `GET/POST/PUT/DELETE /roles`, `GET /permissions` |
| Folders | `POST /folders`, `GET /folders/{id}`, `GET /folders/{id\|root}/children?cursor&sort`, `PATCH /folders/{id}`, `POST /folders/{id}/move`, `DELETE /folders/{id}`, `GET/PUT /folders/{id}/acl` |
| Documents | `GET /documents?view=mine\|shared\|recent\|department\|media\|trash`, `GET/PATCH(If-Match)/DELETE(?permanent) /documents/{id}`, `POST /documents/{id}/{move,checkout,checkin,undelete}`, `GET/PUT /documents/{id}/acl`, `GET/POST /documents/{id}/comments`, `GET /documents/{id}/text`, `GET /documents/{id}/processing` |
| Versions | `GET /documents/{id}/versions`, `POST /documents/{id}/versions` (starts an upload), `POST /documents/{id}/restore` |
| Uploads | `POST /uploads`, `GET /uploads`, `GET /uploads/{id}` (lists stored parts for resume), `POST /uploads/{id}/parts`, `POST /uploads/{id}/complete`, `POST /uploads/{id}/abort` |
| Downloads | `GET /documents/{id}/download`, `/preview`, `/thumbnail` (`?redirect=true` for 302) |
| Search | `POST /search/{documents,content,media,advanced}`, `GET /search/suggest?q=` |
| Sharing | `POST/GET /documents/{id}/shares`, `DELETE /shares/{id}`, `GET /public/shares/{token}`, `POST /public/shares/{token}/access` (`X-Share-Password`) |
| Workflow | `GET/POST /workflows`, `PUT /workflows/{id}`, `POST /workflows/{id}/submit`, `POST /workflows/{instanceId}/{approve,reject}`, `GET /workflow-tasks/inbox`, `POST /workflow-tasks/{id}/{approve,reject}`, `GET /workflow-instances/{id}`, `POST /workflow-instances/{id}/cancel`, `GET /documents/{id}/workflows` |
| Governance | `GET/POST/PUT /retention-policies`, `POST /retention-policies/{id}/apply`, `DELETE /documents/{id}/retention`, `POST /retention/run`, `GET/POST /legal-holds`, `GET/POST /legal-holds/{id}/documents`, `DELETE /legal-holds/{id}/documents/{docId}`, `POST /legal-holds/{id}/release` |
| Metadata | `GET/POST/PUT/DELETE /metadata-schemas`, `GET /tags` |
| Audit | `GET /documents/{id}/audit`, `GET /audit`, `GET /audit/export` (NDJSON hash chain) |
| Notifications | `GET /notifications`, `GET /notifications/unread-count`, `POST /notifications/{id}/read`, `POST /notifications/read-all` |
| Admin | `GET /dashboard`, `GET /admin/stats`, `GET /admin/processing-jobs`, `POST /admin/processing-jobs/{id}/retry`, `POST /admin/documents/{id}/reprocess`, `POST /admin/search/reindex` |

Upload response example (matches the blueprint's illustration):

```json
{ "uploadId": "…", "documentId": "…", "uploadStrategy": "MULTIPART", "partSizeBytes": 8388608,
  "partCount": 12, "expiresAt": "2026-12-19T10:00:00Z", "status": "INITIATED" }
```

Error object:

```json
{ "status": 423, "code": "LEGAL_HOLD", "message": "Document is under legal hold and cannot be deleted",
  "correlationId": "4f6c…", "path": "/api/v1/documents/…", "timestamp": "2026-12-18T14:41:08Z" }
```
