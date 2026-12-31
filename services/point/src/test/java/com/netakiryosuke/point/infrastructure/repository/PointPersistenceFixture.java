package com.netakiryosuke.point.infrastructure.repository;

import java.util.Objects;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

final class PointPersistenceFixture {
    final NamedParameterJdbcTemplate jdbcTemplate;
    final JdbcPointAccountRepository accountRepository;
    final JdbcPointMutationRepository mutationRepository;
    final TransactionTemplate transactionTemplate;

    PointPersistenceFixture() {
        this(System.getenv("POINT_JDBC_TEST_MARKER"));
    }

    PointPersistenceFixture(String marker) {
        String url = System.getenv("POINT_JDBC_TEST_URL");
        String user = System.getenv("POINT_JDBC_TEST_USER");
        String password = System.getenv("POINT_JDBC_TEST_PASSWORD");
        GuardedPointFixtureDataSource dataSource = GuardedPointFixtureDataSource.create(url, user, password, marker);
        jdbcTemplate = new NamedParameterJdbcTemplate(dataSource);
        if (!Objects.equals(jdbcTemplate.getJdbcTemplate().queryForObject("SELECT 1", Integer.class), 1)) {
            throw new IllegalStateException("Disposable PostgreSQL fixture not verified");
        }
        accountRepository = new JdbcPointAccountRepository(jdbcTemplate);
        mutationRepository = new JdbcPointMutationRepository(jdbcTemplate, accountRepository);
        transactionTemplate = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        transactionTemplate.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        transactionTemplate.setTimeout(20);
    }

}
