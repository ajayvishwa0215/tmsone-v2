package com.tmsone.platform.database;

import com.zaxxer.hikari.HikariDataSource;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.jdbc.autoconfigure.DataSourceProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.datasource.DelegatingDataSource;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(DataSourceProperties.class)
class ScopedDataSourceConfiguration {
    @Bean(defaultCandidate = false, destroyMethod = "")
    @ConfigurationProperties("spring.datasource.hikari")
    HikariDataSource tmsoneHikariPool(DataSourceProperties properties) {
        return properties.initializeDataSourceBuilder()
            .type(HikariDataSource.class)
            .build();
    }

    @Bean
    ScopedDataSource dataSource(@Qualifier("tmsoneHikariPool") HikariDataSource pool) {
        return new ScopedDataSource(pool);
    }

    static final class ScopedDataSource extends DelegatingDataSource implements AutoCloseable {
        private final HikariDataSource pool;

        ScopedDataSource(HikariDataSource pool) {
            super(pool);
            this.pool = pool;
        }

        @Override
        public Connection getConnection() throws SQLException {
            return scoped(super.getConnection());
        }

        @Override
        public Connection getConnection(String username, String password) throws SQLException {
            return scoped(super.getConnection(username, password));
        }

        private Connection scoped(Connection connection) throws SQLException {
            DatabaseScope.Branch branch = DatabaseScope.current();
            if (branch == null) return connection;
            try {
                if (!connection.getAutoCommit()) {
                    throw new SQLException("The scoped connection pool must start connections in autocommit mode");
                }
                setScope(connection, branch.tenant().toString(), branch.branch().toString(),DatabaseScope.audit());
            } catch (SQLException failure) {
                evictFailedLease(connection, failure);
                throw failure;
            }
            var closed = new AtomicBoolean();
            return (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(),
                new Class<?>[] { Connection.class }, (proxy, method, arguments) -> {
                    if (method.getName().equals("close")) {
                        if (closed.compareAndSet(false, true)) release(connection);
                        return null;
                    }
                    if (method.getName().equals("unwrap") && ((Class<?>) arguments[0]).isInstance(proxy)) {
                        return proxy;
                    }
                    try {
                        return method.invoke(connection, arguments);
                    } catch (InvocationTargetException failure) {
                        throw failure.getCause();
                    }
                });
        }

        private void release(Connection connection) throws SQLException {
            try {
                if (!connection.getAutoCommit()) {
                    connection.rollback();
                    connection.setAutoCommit(true);
                }
                if (connection.isReadOnly()) connection.setReadOnly(false);
                setScope(connection, "", "",null);
            } catch (SQLException failure) {
                evictFailedLease(connection, failure);
                throw failure;
            }
            connection.close();
        }

        private static void setScope(Connection connection, String tenant, String branch,DatabaseScope.AuditContext context)
                throws SQLException {
            try (var statement = connection.prepareStatement("""
                SELECT set_config('tmsone.tenant_id', ?, false), set_config('tmsone.branch_id', ?, false),
                       set_config('tmsone.actor_id', ?, false),set_config('tmsone.audit_browser', ?, false),
                       set_config('tmsone.audit_platform', ?, false)
                """)) {
                statement.setString(1, tenant);
                statement.setString(2, branch);
                statement.setString(3, context==null?"":context.actor().toString());
                statement.setString(4, context==null?"":context.browser());
                statement.setString(5, context==null?"":context.platform());
                statement.execute();
            }
        }

        private void evictFailedLease(Connection connection, SQLException original) {
            try {
                pool.evictConnection(connection);
            } catch (RuntimeException eviction) {
                original.addSuppressed(eviction);
            }
            try {
                connection.close();
            } catch (SQLException closing) {
                original.addSuppressed(closing);
            }
        }

        @Override
        public void close() {
            pool.close();
        }
    }
}
