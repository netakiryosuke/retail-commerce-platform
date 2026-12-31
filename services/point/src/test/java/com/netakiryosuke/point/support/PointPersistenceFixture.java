package com.netakiryosuke.point.support;

import com.netakiryosuke.point.infrastructure.repository.JdbcPointAccountRepository;
import com.netakiryosuke.point.infrastructure.repository.JdbcPointMutationRepository;
import java.util.Objects;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

public final class PointPersistenceFixture {
    public final JdbcClient jdbcClient;
    public final DataSource dataSource;
    public final JdbcPointAccountRepository accountRepository;
    public final JdbcPointMutationRepository mutationRepository;
    public final TransactionTemplate transactionTemplate;

    public PointPersistenceFixture() {
        this(System.getenv("POINT_JDBC_TEST_MARKER"));
    }

    public PointPersistenceFixture(String marker) {
        String url = System.getenv("POINT_JDBC_TEST_URL");
        String user = System.getenv("POINT_JDBC_TEST_USER");
        String password = System.getenv("POINT_JDBC_TEST_PASSWORD");
        dataSource = GuardedPointFixtureDataSource.create(url, user, password, marker);
        jdbcClient = JdbcClient.create(dataSource);
        if (!Objects.equals(jdbcClient.sql("SELECT 1").query(Integer.class).single(), 1)) {
            throw new IllegalStateException("Disposable PostgreSQL fixture not verified");
        }
        accountRepository = new JdbcPointAccountRepository(dataSource);
        mutationRepository = new JdbcPointMutationRepository(dataSource, accountRepository);
        transactionTemplate = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        transactionTemplate.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        transactionTemplate.setTimeout(20);
    }

}
