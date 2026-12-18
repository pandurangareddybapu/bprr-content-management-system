import { describe, expect, it } from "vitest";
import { canDo, formatBytes, hasTenantPermission, humanize, timeAgo } from "./index";

describe("format", () => {
  it("formats bytes", () => {
    expect(formatBytes(512)).toBe("512 B");
    expect(formatBytes(1536)).toBe("1.5 KB");
    expect(formatBytes(5 * 1024 ** 3)).toBe("5.0 GB");
    expect(formatBytes(undefined)).toBe("—");
  });
  it("humanizes codes", () => {
    expect(humanize("IN_REVIEW")).toBe("In review");
    expect(humanize("DOCUMENT_UPLOADED")).toBe("Document uploaded");
  });
  it("relative time", () => {
    const now = Date.parse("2026-12-18T12:00:00Z");
    expect(timeAgo("2026-12-18T11:59:50Z", now)).toBe("just now");
    expect(timeAgo("2026-12-18T11:00:00Z", now)).toBe("1 h ago");
  });
});

describe("permissions", () => {
  it("is hierarchical", () => {
    expect(canDo("MANAGE", "WRITE")).toBe(true);
    expect(canDo("READ", "WRITE")).toBe(false);
    expect(canDo(undefined, "READ")).toBe(false);
  });
  it("tenant admin implies everything", () => {
    expect(hasTenantPermission(["TENANT_ADMIN"], "AUDIT_READ")).toBe(true);
    expect(hasTenantPermission(["DOCUMENT_CREATE"], "AUDIT_READ")).toBe(false);
  });
});
