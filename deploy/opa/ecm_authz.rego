# Attribute-based policy evaluated after the built-in RBAC/ACL checks (deny overrides).
# Input: { action, user: {id, tenantId, departmentId, permissions}, resource: {resourceType, status, category, departmentId, permission} }
package ecm.authz

import rego.v1

default allow := true

# Example rule: only records managers may download archived records.
allow := false if {
	input.action == "DOCUMENT_DOWNLOAD"
	input.resource.status == "ARCHIVED"
	not "RETENTION_MANAGE" in input.user.permissions
	not "TENANT_ADMIN" in input.user.permissions
}

# Example rule: quarantined content can never be previewed.
allow := false if {
	input.action == "DOCUMENT_PREVIEW"
	input.resource.status == "QUARANTINED"
}
