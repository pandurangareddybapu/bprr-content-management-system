-- =====================================================================
-- V4: PostgreSQL Row-Level Security as defense in depth.
-- The application sets, per transaction (SET LOCAL semantics):
--   app.tenant_id   - the tenant of the current request/job
--   app.rls_bypass  - 'on' only for explicit system/maintenance contexts
-- FORCE is used so the policies also apply to the table owner.
-- Application-level authorization remains the primary control.
-- =====================================================================

CREATE OR REPLACE FUNCTION app_current_tenant() RETURNS UUID AS $$
  SELECT NULLIF(current_setting('app.tenant_id', true), '')::uuid
$$ LANGUAGE sql STABLE;

CREATE OR REPLACE FUNCTION app_rls_bypass() RETURNS BOOLEAN AS $$
  SELECT coalesce(current_setting('app.rls_bypass', true), '') = 'on'
$$ LANGUAGE sql STABLE;

DO $$
DECLARE
  t TEXT;
BEGIN
  FOREACH t IN ARRAY ARRAY[
    'departments','folders','storage_objects','documents','document_versions',
    'document_renditions','document_text','metadata_schemas','document_metadata',
    'tags','document_tag_mapping','acl_entries','document_comments','document_shares',
    'upload_sessions','processing_jobs','search_documents','workflow_definitions',
    'workflow_instances','workflow_tasks','audit_events','retention_policies',
    'legal_holds','legal_hold_documents','notifications'
  ] LOOP
    EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
    EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', t);
    EXECUTE format(
      'CREATE POLICY tenant_isolation ON %I USING (app_rls_bypass() OR tenant_id = app_current_tenant()) '
      || 'WITH CHECK (app_rls_bypass() OR tenant_id = app_current_tenant())', t);
  END LOOP;
END $$;
