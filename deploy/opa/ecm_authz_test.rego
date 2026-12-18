package ecm.authz_test

import rego.v1

import data.ecm.authz

test_archived_download_denied_for_regular_user if {
	not authz.allow with input as {"action": "DOCUMENT_DOWNLOAD", "resource": {"status": "ARCHIVED"}, "user": {"permissions": []}}
}

test_archived_download_allowed_for_records_manager if {
	authz.allow with input as {"action": "DOCUMENT_DOWNLOAD", "resource": {"status": "ARCHIVED"}, "user": {"permissions": ["RETENTION_MANAGE"]}}
}

test_active_download_allowed if {
	authz.allow with input as {"action": "DOCUMENT_DOWNLOAD", "resource": {"status": "ACTIVE"}, "user": {"permissions": []}}
}
