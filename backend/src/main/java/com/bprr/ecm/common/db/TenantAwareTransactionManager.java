package com.bprr.ecm.common.db;

import com.bprr.ecm.common.tenant.TenantContext;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Applies the tenant context to each transaction with {@code set_config(..., true)}
 * (transaction-local, therefore safe with connection pools and PgBouncer in
 * transaction pooling mode). Statements executed outside a transaction see no
 * tenant and are therefore denied by the RLS policies.
 */
public class TenantAwareTransactionManager extends JpaTransactionManager {

  private static final String SQL =
      "SELECT set_config('app.tenant_id', ?, true), set_config('app.rls_bypass', ?, true)";

  @Override
  protected void doBegin(Object transaction, TransactionDefinition definition) {
    super.doBegin(transaction, definition);
    DataSource ds = getDataSource();
    if (ds == null) {
      return;
    }
    ConnectionHolder holder = (ConnectionHolder) TransactionSynchronizationManager.getResource(ds);
    if (holder == null) {
      return;
    }
    UUID tenantId = TenantContext.tenantId();
    try {
      Connection con = holder.getConnection();
      try (PreparedStatement ps = con.prepareStatement(SQL)) {
        ps.setString(1, tenantId == null ? "" : tenantId.toString());
        ps.setString(2, TenantContext.isSystem() ? "on" : "off");
        ps.execute();
      }
    } catch (Exception e) {
      throw new TransactionSystemException("Unable to apply tenant context to transaction", e);
    }
  }
}
