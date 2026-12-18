/**
 * Typed client for the ECM REST API, generated from the backend's OpenAPI 3
 * specification (`npm run generate:api`). Shared by the web portal and the
 * React Native app to avoid contract drift.
 */
import createClient, { type Middleware } from "openapi-fetch";
import type { components, paths } from "./schema";

export type { components, paths };

type Schemas = components["schemas"];
/** springdoc marks every property optional; the API always returns non-null fields. */
type Req<T> = T extends (infer U)[]
  ? Req<U>[]
  : T extends Record<string, unknown>
    ? { [K in keyof T]-?: Req<T[K]> }
    : T extends object
      ? { [K in keyof T]-?: Req<T[K]> }
      : T;

export type DocumentSummary = Req<Schemas["DocumentSummary"]>;
export type DocumentDetail = Req<Schemas["DocumentDetail"]>;
export type VersionView = Req<Schemas["VersionView"]>;
export type FolderView = Req<Schemas["FolderView"]>;
export type FolderListing = Req<Schemas["FolderListing"]>;
export type PathItem = Req<Schemas["PathItem"]>;
export type AccessUrl = Req<Schemas["AccessUrl"]>;
export type CommentView = Req<Schemas["CommentView"]>;
export type AclView = Req<Schemas["AclView"]>;
export type AclEntryView = Req<Schemas["AclEntryView"]>;
export type AclEntryInput = Req<Schemas["AclEntryInput"]>;
export type MeView = Req<Schemas["MeView"]>;
export type MembershipView = Req<Schemas["MembershipView"]>;
export type UserView = Req<Schemas["UserView"]>;
export type DepartmentView = Req<Schemas["DepartmentView"]>;
export type RoleView = Req<Schemas["RoleView"]>;
export type PermissionView = Req<Schemas["PermissionView"]>;
export type TenantView = Req<Schemas["TenantView"]>;
export type UploadView = Req<Schemas["UploadView"]>;
export type PartUrl = Req<Schemas["PartUrl"]>;
export type CompleteResult = Req<Schemas["CompleteResult"]>;
export type SearchRequest = Schemas["SearchRequest"];
export type SearchResponse = Req<Schemas["SearchResponse"]>;
export type SearchResultItem = Req<Schemas["SearchResultItem"]>;
export type ShareView = Req<Schemas["ShareView"]>;
export type PublicShareView = Req<Schemas["PublicShareView"]>;
export type DefinitionView = Req<Schemas["DefinitionView"]>;
export type Step = Req<Schemas["Step"]>;
export type InstanceView = Req<Schemas["InstanceView"]>;
export type TaskView = Req<Schemas["TaskView"]>;
export type NotificationView = Req<Schemas["NotificationView"]>;
export type AuditView = Req<Schemas["AuditView"]>;
export type PolicyView = Req<Schemas["PolicyView"]>;
export type HoldView = Req<Schemas["HoldView"]>;
export type HoldDocument = Req<Schemas["HoldDocument"]>;
export type SchemaView = Req<Schemas["SchemaView"]>;
export type FieldDef = Req<Schemas["FieldDef"]>;
export type TagView = Req<Schemas["TagView"]>;
export type Page<T> = { items: T[]; nextCursor?: string; total?: number };

/** Error object returned by every API (see backend ApiError). */
export class ApiError extends Error {
  constructor(
    public readonly status: number,
    public readonly code: string,
    message: string,
    public readonly correlationId?: string,
    public readonly details?: Record<string, unknown>,
  ) {
    super(message);
  }
}

export interface ClientOptions {
  baseUrl: string;
  getToken: () => string | null | undefined;
  getTenantId: () => string | null | undefined;
  onUnauthorized?: () => void;
  fetch?: typeof fetch;
}

export function createApiClient(opts: ClientOptions) {
  const client = createClient<paths>({ baseUrl: opts.baseUrl, fetch: opts.fetch });
  const auth: Middleware = {
    onRequest({ request }) {
      const token = opts.getToken();
      if (token) request.headers.set("Authorization", `Bearer ${token}`);
      const tenant = opts.getTenantId();
      if (tenant) request.headers.set("X-Tenant-ID", tenant);
      return request;
    },
    async onResponse({ response }) {
      if (response.status === 401) opts.onUnauthorized?.();
      if (!response.ok) {
        let body: { code?: string; message?: string; correlationId?: string; details?: Record<string, unknown> } = {};
        try {
          body = await response.clone().json();
        } catch {
          /* non-JSON error */
        }
        throw new ApiError(
          response.status,
          body.code ?? "HTTP_" + response.status,
          body.message ?? response.statusText,
          body.correlationId ?? response.headers.get("X-Correlation-ID") ?? undefined,
          body.details,
        );
      }
      return response;
    },
  };
  client.use(auth);
  return client;
}

export type ApiClient = ReturnType<typeof createApiClient>;

/** Narrows an openapi-fetch result to its data (errors are thrown by the middleware). */
export function data<T>(result: { data?: T }): T {
  return result.data as T;
}
