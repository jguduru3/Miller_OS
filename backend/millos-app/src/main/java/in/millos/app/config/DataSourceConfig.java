package in.millos.app.config;

import com.zaxxer.hikari.HikariDataSource;
import in.millos.app.tenancy.TenantAwareDataSource;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * Two connection pools with two database roles:
 *  - app (millos_app, NOBYPASSRLS) for every mill-facing request, wrapped so RLS sees the tenant;
 *  - platform (member of millos_platform, which has an explicit cross-tenant policy) only for the outbox relay and the platform-operator API.
 * Pool sizes follow the load test: throughput saturates near 4x vCPU of the database.
 */
@Configuration
@org.springframework.boot.context.properties.EnableConfigurationProperties(DataSourceConfig.HikariSettings.class)
public class DataSourceConfig {

  @Bean @Primary @ConfigurationProperties("spring.datasource")
  DataSourceProperties appDataSourceProperties() { return new DataSourceProperties(); }

  @Bean @Primary
  DataSource dataSource(DataSourceProperties appDataSourceProperties, HikariSettings hikari) {
    HikariDataSource ds = appDataSourceProperties.initializeDataSourceBuilder().type(HikariDataSource.class).build();
    ds.setPoolName("app"); ds.setMaximumPoolSize(hikari.appPoolSize()); ds.setMinimumIdle(2);
    return new TenantAwareDataSource(ds);
  }

  @Bean @ConfigurationProperties("millos.platform-datasource")
  DataSourceProperties platformDataSourceProperties() { return new DataSourceProperties(); }

  @Bean
  DataSource platformDataSource(@Qualifier("platformDataSourceProperties") DataSourceProperties p, HikariSettings hikari) {
    HikariDataSource ds = p.initializeDataSourceBuilder().type(HikariDataSource.class).build();
    ds.setPoolName("platform"); ds.setMaximumPoolSize(hikari.platformPoolSize());
    return ds;
  }

  @Bean @Primary JdbcClient jdbcClient(DataSource dataSource) { return JdbcClient.create(dataSource); }
  @Bean JdbcClient platformJdbc(@Qualifier("platformDataSource") DataSource ds) { return JdbcClient.create(ds); }

  @Bean @Primary PlatformTransactionManager transactionManager(DataSource dataSource) { return new DataSourceTransactionManager(dataSource); }
  @Bean PlatformTransactionManager platformTransactionManager(@Qualifier("platformDataSource") DataSource ds) { return new DataSourceTransactionManager(ds); }

  @ConfigurationProperties("millos.hikari")
  public record HikariSettings(int appPoolSize, int platformPoolSize) {}
}
