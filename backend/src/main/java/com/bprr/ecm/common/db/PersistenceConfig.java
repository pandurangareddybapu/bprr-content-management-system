package com.bprr.ecm.common.db;

import jakarta.persistence.EntityManagerFactory;
import javax.sql.DataSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Configuration
public class PersistenceConfig {

  @Bean
  @Primary
  public PlatformTransactionManager transactionManager(EntityManagerFactory emf, DataSource dataSource) {
    TenantAwareTransactionManager tm = new TenantAwareTransactionManager();
    tm.setEntityManagerFactory(emf);
    tm.setDataSource(dataSource);
    return tm;
  }

  @Bean
  public TransactionTemplate transactionTemplate(PlatformTransactionManager tm) {
    return new TransactionTemplate(tm);
  }
}
