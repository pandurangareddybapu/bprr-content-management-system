/** Client-side permission helpers. These only shape the UI; the server enforces everything. */
export type ResourcePermission = "NONE" | "READ" | "WRITE" | "MANAGE";

const LEVEL: Record<ResourcePermission, number> = { NONE: 0, READ: 1, WRITE: 2, MANAGE: 3 };

export function canDo(has: string | null | undefined, needed: ResourcePermission): boolean {
  return LEVEL[(has as ResourcePermission) ?? "NONE"] >= LEVEL[needed];
}

export function hasTenantPermission(permissions: readonly string[] | undefined, code: string): boolean {
  return !!permissions && (permissions.includes("TENANT_ADMIN") || permissions.includes(code));
}

export const TENANT_PERMISSIONS = [
  "TENANT_ADMIN", "USER_MANAGE", "DOCUMENT_CREATE", "DOCUMENT_READ_ALL", "DOCUMENT_SHARE_EXTERNAL",
  "WORKFLOW_MANAGE", "AUDIT_READ", "RETENTION_MANAGE", "METADATA_MANAGE", "PROCESSING_MANAGE",
] as const;
